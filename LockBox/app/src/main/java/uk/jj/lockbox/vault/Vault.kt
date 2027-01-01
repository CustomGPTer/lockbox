// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.vault

import uk.jj.lockbox.*

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uk.jj.lockbox.crypto.Aead
import uk.jj.lockbox.crypto.BioSlot
import uk.jj.lockbox.crypto.DeviceBinder
import uk.jj.lockbox.crypto.DeviceKeyException
import uk.jj.lockbox.crypto.KeyFile
import uk.jj.lockbox.crypto.KeySlots
import uk.jj.lockbox.crypto.RecoveryCode
import uk.jj.lockbox.crypto.Rng
import uk.jj.lockbox.crypto.SealedBox
import uk.jj.lockbox.crypto.Throttle
import uk.jj.lockbox.crypto.b64
import uk.jj.lockbox.crypto.unb64
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream

enum class LockState { NO_VAULT, LOCKED, UNLOCKED }

sealed class UnlockResult {
    object Ok : UnlockResult()
    object Wrong : UnlockResult()
    class Wait(val ms: Long) : UnlockResult()
    object Wiped : UnlockResult()
    class Failed(val message: String) : UnlockResult()
}

class IntruderEntry(val file: File, val time: Long, val source: String, val photo: ByteArray?)

/** App settings. Nothing secret is kept here. */
object Prefs {
    lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) = sp.edit().putInt("theme", v).apply()
    var autoLockSeconds: Int
        get() = sp.getInt("autoLockSeconds", 30)
        set(v) = sp.edit().putInt("autoLockSeconds", v).apply()
    var lockOnScreenOff: Boolean
        get() = sp.getBoolean("lockOnScreenOff", true)
        set(v) = sp.edit().putBoolean("lockOnScreenOff", v).apply()
    var removeOriginals: Boolean
        get() = sp.getBoolean("removeOriginals", true)
        set(v) = sp.edit().putBoolean("removeOriginals", v).apply()
    var allowOpenWith: Boolean
        get() = sp.getBoolean("allowOpenWith", false)
        set(v) = sp.edit().putBoolean("allowOpenWith", v).apply()
    var intruderPhoto: Boolean
        get() = sp.getBoolean("intruderPhoto", false)
        set(v) = sp.edit().putBoolean("intruderPhoto", v).apply()
    var wipeAfter: Int
        get() = sp.getInt("wipeAfter", 0)
        set(v) = sp.edit().putInt("wipeAfter", v).apply()
    var disguise: Int
        get() = sp.getInt("disguise", 0)
        set(v) = sp.edit().putInt("disguise", v).apply()
    var clipboardSeconds: Int
        get() = sp.getInt("clipboardSeconds", 30)
        set(v) = sp.edit().putInt("clipboardSeconds", v).apply()
    var faceDownLock: Boolean
        get() = sp.getBoolean("faceDownLock", false)
        set(v) = sp.edit().putBoolean("faceDownLock", v).apply()
    var shakeLock: Boolean
        get() = sp.getBoolean("shakeLock", false)
        set(v) = sp.edit().putBoolean("shakeLock", v).apply()
    var gridView: Boolean
        get() = sp.getBoolean("gridView", true)
        set(v) = sp.edit().putBoolean("gridView", v).apply()
    var sort: Int
        get() = sp.getInt("sort", 0)
        set(v) = sp.edit().putInt("sort", v).apply()
    var rootWarned: Boolean
        get() = sp.getBoolean("rootWarned", false)
        set(v) = sp.edit().putBoolean("rootWarned", v).apply()
    var seenIntruderCount: Int
        get() = sp.getInt("seenIntruderCount", 0)
        set(v) = sp.edit().putInt("seenIntruderCount", v).apply()

    fun reset() { sp.edit().clear().apply() }
}

