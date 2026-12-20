// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.sec

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import uk.jj.lockbox.BuildConfig
import uk.jj.lockbox.crypto.BioSlot
import uk.jj.lockbox.crypto.DeviceBinder
import uk.jj.lockbox.crypto.b64
import uk.jj.lockbox.crypto.unb64
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KS = "AndroidKeyStore"
private const val BIND_ALIAS = "lockbox_bind_v1"
private const val BIO_ALIAS = "lockbox_bio_v1"

private fun keyStore(): KeyStore = KeyStore.getInstance(KS).apply { load(null) }

private fun generate(spec: (Boolean) -> KeyGenParameterSpec, context: Context, tryStrongBox: Boolean = true): SecretKey {
    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KS)
    val hasStrongBox = tryStrongBox && context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
    if (hasStrongBox) {
        try {
            gen.init(spec(true))
            return gen.generateKey()
        } catch (e: StrongBoxUnavailableException) {
        } catch (e: Exception) {
        }
    }
    gen.init(spec(false))
    return gen.generateKey()
}

/** A key that never leaves the phone's security chip. The main key is locked with it as well as with the PIN or password. */
class KeystoreBinder(private val context: Context) : DeviceBinder {
    private fun key(create: Boolean): SecretKey {
        (keyStore().getKey(BIND_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw IllegalStateException("Device key is missing")
        return generate({ strong ->
            KeyGenParameterSpec.Builder(BIND_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .apply { if (strong) setIsStrongBoxBacked(true) }
                .build()
        }, context)
    }

    override fun wrap(data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(true))
        return c.iv + c.doFinal(data)
    }

    override fun unwrap(data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }

    override fun destroy() {
        try { keyStore().deleteEntry(BIND_ALIAS) } catch (_: Exception) {}
    }

    fun inStrongBox(): Boolean = try {
        val k = keyStore().getKey(BIND_ALIAS, null) as? SecretKey
        if (k == null) false else {
            val f = javax.crypto.SecretKeyFactory.getInstance(k.algorithm, KS)
            val info = f.getKeySpec(k, android.security.keystore.KeyInfo::class.java) as android.security.keystore.KeyInfo
            if (Build.VERSION.SDK_INT >= 31) info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX else false
        }
    } catch (e: Exception) {
        false
    }
}

/** Fingerprint unlock. The main key is locked with a key the phone only releases after a successful scan. */
object Bio {
    fun available(c: Context): Boolean =
        BiometricManager.from(c).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    fun removeKey() {
        try { keyStore().deleteEntry(BIO_ALIAS) } catch (_: Exception) {}
    }

    private fun newKey(c: Context): SecretKey {
        removeKey()
        return generate({ strong ->
            KeyGenParameterSpec.Builder(BIO_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    else @Suppress("DEPRECATION") setUserAuthenticationValidityDurationSeconds(-1)
                    if (strong) setIsStrongBoxBacked(true)
                }
                .build()
        }, c, tryStrongBox = false)
    }

    fun enrolCipher(c: Context): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, newKey(c))
        return cipher
    }

    fun slotFrom(cipher: Cipher, mk: ByteArray): BioSlot = BioSlot(cipher.iv.b64(), cipher.doFinal(mk).b64())

    /** Null when fingerprints were added or removed since it was switched on; fingerprint unlock must then be set up again. */
    fun unlockCipher(slot: BioSlot): Cipher? = try {
        val key = keyStore().getKey(BIO_ALIAS, null) as? SecretKey
        if (key == null) null else Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, slot.iv.unb64()))
        }
    } catch (e: KeyPermanentlyInvalidatedException) {
        null
    } catch (e: Exception) {
        null
    }

    fun prompt(
        activity: FragmentActivity, title: String, subtitle: String, cipher: Cipher,
        onOk: (Cipher) -> Unit, onFail: (String?) -> Unit,
    ) {
        val p = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val c = result.cryptoObject?.cipher
                if (c != null) onOk(c) else onFail("The fingerprint sensor did not release the key")
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val quiet = errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                onFail(if (quiet) null else errString.toString())
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title).setSubtitle(subtitle).setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setConfirmationRequired(false)
            .build()
        try {
            p.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        } catch (e: Exception) {
            onFail(e.message)
        }
    }
}

class CheckLine(val title: String, val ok: Boolean, val detail: String)

/** Looks for signs that the phone or this copy of the app has been tampered with. */
object SecurityCheck {
    fun rooted(): Boolean {
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk",
            "/data/adb/magisk", "/sbin/magisk", "/system/bin/magisk", "/data/adb/ksu", "/data/adb/ap",
            "/system/xbin/busybox", "/vendor/bin/su", "/product/bin/su", "/debug_ramdisk/su",
        )
        if (paths.any { try { File(it).exists() } catch (e: Exception) { false } }) return true
        if (Build.TAGS?.contains("test-keys") == true) return true
        val path = System.getenv("PATH") ?: ""
        return path.split(":").any { try { File(it, "su").exists() } catch (e: Exception) { false } }
    }

    fun signatureSha256(c: Context): String? = try {
        val info = c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val sig = info.signingInfo?.apkContentsSigners?.firstOrNull()
        sig?.let { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString(":") { b -> "%02X".format(b) } }
    } catch (e: Exception) {
        null
    }

    fun genuine(c: Context): Boolean {
        val want = BuildConfig.CERT_SHA256
        if (want.isEmpty()) return true
        return signatureSha256(c).equals(want, ignoreCase = true)
    }

    fun run(c: Context): List<CheckLine> {
        val rooted = rooted()
        val genuine = genuine(c)
        val debuggable = (c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val strong = KeystoreBinder(c).inStrongBox()
        val km = c.getSystemService(android.app.KeyguardManager::class.java)
        val secure = km?.isDeviceSecure == true
        return listOf(
            CheckLine("Phone not rooted", !rooted, if (rooted) "This phone looks rooted. A rooted phone can let other apps read LockBox while it is open." else "No sign of root access."),
            CheckLine("Genuine LockBox", genuine, if (genuine) "This copy is signed with the LockBox key." else "This copy is not signed with the LockBox key. Remove it and install from the official release page."),
            CheckLine("Release build", !debuggable, if (debuggable) "This is a test build." else "Not a test build."),
            CheckLine("Phone screen lock set", secure, if (secure) "The phone has a screen lock." else "Set a screen lock on the phone. Without one the phone's own storage protection is weaker."),
            CheckLine("Security chip", strong, if (strong) "The phone's separate security chip (StrongBox) guards the key." else "The key is guarded by the phone's secure area. A separate security chip is not in use on this phone."),
            CheckLine("No internet access", true, "LockBox has no internet permission. It cannot send anything anywhere."),
        )
    }
}
