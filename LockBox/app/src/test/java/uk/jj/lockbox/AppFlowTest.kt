// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.lockbox.io.Importer
import uk.jj.lockbox.ui.AppState
import uk.jj.lockbox.vault.Backup
import uk.jj.lockbox.vault.LockState
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.UnlockResult
import uk.jj.lockbox.vault.Vault
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFlowTest {
    init { MainActivity.openingOff = true }
    @get:Rule
    val rule = createEmptyComposeRule()

    private lateinit var ctx: Context
    private val binder = FakeBinder()
    private val pin = "482915"

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        Vault.binderFactory = { binder }
        Vault.bioKeyRemover = {}
        File(ctx.filesDir, "vault").deleteRecursively()
        ctx.getSharedPreferences("guard", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit()
        Vault.init(ctx)
        AppState.reset()
        AppState.pendingShare.clear()
        AppState.notice = null
        assertEquals(LockState.NO_VAULT, Vault.state.value)
    }

    private fun clearWait() = ctx.getSharedPreferences("guard", Context.MODE_PRIVATE).edit().putLong("lockLen", 0).commit()

    private fun tempFile(name: String, bytes: ByteArray): File = File(ctx.cacheDir, name).also { it.writeBytes(bytes) }

    @Test
    fun vaultLifecycle() {
        val code = Vault.create("PIN", pin.toCharArray())
        assertEquals(LockState.UNLOCKED, Vault.state.value)
        assertTrue(Regex("^[0-9A-Z]{5}(-[0-9A-Z]{5}){3}$").matches(code))
        val keyText = Vault.files.keys.readText()
        assertFalse(keyText.contains(pin)); assertFalse(keyText.contains(code)); assertFalse(keyText.contains(code.replace("-", "")))

        val a = tempFile("holiday notes.txt", "the secret plan".toByteArray())
        val bData = ByteArray(1_500_000) { (it * 31).toByte() }
        val b = tempFile("scan.bin", bData)
        val rep = Importer.run(ctx, listOf(Uri.fromFile(a), Uri.fromFile(b)), null, true) { _, _, _ -> }
        assertEquals(2, rep.imported); assertTrue(rep.failed.isEmpty())
        assertEquals(2, rep.originalsRemoved + rep.originalsLeft.size)
        val store = Vault.store!!
        val items = store.index.value.items
        assertEquals(setOf("holiday notes.txt", "scan.bin"), items.map { it.name }.toSet())
        val scan = items.first { it.name == "scan.bin" }
        assertArrayEquals(bData, store.openBlob(scan.id).use { it.readBytes() })
        for (f in Vault.files.root.walkTopDown().filter { it.isFile }) {
            val t = String(f.readBytes(), Charsets.ISO_8859_1)
            assertFalse("${f.name} leaks", t.contains("the secret plan") || t.contains("holiday notes") || t.contains("scan.bin"))
        }

        Vault.lock()
        assertEquals(LockState.LOCKED, Vault.state.value); assertNull(Vault.store); assertTrue(store.closed)
        try { store.openBlob(scan.id); org.junit.Assert.fail("locked store must not open files") } catch (e: Exception) { }

        repeat(4) { assertTrue(Vault.unlock("111112".toCharArray(), "Lock screen") is UnlockResult.Wrong) }
        assertEquals(4, Vault.failCount)
        val w = Vault.unlock(pin.toCharArray(), "Lock screen")
        assertTrue("the right PIN must also wait during a lock-out", w is UnlockResult.Wait && w.ms in 20_000..30_000)
        assertEquals(LockState.LOCKED, Vault.state.value)
        clearWait()
        assertTrue(Vault.unlock(pin.toCharArray(), "Lock screen") is UnlockResult.Ok)
        assertEquals(0, Vault.failCount)
        val log = Vault.readIntruders()
        assertEquals(4, log.size); assertEquals("Lock screen", log[0].source); assertNull(log[0].photo)
        Vault.attachIntruderPhoto(Vault.lastIntruderFile(), "Lock screen", byteArrayOf(1, 2, 3))
        assertEquals(4, Vault.readIntruders().size)
        assertArrayEquals(byteArrayOf(1, 2, 3), Vault.readIntruders()[0].photo)

        Vault.changeSecret("PASSWORD", "correct horse battery".toCharArray())
        Vault.lock()
        assertTrue(Vault.unlock(pin.toCharArray(), "Lock screen") is UnlockResult.Wrong)
        assertTrue(Vault.unlock("correct horse battery".toCharArray(), "Lock screen") is UnlockResult.Ok)
        assertEquals("PASSWORD", Vault.method)

        Vault.lock()
        assertTrue(Vault.unlock(uk.jj.lockbox.crypto.RecoveryCode.normalise(code.lowercase()), "Recovery code", recovery = true) is UnlockResult.Ok)
        assertTrue(Vault.mustSetNewSecret)
        val code2 = Vault.newRecoveryCode()
        Vault.lock()
        assertTrue(Vault.unlock(uk.jj.lockbox.crypto.RecoveryCode.normalise(code), "Recovery code", recovery = true) is UnlockResult.Wrong)
        binder.broken = true
        val failed = Vault.unlock("correct horse battery".toCharArray(), "Lock screen")
        assertTrue("a lost device key is reported, not counted as a wrong try", failed is UnlockResult.Failed)
        assertTrue(Vault.unlock(uk.jj.lockbox.crypto.RecoveryCode.normalise(code2), "Recovery code", recovery = true) is UnlockResult.Ok)
        binder.broken = false

        val bos = ByteArrayOutputStream()
        Vault.backupTo(bos, "backup password 1".toCharArray()) { _, _ -> }
        Vault.wipe()
        assertEquals(LockState.NO_VAULT, Vault.state.value)
        assertFalse(Vault.files.root.exists())
        val mk = Backup.restore(ByteArrayInputStream(bos.toByteArray()), "backup password 1".toCharArray(), Vault.files)
        Vault.create("PIN", pin.toCharArray(), mk)
        val restored = Vault.store!!
        assertEquals(2, restored.index.value.items.size)
        assertArrayEquals(bData, restored.openBlob(scan.id).use { it.readBytes() })
        assertEquals("the secret plan", restored.openBlob(restored.index.value.items.first { it.name.endsWith(".txt") }.id).use { String(it.readBytes()) })

        // A fresh start of the app finds the vault and keeps it locked.
        Vault.lock()
        Vault.init(ctx)
        assertEquals(LockState.LOCKED, Vault.state.value)
        // A damaged key file must never cause the vault to be deleted.
        val good = Vault.files.keys.readBytes()
        Vault.files.keys.writeText("{broken")
        Vault.init(ctx)
        assertEquals(LockState.LOCKED, Vault.state.value)
        assertTrue(Vault.files.blobs.listFiles()!!.isNotEmpty())
        assertTrue("the spare copy of the key file is used", Vault.unlock(pin.toCharArray(), "Lock screen") is UnlockResult.Ok)
        Vault.lock()
        File(Vault.files.root, "keys.bak").delete()
        Vault.init(ctx)
        assertTrue(Vault.keyFileBroken); assertTrue(Vault.files.blobs.listFiles()!!.isNotEmpty())
        assertTrue(Vault.unlock(pin.toCharArray(), "Lock screen") is UnlockResult.Failed)
        Vault.files.keys.writeBytes(good)
        Vault.init(ctx)
        assertTrue(Vault.unlock(pin.toCharArray(), "Lock screen") is UnlockResult.Ok)

        Prefs.wipeAfter = 5
        Vault.lock()
        repeat(4) { clearWait(); assertTrue(Vault.unlock("000001".toCharArray(), "Calculator") is UnlockResult.Wrong) }
        clearWait()
        assertTrue(Vault.unlock("000001".toCharArray(), "Calculator") is UnlockResult.Wiped)
        assertEquals(LockState.NO_VAULT, Vault.state.value)
        assertFalse(Vault.files.root.exists())
        assertEquals(0, Prefs.wipeAfter)
    }

    @Test
    fun shortPinsMustBeReplacedAndWaitsIgnoreTheClock() {
        Vault.create("PIN", "48291".toCharArray()); Vault.lock()
        assertTrue(Vault.unlock("48291".toCharArray(), "Lock screen") is UnlockResult.Ok)
        assertTrue("a 5-digit PIN must be replaced", Vault.mustSetNewSecret && Vault.shortPinUpgrade)
        Vault.changeSecret("PIN", "4829157".toCharArray()); Vault.shortPinUpgrade = false; Vault.lock()
        assertTrue(Vault.unlock("4829157".toCharArray(), "Lock screen") is UnlockResult.Ok)
        assertFalse(Vault.mustSetNewSecret); assertFalse(Vault.shortPinUpgrade); Vault.lock()
        // A wait saved by 1.0.1 as a date and time is carried over, then timed by the running clock only.
        val now = System.currentTimeMillis()
        ctx.getSharedPreferences("guard", Context.MODE_PRIVATE).edit().putInt("fails", 6).putLong("lockSet", now).putLong("lockUntil", now + 300_000).commit()
        assertTrue(Vault.remainingWaitMs() in 290_000L..300_000L)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(2))
        assertTrue(Vault.remainingWaitMs() in 170_000L..180_000L)
        assertTrue(Vault.unlock("4829157".toCharArray(), "Lock screen") is UnlockResult.Wait)
    }

    private fun ComposeTestRule.waitText(text: String, ms: Long = 60_000) =
        waitUntil(ms) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeTestRule.tapPin(p: String) {
        p.forEach { d -> onNode(hasText(d.toString()) and hasClickAction()).performClick() }
        onNodeWithContentDescription("OK").performClick()
    }

    private fun tap(text: String) {
        val n = rule.onNodeWithText(text)
        try { n.performScrollTo() } catch (_: AssertionError) { }
        n.performClick()
    }

    private fun back(s: ActivityScenario<MainActivity>) {
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test
    fun screensOpenAndWork() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            tap("Create my LockBox")
            tap("PIN only")
            tap("Continue")
            rule.onNodeWithText("Choose a PIN").assertIsDisplayed()
            rule.tapPin("1234")
            rule.onNodeWithText("Use at least 6 digits.").assertIsDisplayed()
            rule.tapPin("123456")
            rule.onNodeWithText("That PIN is too easy to guess.").assertIsDisplayed()
            rule.tapPin(pin)
            rule.onNodeWithText("Enter the PIN again").assertIsDisplayed()
            rule.tapPin(pin)
            rule.waitText("Your recovery code")
            assertEquals(LockState.UNLOCKED, Vault.state.value)
            assertNotNull(AppState.recoveryCode)
            tap("I have written the code down")
            tap("Continue")
            rule.waitText("Before you put anything in")
            rule.onNodeWithText("Uninstalling LockBox deletes everything in it").assertExists()
            rule.onNodeWithText("Open my LockBox").performScrollTo().assertIsNotEnabled()
            tap("I have read and understood these")
            tap("Open my LockBox")
            rule.waitText("Add files")
            listOf("Photos", "Videos", "My Files", "Notes", "Cards", "Recycle bin", "Break-ins").forEach { rule.onNodeWithText(it).assertIsDisplayed() }

            tap("Settings")
            rule.waitText("Unlocking")
            tap("Help and important notes")
            rule.waitText("What deletes your LockBox")
            rule.onNodeWithText("Tap the tick after your PIN").assertExists()
            rule.onNodeWithText("How to open LockBox from the calculator").assertExists()
            back(s)
            tap("App icon and name")
            tap("Calculator (calculator icon)")
            rule.waitText("How to get back in")
            rule.onNodeWithText("Turn on").assertIsNotEnabled()
            tap("I know how to get back in")
            tap("Turn on")
            rule.waitForIdle()
            assertEquals(1, Prefs.disguise)
            rule.onNodeWithText("To open LockBox from the calculator: type your PIN on the calculator and press =. Or hold = for three seconds to see the normal lock screen.").assertExists()
            tap("App icon and name")
            tap("LockBox (standard icon)")
            rule.waitForIdle()
            assertEquals(0, Prefs.disguise)
            tap("Security check")
            rule.waitText("Phone not rooted")
            rule.onNodeWithText("No internet access").assertExists()
            back(s)
            tap("Back up and restore")
            rule.waitText("Is backing up safe?")
            back(s)
            tap("Check all files")
            tap("Check now")
            rule.waitText("All 0 files are fine")
            back(s)
            tap("Check for updates")
            rule.waitText("Copy link")
            rule.onNodeWithText("https://torusapps.com/lockbox/").assertExists()
            back(s)
            tap("PIN or password")
            rule.waitText("Choose what to unlock with from now on.")
            back(s)
            tap("Lock after no touches for")
            tap("1 minute")
            assertEquals(60, Prefs.autoLockSeconds)
            back(s)
            rule.waitText("Add files")

            tap("Notes")
            rule.onNodeWithContentDescription("New note").performClick()
            rule.onNodeWithText("Title").performTextInput("Door code")
            rule.onNodeWithText("Write here").performTextInput("1978 then hash")
            back(s)
            rule.waitText("Door code")
            assertEquals("1978 then hash", Vault.store!!.index.value.notes.single().body)
            back(s)

            tap("Cards")
            rule.onNodeWithContentDescription("New card").performClick()
            tap("Wi-Fi")
            rule.onNodeWithText("Network name").performTextInput("Home")
            rule.onNodeWithContentDescription("Save").performClick()
            rule.waitForIdle()
            assertEquals("Home", Vault.store!!.index.value.cards.single().fields[0].value)
            back(s)

            // Add real files, then open each viewer.
            val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
            val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            val files = listOf(tempFile("shopping.txt", "milk and eggs".toByteArray()), tempFile("red.png", png), tempFile("data.xyz", ByteArray(10)))
            val rep = Importer.run(ctx, files.map { Uri.fromFile(it) }, null, false) { _, _, _ -> }
            assertEquals(3, rep.imported)
            tap("My Files")
            rule.waitText("shopping.txt")
            tap("shopping.txt")
            rule.waitText("milk and eggs")
            back(s)
            rule.onNodeWithContentDescription("red.png").performClick()
            rule.waitText("red.png")
            rule.onNodeWithContentDescription("Details").assertExists()
            back(s)
            rule.waitText("shopping.txt")
            tap("data.xyz")
            rule.waitText("Move to recycle bin")
            tap("Move to recycle bin")
            rule.waitForIdle()
            assertNotNull(Vault.store!!.index.value.items.first { it.name == "data.xyz" }.deletedAt)
            back(s)
            tap("Recycle bin")
            rule.waitText("data.xyz")
            back(s)
            tap("Break-ins")
            rule.waitText("No wrong tries recorded.")
            back(s)

            // Lock, wrong PIN, right PIN.
            s.onActivity { Vault.lock() }
            rule.waitText("Enter your PIN, then tap the tick")
            rule.tapPin("999990")
            rule.waitText("Wrong PIN.")
            rule.tapPin(pin)
            rule.waitText("Add files")
            assertEquals(LockState.UNLOCKED, Vault.state.value)
            tap("Break-ins")
            rule.waitText("Wrong try on: Lock screen")
            back(s)

            // Calculator disguise: real sums, PIN then = opens, hold = shows the lock screen.
            s.onActivity { Disguise.apply(it, 1); Vault.lock() }
            rule.waitText("÷")
            listOf("2", "+", "3").forEach { rule.onNode(hasText(it) and hasClickAction()).performClick() }
            tap("=")
            rule.waitText("5")
            assertEquals(LockState.LOCKED, Vault.state.value)
            tap("C")
            rule.onNodeWithText("=").performTouchInput { down(center); advanceEventTime(3200); up() }
            rule.waitText("Enter your PIN, then tap the tick")
            back(s)
            rule.waitText("÷")
            pin.forEach { d -> rule.onNode(hasText(d.toString()) and hasClickAction()).performClick() }
            tap("=")
            rule.waitText("Add files")
            assertEquals(LockState.UNLOCKED, Vault.state.value)
            s.onActivity { Disguise.apply(it, 0) }
        }
    }
}