/** The one vault on this phone: creating it, opening it, shutting it. */
object Vault {
    lateinit var app: Context
    lateinit var files: VaultFiles
    private lateinit var guard: SharedPreferences
    var binderFactory: () -> DeviceBinder = { throw IllegalStateException(tr(R.string.lb_no_device_binder)) }
    var bioKeyRemover: () -> Unit = {}

    private val _state = MutableStateFlow(LockState.NO_VAULT)
    val state: StateFlow<LockState> = _state

    @Volatile var store: VaultStore? = null
        private set
    @Volatile private var mk: ByteArray? = null
    @Volatile var keyFile: KeyFile? = null
        private set

    /** Set after opening with the recovery code, so the app asks for a new PIN or password straight away. */
    @Volatile var mustSetNewSecret = false
    /** True when the new PIN is being asked for because the old one is shorter than [MIN_PIN] digits. */
    @Volatile var shortPinUpgrade = false
    const val MIN_PIN = 6
    val onLock = ArrayList<() -> Unit>()
    val onUnlock = ArrayList<() -> Unit>()

    /** True when a key file is on the phone but could not be read. Nothing is deleted in that case. */
    @Volatile var keyFileBroken = false
        private set

    fun init(context: Context) {
        app = context.applicationContext
        Prefs.init(app)
        guard = app.getSharedPreferences("guard", Context.MODE_PRIVATE)
        files = VaultFiles(File(app.filesDir, "vault"))
        val tmp = File(files.root, "keys.tmp")
        val bak = File(files.root, "keys.bak")
        if (!files.keys.exists() && tmp.exists()) tmp.renameTo(files.keys)
        keyFile = readKeyFile(files.keys) ?: readKeyFile(bak)
        val anyKeyFile = files.keys.exists() || bak.exists()
        keyFileBroken = keyFile == null && anyKeyFile
        // Files with no key file at all are the remains of a restore that was never finished.
        if (!anyKeyFile && files.root.exists()) files.root.deleteRecursively()
        _state.value = if (anyKeyFile) LockState.LOCKED else LockState.NO_VAULT
    }

    private fun readKeyFile(f: File): KeyFile? = try {
        if (f.exists()) J.decodeFromString(KeyFile.serializer(), f.readText()) else null
    } catch (e: Exception) {
        null
    }

    private fun saveKeyFile(kf: KeyFile) {
        val bytes = J.encodeToString(KeyFile.serializer(), kf).toByteArray()
        val tmp = File(files.root, "keys.tmp")
        SyncOnClose(FileOutputStream(tmp)).use { it.write(bytes) }
        if (!tmp.renameTo(files.keys)) throw java.io.IOException(tr(R.string.lb_could_not_save_keys))
        try { SyncOnClose(FileOutputStream(File(files.root, "keys.bak"))).use { it.write(bytes) } } catch (_: Exception) {}
        keyFile = kf
        keyFileBroken = false
    }

    val isUnlocked: Boolean get() = _state.value == LockState.UNLOCKED
    val method: String get() = keyFile?.method ?: "PIN"
    val hasBio: Boolean get() = keyFile?.bio != null

