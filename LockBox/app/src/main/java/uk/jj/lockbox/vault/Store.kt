// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.vault

import uk.jj.lockbox.*

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uk.jj.lockbox.crypto.Hkdf
import uk.jj.lockbox.crypto.Kdf
import uk.jj.lockbox.crypto.KdfParams
import uk.jj.lockbox.crypto.Rng
import uk.jj.lockbox.crypto.StreamCrypto
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.security.MessageDigest

val J = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
enum class Kind { PHOTO, VIDEO, AUDIO, DOCUMENT, OTHER }

@Serializable
data class VFolder(val id: String, val name: String, val parentId: String? = null, val created: Long)

@Serializable
data class VItem(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
    val kind: Kind,
    val folderId: String? = null,
    val added: Long,
    val modified: Long,
    val favourite: Boolean = false,
    val tags: List<String> = emptyList(),
    val deletedAt: Long? = null,
    val hasThumb: Boolean = false,
    val durationMs: Long? = null,
)

@Serializable
data class VNote(
    val id: String, val title: String, val body: String,
    val created: Long, val modified: Long, val favourite: Boolean = false,
)

@Serializable
data class VField(val label: String, val value: String, val secret: Boolean = false)

@Serializable
data class VCard(
    val id: String, val type: String, val title: String, val fields: List<VField>,
    val created: Long, val modified: Long, val favourite: Boolean = false,
)

@Serializable
data class VaultIndex(
    val version: Int = 1,
    val folders: List<VFolder> = emptyList(),
    val items: List<VItem> = emptyList(),
    val notes: List<VNote> = emptyList(),
    val cards: List<VCard> = emptyList(),
    val sealPub: String? = null,
    val sealPriv: String? = null,
    val lastBackup: Long? = null,
)

class VaultFiles(val root: File) {
    val keys = File(root, "keys.json")
    val index = File(root, "index.bin")
    val indexBak = File(root, "index.bak")
    val indexTmp = File(root, "index.tmp")
    val blobs = File(root, "blobs")
    val thumbs = File(root, "thumbs")
    val intruder = File(root, "intruder")
    fun mkdirs() {
        root.mkdirs(); blobs.mkdirs(); thumbs.mkdirs(); intruder.mkdirs()
    }
}

/** Flushes to the storage chip before closing, so a finished write survives a sudden power cut. */
class SyncOnClose(private val fos: FileOutputStream) : FilterOutputStream(BufferedOutputStream(fos, 1 shl 16)) {
    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
    override fun close() {
        try {
            out.flush()
            try { fos.fd.sync() } catch (_: IOException) {}
        } finally {
            out.close()
        }
    }
}

class VaultStore(val files: VaultFiles, mk: ByteArray) {
    private val dataKey = Hkdf.derive(mk, "lockbox/data/v1")
    private val sc = StreamCrypto(dataKey)
    private val _index = MutableStateFlow(VaultIndex())
    val index: StateFlow<VaultIndex> = _index
    private val lock = Any()

    @Volatile
    var closed = false
        private set

    private fun aadBlob(id: String) = "blob:$id".toByteArray()
    private fun aadThumb(id: String) = "thumb:$id".toByteArray()
    private val aadIndex = "index".toByteArray()

    fun load() {
        files.mkdirs()
        val primary = readIndex(files.index)
        val loaded = primary ?: readIndex(files.indexBak)
        if (loaded == null && (files.index.exists() || files.indexBak.exists())) {
            throw IOException(tr(R.string.lb_the_vault_index_could_not_be))
        }
        _index.value = loaded ?: VaultIndex()
    }

