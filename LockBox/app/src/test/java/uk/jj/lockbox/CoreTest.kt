// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uk.jj.lockbox.crypto.Aead
import uk.jj.lockbox.crypto.DeviceBinder
import uk.jj.lockbox.crypto.DeviceKeyException
import uk.jj.lockbox.crypto.Hkdf
import uk.jj.lockbox.crypto.Kdf
import uk.jj.lockbox.crypto.KdfParams
import uk.jj.lockbox.crypto.KeySlots
import uk.jj.lockbox.crypto.RecoveryCode
import uk.jj.lockbox.crypto.Rng
import uk.jj.lockbox.crypto.SealedBox
import uk.jj.lockbox.crypto.StreamCrypto
import uk.jj.lockbox.crypto.Throttle
import uk.jj.lockbox.crypto.hex
import uk.jj.lockbox.util.CalcEngine
import uk.jj.lockbox.vault.BadBackup
import uk.jj.lockbox.vault.Backup
import uk.jj.lockbox.vault.Kind
import uk.jj.lockbox.vault.VItem
import uk.jj.lockbox.vault.VNote
import uk.jj.lockbox.vault.VaultFiles
import uk.jj.lockbox.vault.VaultStore
import uk.jj.lockbox.vault.WrongBackupPassword
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Random

class FakeBinder : DeviceBinder {
    var key = Rng.bytes(32)
    var broken = false
    override fun wrap(data: ByteArray) = Aead.seal(key, data, "bind".toByteArray())
    override fun unwrap(data: ByteArray): ByteArray {
        if (broken) throw IllegalStateException("gone")
        return Aead.open(key, data, "bind".toByteArray()) ?: throw IllegalStateException("bad")
    }
    override fun destroy() { key = Rng.bytes(32) }
}

class CoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun hexToBytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun argon2idMatchesRfc9106Vector() {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(32).withIterations(3).withParallelism(4)
            .withSalt(ByteArray(16) { 2 }).withSecret(ByteArray(8) { 3 }).withAdditional(ByteArray(12) { 4 }).build()
        val out = ByteArray(32)
        Argon2BytesGenerator().apply { init(params) }.generateBytes(ByteArray(32) { 1 }, out)
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659", out.hex())
    }

    @Test
    fun kdfIsRepeatableAndSecretDependent() {
        val p = KdfParams(1024, 2, 1)
        val salt = Rng.bytes(16)
        val a = Kdf.derive("123456".toCharArray(), salt, p)
        val b = Kdf.derive("123456".toCharArray(), salt, p)
        val c = Kdf.derive("123457".toCharArray(), salt, p)
        assertArrayEquals(a, b)
        assertFalse(a.contentEquals(c))
        assertEquals(32, a.size)
    }

    @Test
    fun aeadRoundTripAndTamper() {
        val k = Rng.bytes(32)
        val blob = Aead.seal(k, "hello".toByteArray(), "a".toByteArray())
        assertArrayEquals("hello".toByteArray(), Aead.open(k, blob, "a".toByteArray()))
        assertNull(Aead.open(k, blob, "b".toByteArray()))
        assertNull(Aead.open(Rng.bytes(32), blob, "a".toByteArray()))
        blob[blob.size - 1] = (blob[blob.size - 1] + 1).toByte()
        assertNull(Aead.open(k, blob, "a".toByteArray()))
        assertFalse(Aead.seal(k, "x".toByteArray(), byteArrayOf()).contentEquals(Aead.seal(k, "x".toByteArray(), byteArrayOf())))
    }

    @Test
    fun hkdfSeparatesLabels() {
        val k = Rng.bytes(32)
        assertFalse(Hkdf.derive(k, "one").contentEquals(Hkdf.derive(k, "two")))
        assertArrayEquals(Hkdf.derive(k, "one"), Hkdf.derive(k, "one"))
    }

    @Test
    fun keySlotOpensOnlyWithRightSecretAndDevice() {
        val mk = Rng.bytes(32)
        val vid = Rng.bytes(16)
        val binder = FakeBinder()
        val slot = KeySlots.create("482915".toCharArray(), mk, vid, "primary", binder)
        assertTrue(slot.bound)
        assertArrayEquals(mk, KeySlots.open(slot, "482915".toCharArray(), vid, "primary", binder))
        assertNull(KeySlots.open(slot, "482916".toCharArray(), vid, "primary", binder))
        assertNull(KeySlots.open(slot, "482915".toCharArray(), Rng.bytes(16), "primary", binder))
        assertNull(KeySlots.open(slot, "482915".toCharArray(), vid, "recovery", binder))
        try {
            KeySlots.open(slot, "482915".toCharArray(), vid, "primary", FakeBinder())
            fail("another phone's key must not open it")
        } catch (e: DeviceKeyException) { }
        try {
            KeySlots.open(slot, "482915".toCharArray(), vid, "primary", null)
            fail()
        } catch (e: DeviceKeyException) { }
        val rec = KeySlots.create("ABCDE".toCharArray(), mk, vid, "recovery", null)
        assertFalse(rec.bound)
        assertArrayEquals(mk, KeySlots.open(rec, "ABCDE".toCharArray(), vid, "recovery", null))
        assertFalse(slot.blob.contains(mk.hex()))
    }

    @Test
    fun recoveryCodeShapeAndNormalising() {
        val c = RecoveryCode.generate()
        assertTrue(Regex("^[0-9A-HJKMNP-TV-Z]{5}(-[0-9A-HJKMNP-TV-Z]{5}){3}$").matches(c))
        assertTrue(RecoveryCode.looksComplete(c))
        assertEquals(String(RecoveryCode.normalise(c)), String(RecoveryCode.normalise(c.lowercase().replace("-", " "))))
        assertEquals("0011V", String(RecoveryCode.normalise("oOiLu")))
        assertFalse(RecoveryCode.looksComplete("ABCDE-12345"))
        assertFalse(c == RecoveryCode.generate())
    }

    @Test
    fun streamRoundTripSizesTamperAndSeek() {
        val sc = StreamCrypto(Rng.bytes(32))
        val aad = "blob:x".toByteArray()
        for (size in listOf(0, 1, 1000, (1 shl 20) - 56, (1 shl 20) - 55, 1 shl 20, 3 * (1 shl 20) + 17)) {
            val plain = ByteArray(size).also { Random(size.toLong()).nextBytes(it) }
            val bos = ByteArrayOutputStream()
            sc.encryptTo(bos, aad).use { it.write(plain) }
            val ct = bos.toByteArray()
            assertTrue(ct.size > size)
            assertArrayEquals(plain, sc.decryptFrom(ByteArrayInputStream(ct), aad).use { it.readBytes() })
            try {
                sc.decryptFrom(ByteArrayInputStream(ct), "blob:y".toByteArray()).use { it.readBytes() }
                fail("wrong label must fail")
            } catch (e: Exception) { }
            if (size > 0) {
                val bad = ct.copyOf(); bad[bad.size / 2] = (bad[bad.size / 2] + 1).toByte()
                try { sc.decryptFrom(ByteArrayInputStream(bad), aad).use { it.readBytes() }; fail("tamper must fail") } catch (e: Exception) { }
                val cut = ct.copyOf(ct.size - 1)
                try { sc.decryptFrom(ByteArrayInputStream(cut), aad).use { it.readBytes() }; fail("truncation must fail") } catch (e: Exception) { }
            }
            try {
                StreamCrypto(Rng.bytes(32)).decryptFrom(ByteArrayInputStream(ct), aad).use { it.readBytes() }
                fail("wrong key must fail")
            } catch (e: Exception) { }
        }
        val plain = ByteArray(2_500_000).also { Random(7).nextBytes(it) }
        val f = tmp.newFile()
        sc.encryptTo(f.outputStream(), aad).use { it.write(plain) }
        RandomAccessFile(f, "r").channel.use { raw ->
            val ch = sc.seekable(raw, aad)
            assertEquals(plain.size.toLong(), ch.size())
            for (pos in listOf(0L, 5L, 1048575L, 1048576L, 2_000_000L, 2_499_990L)) {
                ch.position(pos)
                val buf = ByteBuffer.allocate(4096)
                var got = 0
                while (buf.hasRemaining()) { val n = ch.read(buf); if (n <= 0) break; got += n }
                val want = plain.copyOfRange(pos.toInt(), minOf(plain.size, pos.toInt() + 4096))
                assertEquals(want.size, got)
                assertArrayEquals(want, buf.array().copyOf(got))
            }
        }
    }

    @Test
    fun sealedBoxOpensOnlyWithPrivateKey() {
        val (pub, priv) = SealedBox.newKeyPair()
        val blob = SealedBox.seal(pub, "who was here".toByteArray())
        assertArrayEquals("who was here".toByteArray(), SealedBox.open(priv, pub, blob))
        val (pub2, priv2) = SealedBox.newKeyPair()
        assertNull(SealedBox.open(priv2, pub2, blob))
        assertNull(SealedBox.open(priv2, pub, blob))
        blob[blob.size - 3] = (blob[blob.size - 3] + 1).toByte()
        assertNull(SealedBox.open(priv, pub, blob))
        assertNull(SealedBox.open(priv, pub, byteArrayOf(1, 2, 3)))
    }

    private fun item(id: String, size: Long) = VItem(id, "f-$id.bin", "application/octet-stream", size, Kind.OTHER, added = 1, modified = 1)

    @Test
    fun storeKeepsFilesAndIndexAcrossReopen() {
        val files = VaultFiles(tmp.newFolder("v"))
        val mk = Rng.bytes(32)
        val store = VaultStore(files, mk).also { it.load() }
        val data = ByteArray(1_300_000).also { Random(3).nextBytes(it) }
        val id = Rng.id()
        assertEquals(data.size.toLong(), store.addBlob(id, ByteArrayInputStream(data)))
        store.writeThumb(id, "thumb".toByteArray())
        store.update { it.copy(items = it.items + item(id, data.size.toLong()), notes = listOf(VNote("n1", "Secret title", "Secret body", 1, 1))) }
        store.close()

        val onDisk = files.root.walkTopDown().filter { it.isFile }.toList()
        assertTrue(onDisk.isNotEmpty())
        for (f in onDisk) {
            val raw = f.readBytes()
            val text = String(raw, Charsets.ISO_8859_1)
            assertFalse("names must not be readable in ${f.name}", text.contains("Secret title") || text.contains("f-$id"))
        }
        assertFalse(files.blobs.resolve(id).readBytes().asList().windowed(64).take(2000).any { w -> w == data.asList().subList(0, 64) })

        val again = VaultStore(files, mk).also { it.load() }
        assertEquals(1, again.index.value.items.size)
        assertEquals("Secret body", again.index.value.notes[0].body)
        assertArrayEquals(data, again.openBlob(id).use { it.readBytes() })
        assertArrayEquals("thumb".toByteArray(), again.readThumb(id))
        assertTrue(again.verifyBlob(again.index.value.items[0]))
        again.openSeekable(id).use { ch ->
            ch.position(1_200_000)
            val bb = ByteBuffer.allocate(100)
            while (bb.hasRemaining()) if (ch.read(bb) <= 0) break
            assertArrayEquals(data.copyOfRange(1_200_000, 1_200_100), bb.array())
        }

        val blob = files.blobs.resolve(id)
        val bytes = blob.readBytes(); bytes[500_000] = (bytes[500_000] + 1).toByte(); blob.writeBytes(bytes)
        assertFalse(again.verifyBlob(again.index.value.items[0]))

        File(files.blobs, Rng.id()).writeBytes(byteArrayOf(1))
        assertEquals(1, again.removeOrphans())
        again.close()
        try { again.openBlob(id); fail("locked store must refuse") } catch (e: Exception) { }
        try { again.update { it }; fail() } catch (e: IllegalStateException) { }

        try { VaultStore(files, Rng.bytes(32)).load(); fail("wrong key must not load the index") } catch (e: Exception) { }
    }

    @Test
    fun storeFallsBackToPreviousIndexIfNewestIsDamaged() {
        val files = VaultFiles(tmp.newFolder("v2"))
        val mk = Rng.bytes(32)
        val s = VaultStore(files, mk).also { it.load() }
        s.update { it.copy(notes = listOf(VNote("a", "one", "", 1, 1))) }
        s.update { it.copy(notes = it.notes + VNote("b", "two", "", 1, 1)) }
        s.close()
        files.index.writeBytes(byteArrayOf(1, 2, 3))
        val t = VaultStore(files, mk).also { it.load() }
        assertEquals(1, t.index.value.notes.size)
        t.close()
    }

    @Test
    fun backupRoundTripWrongPasswordAndDamage() {
        val files = VaultFiles(tmp.newFolder("src"))
        val mk = Rng.bytes(32)
        val store = VaultStore(files, mk).also { it.load() }
        val blobs = (1..3).map { i ->
            val id = Rng.id()
            val d = ByteArray(200_000 * i).also { Random(i.toLong()).nextBytes(it) }
            store.addBlob(id, ByteArrayInputStream(d)); store.writeThumb(id, byteArrayOf(i.toByte()))
            store.update { it.copy(items = it.items + item(id, d.size.toLong())) }
            id to d
        }
        store.close()
        val bos = ByteArrayOutputStream()
        Backup.write(bos, "correct horse".toCharArray(), mk, files)
        val backup = bos.toByteArray()
        assertFalse(String(backup, Charsets.ISO_8859_1).contains(blobs[0].first))

        val dst = VaultFiles(tmp.newFolder("dst"))
        val mk2 = Backup.restore(ByteArrayInputStream(backup), "correct horse".toCharArray(), dst)
        assertArrayEquals(mk, mk2)
        val restored = VaultStore(dst, mk2).also { it.load() }
        assertEquals(3, restored.index.value.items.size)
        for ((id, d) in blobs) assertArrayEquals(d, restored.openBlob(id).use { it.readBytes() })
        assertNotNull(restored.readThumb(blobs[2].first))
        restored.close()

        try { Backup.restore(ByteArrayInputStream(backup), "wrong".toCharArray(), VaultFiles(tmp.newFolder("d3"))); fail() } catch (e: WrongBackupPassword) { }
        try { Backup.restore(ByteArrayInputStream(backup.copyOf(backup.size - 50_000)), "correct horse".toCharArray(), VaultFiles(tmp.newFolder("d4"))); fail() } catch (e: BadBackup) { }
        val bad = backup.copyOf(); bad[bad.size / 2] = (bad[bad.size / 2] + 1).toByte()
        try { Backup.restore(ByteArrayInputStream(bad), "correct horse".toCharArray(), VaultFiles(tmp.newFolder("d5"))); fail() } catch (e: BadBackup) { }
        try { Backup.restore(ByteArrayInputStream("not a backup".toByteArray()), "x".toCharArray(), VaultFiles(tmp.newFolder("d6"))); fail() } catch (e: BadBackup) { }
    }

    @Test
    fun throttleGrows() {
        assertEquals(0, Throttle.waitSeconds(3))
        assertEquals(30, Throttle.waitSeconds(4))
        assertEquals(60, Throttle.waitSeconds(5))
        assertEquals(3600, Throttle.waitSeconds(9))
        assertEquals(10800, Throttle.waitSeconds(10))
        assertEquals(10800, Throttle.waitSeconds(25))
        assertTrue((1..30).zipWithNext().all { (a, b) -> Throttle.waitSeconds(a) <= Throttle.waitSeconds(b) })
    }

    @Test
    fun calculatorWorks() {
        assertEquals("4", CalcEngine.evaluate("2+2"))
        assertEquals("14", CalcEngine.evaluate("2+3×4"))
        assertEquals("20", CalcEngine.evaluate("(2+3)×4"))
        assertEquals("2.5", CalcEngine.evaluate("10÷4"))
        assertEquals("-3", CalcEngine.evaluate("−3"))
        assertEquals("0.3", CalcEngine.evaluate("0.1+0.2"))
        assertEquals("0.5", CalcEngine.evaluate("50%"))
        assertEquals("15", CalcEngine.evaluate("10+50%×10"))
        assertEquals("0.333333333333", CalcEngine.evaluate("1÷3"))
        assertEquals("482915", CalcEngine.evaluate("482915"))
        assertEquals("6", CalcEngine.evaluate("2(3)"))
        try { CalcEngine.evaluate("1÷0"); fail() } catch (e: CalcEngine.CalcError) { assertEquals("Can't divide by zero", e.message) }
        try { CalcEngine.evaluate("2+"); fail() } catch (e: CalcEngine.CalcError) { }
        try { CalcEngine.evaluate("×"); fail() } catch (e: CalcEngine.CalcError) { }
    }
}