    private fun bootCount(): Int = try {
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT)
    } catch (e: Exception) {
        -1
    }

    /** Fingerprint is only offered once the PIN or password has been used since the phone was last switched on. */
    val bioAllowedNow: Boolean
        get() = hasBio && guard.getInt("secretBoot", -2) == bootCount() && remainingWaitMs() == 0L

    /**
     * Waits are timed with the phone's running clock (elapsedRealtime), which nobody can change,
     * not the date and time, so moving the clock forward or back does not shorten a wait.
     * Restarting the phone starts the current wait again in full.
     */
    private fun rt(): Long = android.os.SystemClock.elapsedRealtime()

    /** Waits set by 1.0.1 and earlier were stored as a date and time; turn them into a running-clock wait. */
    private fun migrateOldWait() {
        val until = guard.getLong("lockUntil", 0)
        if (until == 0L && !guard.contains("lockSet")) return
        val left = if (until == 0L) 0L else (until - System.currentTimeMillis()).coerceIn(0L, Throttle.waitSeconds(guard.getInt("fails", 0)) * 1000)
        guard.edit().remove("lockUntil").remove("lockSet").putLong("lockLen", left).putLong("lockStart", rt()).putInt("lockBoot", bootCount()).apply()
    }

    fun remainingWaitMs(): Long {
        migrateOldWait()
        val len = guard.getLong("lockLen", 0)
        if (len <= 0L) return 0
        val start = guard.getLong("lockStart", 0)
        val boot = guard.getInt("lockBoot", -2)
        val now = rt()
        val b = bootCount()
        if (b != boot || now < start) {
            guard.edit().putLong("lockStart", now).putInt("lockBoot", b).apply()
            return len
        }
        return (len - (now - start)).coerceAtLeast(0)
    }

    val failCount: Int get() = guard.getInt("fails", 0)

    /** Makes a new vault. With [restoredMk] the files of a restored backup are already in place. Returns the recovery code. */
    @Synchronized
    fun create(method: String, secret: CharArray, restoredMk: ByteArray? = null, beforeOpen: (String) -> Unit = {}): String {
        files.mkdirs()
        val key = restoredMk ?: Rng.bytes(32)
        val vaultId = Rng.bytes(16)
        val binder = binderFactory()
        val primary = KeySlots.create(secret, key, vaultId, "primary", binder)
        val code = RecoveryCode.generate()
        val recovery = KeySlots.create(RecoveryCode.normalise(code), key, vaultId, "recovery", null)
        val s = VaultStore(files, key)
        s.load()
        var pub = s.index.value.sealPub
        if (pub == null || s.index.value.sealPriv == null) {
            val (p, q) = SealedBox.newKeyPair()
            s.update { it.copy(sealPub = p.b64(), sealPriv = q.b64()) }
            pub = p.b64()
        }
        saveKeyFile(KeyFile(vaultId = vaultId.b64(), method = method, primary = primary, recovery = recovery, sealPub = pub))
        guard.edit().clear().putInt("secretBoot", bootCount()).apply()
        store = s
        mk = key
        beforeOpen(code)
        onUnlock.toList().forEach { try { it() } catch (_: Exception) {} }
        _state.value = LockState.UNLOCKED
        return code
    }

    @Synchronized
    fun unlock(secret: CharArray, source: String, recovery: Boolean = false, photo: (() -> Unit)? = null): UnlockResult {
        val kf = keyFile ?: return UnlockResult.Failed(
            if (keyFileBroken) tr(R.string.lb_lockbox_s_key_file_could_not)
            else tr(R.string.lb_there_is_no_vault_on_this),
        )
        if (isUnlocked) return UnlockResult.Ok
        val wait = remainingWaitMs()
        if (wait > 0) return UnlockResult.Wait(wait)
        val vaultId = kf.vaultId.unb64()
        val key = try {
            if (recovery) KeySlots.open(kf.recovery, secret, vaultId, "recovery", null)
            else KeySlots.open(kf.primary, secret, vaultId, "primary", binderFactory())
        } catch (e: DeviceKeyException) {
            return UnlockResult.Failed(tr(R.string.lb_this_phone_s_security_key_could))
        } catch (e: OutOfMemoryError) {
            System.gc()
            return UnlockResult.Failed(tr(R.string.lb_the_phone_is_short_of_memory))
        } catch (e: Exception) {
            return UnlockResult.Failed(tr(R.string.lb_could_not_check, e.message))
        }
        if (key == null) {
            val fails = failCount + 1
            val w = Throttle.waitSeconds(fails) * 1000
            guard.edit().putInt("fails", fails).putLong("lockLen", w).putLong("lockStart", rt()).putInt("lockBoot", bootCount()).apply()
            logIntruder(source, null)
            photo?.invoke()
            val limit = Prefs.wipeAfter
            if (limit > 0 && fails >= limit) {
                wipe(keepDisguise = true)
                return UnlockResult.Wiped
            }
            return UnlockResult.Wrong
        }
        return try {
            // A PIN shorter than 6 digits (allowed before 1.0.2) must be replaced straight away.
            shortPinUpgrade = !recovery && kf.method == "PIN" && secret.size < MIN_PIN
            mustSetNewSecret = recovery || shortPinUpgrade
            open(key, usedSecret = !recovery)
            UnlockResult.Ok
        } catch (e: Exception) {
            mustSetNewSecret = false
            UnlockResult.Failed(e.message ?: tr(R.string.lb_the_vault_could_not_be_opened))
        }
    }

    /** Opens with the key released by the fingerprint sensor. */
    @Synchronized
    fun unlockWithBio(key: ByteArray): UnlockResult = try {
        open(key, usedSecret = false)
        UnlockResult.Ok
    } catch (e: Exception) {
        UnlockResult.Failed(e.message ?: tr(R.string.lb_the_vault_could_not_be_opened))
    }

    private fun open(key: ByteArray, usedSecret: Boolean) {
        val s = VaultStore(files, key)
        s.load()
        store = s
        mk = key
        val e = guard.edit().putInt("fails", 0).putLong("lockLen", 0).remove("lockUntil").remove("lockSet")
        if (usedSecret) e.putInt("secretBoot", bootCount())
        e.apply()
        purgeBin(s)
        onUnlock.toList().forEach { try { it() } catch (_: Exception) {} }
        _state.value = LockState.UNLOCKED
    }

    private fun purgeBin(s: VaultStore) {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        val old = s.index.value.items.filter { it.deletedAt != null && it.deletedAt < cutoff }
        if (old.isEmpty()) return
        try {
            s.update { idx -> idx.copy(items = idx.items.filter { i -> old.none { it.id == i.id } }) }
            old.forEach { s.deleteBlob(it.id) }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun lock() {
        if (_state.value != LockState.UNLOCKED) return
        store?.close()
        store = null
        mk?.fill(0)
        mk = null
        mustSetNewSecret = false
        _state.value = LockState.LOCKED
        onLock.toList().forEach { try { it() } catch (_: Exception) {} }
    }

    @Synchronized
    fun changeSecret(method: String, secret: CharArray) {
        val kf = keyFile ?: throw IllegalStateException(tr(R.string.lb_no_vault))
        val key = mk ?: throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        val primary = KeySlots.create(secret, key, kf.vaultId.unb64(), "primary", binderFactory())
        saveKeyFile(kf.copy(method = method, primary = primary))
        guard.edit().putInt("secretBoot", bootCount()).apply()
        mustSetNewSecret = false
    }

    @Synchronized
    fun newRecoveryCode(): String {
        val kf = keyFile ?: throw IllegalStateException(tr(R.string.lb_no_vault))
        val key = mk ?: throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        val code = RecoveryCode.generate()
        saveKeyFile(kf.copy(recovery = KeySlots.create(RecoveryCode.normalise(code), key, kf.vaultId.unb64(), "recovery", null)))
        return code
    }

    /** Hands the main key to [seal], which must encrypt it with the fingerprint-protected key. */
    @Synchronized
    fun enableBio(seal: (ByteArray) -> BioSlot) {
        val kf = keyFile ?: throw IllegalStateException(tr(R.string.lb_no_vault))
        val key = mk ?: throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        saveKeyFile(kf.copy(bio = seal(key)))
    }

    @Synchronized
    fun disableBio() {
        val kf = keyFile ?: return
        if (kf.bio != null) saveKeyFile(kf.copy(bio = null))
        bioKeyRemover()
    }

    fun backupTo(out: java.io.OutputStream, password: CharArray, progress: (Long, Long) -> Unit) {
        val key = mk ?: throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        if (store == null) throw IllegalStateException(tr(R.string.lb_vault_is_locked))
        Backup.write(out, password, key, files, progress)
    }

    /** Destroys the keys first, so the stored files are unreadable even before they are deleted. */
    @Synchronized
    fun wipe(keepDisguise: Boolean = false) {
        store?.close(); store = null
        mk?.fill(0); mk = null
        files.keys.delete()
        File(files.root, "keys.bak").delete()
        File(files.root, "keys.tmp").delete()
        keyFile = null
        keyFileBroken = false
        try { binderFactory().destroy() } catch (_: Exception) {}
        try { bioKeyRemover() } catch (_: Exception) {}
        files.root.deleteRecursively()
        guard.edit().clear().apply()
        val d = Prefs.disguise
        val theme = Prefs.theme
        Prefs.reset()
        Prefs.theme = theme
        if (keepDisguise) Prefs.disguise = d
        mustSetNewSecret = false
        _state.value = LockState.NO_VAULT
        onLock.toList().forEach { try { it() } catch (_: Exception) {} }
    }

    // ---- break-in log: written while locked, readable only once unlocked ----

    fun logIntruder(source: String, photo: ByteArray?, time: Long = System.currentTimeMillis()): File? {
        val pub = keyFile?.sealPub ?: return null
        return try {
            val bos = ByteArrayOutputStream()
            DataOutputStream(bos).use {
                it.writeLong(time); it.writeUTF(source)
                it.writeInt(photo?.size ?: 0)
                if (photo != null) it.write(photo)
            }
            files.intruder.mkdirs()
            val f = File(files.intruder, "$time-${Rng.bytes(4).joinToString("") { b -> "%02x".format(b) }}.bin")
            f.writeBytes(SealedBox.seal(pub.unb64(), bos.toByteArray()))
            trimIntruder()
            f
        } catch (e: Exception) {
            null
        }
    }

    /** Adds the photo to the entry just written for the same wrong try. */
    fun attachIntruderPhoto(entry: File?, source: String, photo: ByteArray) {
        val time = entry?.name?.substringBefore('-')?.toLongOrNull() ?: System.currentTimeMillis()
        if (logIntruder(source, photo, time) != null) entry?.delete()
    }

    private fun trimIntruder() {
        val all = files.intruder.listFiles()?.sortedBy { it.name } ?: return
        if (all.size > 100) all.take(all.size - 100).forEach { it.delete() }
    }

    fun intruderCount(): Int = files.intruder.listFiles()?.size ?: 0
    fun lastIntruderFile(): File? = files.intruder.listFiles()?.maxByOrNull { it.name }

    fun readIntruders(): List<IntruderEntry> {
        val idx = store?.index?.value ?: return emptyList()
        val priv = idx.sealPriv?.unb64() ?: return emptyList()
        val pub = idx.sealPub?.unb64() ?: return emptyList()
        val out = ArrayList<IntruderEntry>()
        files.intruder.listFiles()?.sortedByDescending { it.name }?.forEach { f ->
            val plain = SealedBox.open(priv, pub, f.readBytes()) ?: return@forEach
            try {
                val d = DataInputStream(plain.inputStream())
                val time = d.readLong(); val src = d.readUTF(); val n = d.readInt()
                val photo = if (n > 0) ByteArray(n).also { d.readFully(it) } else null
                out.add(IntruderEntry(f, time, src, photo))
            } catch (_: Exception) {
            }
        }
        return out
    }

    fun clearIntruders() {
        files.intruder.listFiles()?.forEach { it.delete() }
        Prefs.seenIntruderCount = 0
    }

    /** Used by tests and by the fingerprint code to check a released key really is the main key. */
    fun sealSelfTest(): Boolean = mk?.let { Aead.open(it, Aead.seal(it, byteArrayOf(1), byteArrayOf()), byteArrayOf()) != null } ?: false
}