    private fun readIndex(f: File): VaultIndex? {
        if (!f.exists()) return null
        return try {
            val bytes = sc.decryptFrom(BufferedInputStream(FileInputStream(f)), aadIndex).use { it.readBytes() }
            J.decodeFromString(VaultIndex.serializer(), String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    private fun persist(n: VaultIndex) {
        val bytes = J.encodeToString(VaultIndex.serializer(), n).toByteArray(Charsets.UTF_8)
        sc.encryptTo(SyncOnClose(FileOutputStream(files.indexTmp)), aadIndex).use { it.write(bytes) }
        if (files.index.exists()) {
            files.indexBak.delete()
            files.index.renameTo(files.indexBak)
        }
        if (!files.indexTmp.renameTo(files.index)) throw IOException(tr(R.string.lb_could_not_save_the_vault_index))
    }

    fun update(f: (VaultIndex) -> VaultIndex): VaultIndex = synchronized(lock) {
        if (closed) throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        val n = f(_index.value)
        persist(n)
        _index.value = n
        n
    }

    /** Encrypts [input] into the vault, then reads it back and checks it matches before keeping it. Returns the plain size. */
    fun addBlob(id: String, input: InputStream, onProgress: (Long) -> Unit = {}): Long {
        if (closed) throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        val part = File(files.blobs, "$id.part")
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            sc.encryptTo(SyncOnClose(FileOutputStream(part)), aadBlob(id)).use { out ->
                val buf = ByteArray(1 shl 18)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    md.update(buf, 0, n)
                    out.write(buf, 0, n)
                    total += n
                    onProgress(total)
                }
            }
            val want = md.digest()
            val md2 = MessageDigest.getInstance("SHA-256")
            var back = 0L
            sc.decryptFrom(BufferedInputStream(FileInputStream(part), 1 shl 16), aadBlob(id)).use { inp ->
                val buf = ByteArray(1 shl 18)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    md2.update(buf, 0, n)
                    back += n
                }
            }
            if (back != total || !MessageDigest.isEqual(want, md2.digest())) throw IOException(tr(R.string.lb_check_after_encrypting_failed))
            if (!part.renameTo(File(files.blobs, id))) throw IOException(tr(R.string.lb_could_not_store_the_file))
            return total
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    fun blobFile(id: String) = File(files.blobs, id)

    fun openBlob(id: String): InputStream {
        if (closed) throw IOException(tr(R.string.lb_vault_is_locked))
        return sc.decryptFrom(BufferedInputStream(FileInputStream(blobFile(id)), 1 shl 16), aadBlob(id))
    }

    fun openSeekable(id: String): SeekableByteChannel {
        if (closed) throw IOException(tr(R.string.lb_vault_is_locked))
        return sc.seekable(FileInputStream(blobFile(id)).channel, aadBlob(id))
    }

    fun writeThumb(id: String, bytes: ByteArray) {
        if (closed) return
        sc.encryptTo(FileOutputStream(File(files.thumbs, id)), aadThumb(id)).use { it.write(bytes) }
    }

    fun readThumb(id: String): ByteArray? {
        if (closed) return null
        val f = File(files.thumbs, id)
        if (!f.exists()) return null
        return try {
            sc.decryptFrom(BufferedInputStream(FileInputStream(f)), aadThumb(id)).use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
    }

    fun deleteBlob(id: String) {
        blobFile(id).delete()
        File(files.thumbs, id).delete()
    }

    /** Reads a stored file from start to end. True when every part decrypts and the size is right. */
    fun verifyBlob(item: VItem): Boolean = try {
        var n = 0L
        openBlob(item.id).use { inp ->
            val buf = ByteArray(1 shl 18)
            while (true) {
                val r = inp.read(buf)
                if (r < 0) break
                n += r
            }
        }
        n == item.size
    } catch (e: Exception) {
        false
    }

    /** Removes stored data that no entry points at (left by an interrupted import). Returns how many were removed. */
    fun removeOrphans(): Int {
        val known = _index.value.items.map { it.id }.toSet()
        var n = 0
        files.blobs.listFiles()?.forEach { f ->
            val id = f.name.removeSuffix(".part")
            if (id !in known) { if (f.delete()) n++ }
        }
        files.thumbs.listFiles()?.forEach { f -> if (f.name !in known) f.delete() }
        return n
    }

    fun usedBytes(): Long = (files.blobs.listFiles()?.sumOf { it.length() } ?: 0L)

    fun close() {
        synchronized(lock) {
            closed = true
            dataKey.fill(0)
            _index.value = VaultIndex()
        }
    }
}

open class BadBackup(message: String) : Exception(message)
class WrongBackupPassword : BadBackup(tr(R.string.lb_wrong_password_or_the_backup_file))

/**
 * One file holding the whole vault. Layout: magic, Argon2id settings and salt in the clear, then a single
 * AES-256-GCM stream keyed from the backup password that holds the main key and every stored file.
 */
object Backup {
    private val MAGIC = "LBXB1\n".toByteArray()
    private const val T_KEY = 1
    private const val T_FILE = 2
    private const val T_END = 9
    private val NAME_OK = Regex("^(index\\.bin|blobs/[0-9a-f]{32}|thumbs/[0-9a-f]{32})$")

    fun write(out: OutputStream, password: CharArray, mk: ByteArray, files: VaultFiles, progress: (Long, Long) -> Unit = { _, _ -> }) {
        val salt = Rng.bytes(16)
        val (params, key) = Kdf.deriveAdaptive(password, salt)
        val header = ByteArrayOutputStream()
        DataOutputStream(header).use {
            it.write(MAGIC)
            it.writeInt(params.memKb); it.writeInt(params.iterations); it.writeInt(params.parallelism)
            it.write(salt)
        }
        val hb = header.toByteArray()
        out.write(hb)
        val list = ArrayList<Pair<String, File>>()
        if (files.index.exists()) list.add("index.bin" to files.index)
        files.blobs.listFiles()?.filter { !it.name.endsWith(".part") }?.sortedBy { it.name }?.forEach { list.add("blobs/${it.name}" to it) }
        files.thumbs.listFiles()?.sortedBy { it.name }?.forEach { list.add("thumbs/${it.name}" to it) }
        val total = list.sumOf { it.second.length() }.coerceAtLeast(1)
        var done = 0L
        val enc = DataOutputStream(BufferedOutputStream(StreamCrypto(key).encryptTo(out, hb), 1 shl 16))
        key.fill(0)
        enc.writeByte(T_KEY); enc.writeInt(mk.size); enc.write(mk)
        val buf = ByteArray(1 shl 18)
        for ((name, f) in list) {
            if (!NAME_OK.matches(name)) continue
            val len = f.length()
            enc.writeByte(T_FILE); enc.writeUTF(name); enc.writeLong(len)
            var left = len
            FileInputStream(f).use { inp ->
                while (left > 0) {
                    val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw IOException(tr(R.string.lb_a_stored_file_changed_while_backing))
                    enc.write(buf, 0, n)
                    left -= n; done += n
                    progress(done, total)
                }
            }
        }
        enc.writeByte(T_END)
        enc.close()
    }

    /** Unpacks a backup into an empty vault folder and returns the main key. */
    fun restore(inp: InputStream, password: CharArray, target: VaultFiles, totalBytes: Long = 0, progress: (Long, Long) -> Unit = { _, _ -> }): ByteArray {
        val raw = DataInputStream(BufferedInputStream(inp, 1 shl 16))
        val magic = ByteArray(MAGIC.size)
        try { raw.readFully(magic) } catch (e: IOException) { throw BadBackup(tr(R.string.lb_this_is_not_a_lockbox_backup)) }
        if (!magic.contentEquals(MAGIC)) throw BadBackup(tr(R.string.lb_this_is_not_a_lockbox_backup))
        val params = KdfParams(raw.readInt(), raw.readInt(), raw.readInt())
        if (params.memKb !in 8192..1048576 || params.iterations !in 1..64 || params.parallelism !in 1..16) throw BadBackup(tr(R.string.lb_this_backup_is_damaged))
        val salt = ByteArray(16).also { raw.readFully(it) }
        val header = ByteArrayOutputStream()
        DataOutputStream(header).use {
            it.write(MAGIC); it.writeInt(params.memKb); it.writeInt(params.iterations); it.writeInt(params.parallelism); it.write(salt)
        }
        val key = Kdf.derive(password, salt, params)
        val dec = DataInputStream(BufferedInputStream(StreamCrypto(key).decryptFrom(raw, header.toByteArray()), 1 shl 16))
        key.fill(0)
        val first = try { dec.readUnsignedByte() } catch (e: IOException) { throw WrongBackupPassword() }
        if (first != T_KEY) throw BadBackup(tr(R.string.lb_this_backup_is_damaged))
        val mkLen = dec.readInt()
        if (mkLen != 32) throw BadBackup(tr(R.string.lb_this_backup_is_damaged))
        val mk = ByteArray(32).also { dec.readFully(it) }
        target.mkdirs()
        var done = 0L
        val buf = ByteArray(1 shl 18)
        try {
            while (true) {
                val t = dec.readUnsignedByte()
                if (t == T_END) break
                if (t != T_FILE) throw BadBackup(tr(R.string.lb_this_backup_is_damaged))
                val name = dec.readUTF()
                val len = dec.readLong()
                if (!NAME_OK.matches(name) || len < 0) throw BadBackup(tr(R.string.lb_this_backup_is_damaged))
                val f = File(target.root, name)
                var left = len
                SyncOnClose(FileOutputStream(f)).use { o ->
                    while (left > 0) {
                        val n = dec.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) throw BadBackup(tr(R.string.lb_this_backup_is_cut_short))
                        o.write(buf, 0, n)
                        left -= n; done += n
                        progress(done, totalBytes)
                    }
                }
            }
        } catch (e: BadBackup) {
            target.root.deleteRecursively()
            throw e
        } catch (e: IOException) {
            target.root.deleteRecursively()
            throw BadBackup(tr(R.string.lb_this_backup_is_cut_short_or))
        }
        return mk
    }
}
