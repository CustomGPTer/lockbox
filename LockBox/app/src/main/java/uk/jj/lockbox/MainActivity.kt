// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import uk.jj.lockbox.ui.AboutScreen
import uk.jj.lockbox.ui.AppState
import uk.jj.lockbox.ui.BackupScreen
import uk.jj.lockbox.ui.BrowserScreen
import uk.jj.lockbox.ui.CalculatorScreen
import uk.jj.lockbox.ui.CardEditScreen
import uk.jj.lockbox.ui.CardsScreen
import uk.jj.lockbox.ui.ChangeSecretScreen
import uk.jj.lockbox.ui.ChecksScreen
import uk.jj.lockbox.ui.HealthScreen
import uk.jj.lockbox.ui.HomeScreen
import uk.jj.lockbox.ui.IntrudersScreen
import uk.jj.lockbox.ui.LockBoxTheme
import uk.jj.lockbox.ui.LockScreen
import uk.jj.lockbox.ui.NoteEditScreen
import uk.jj.lockbox.ui.NotesScreen
import uk.jj.lockbox.ui.Onboarding
import uk.jj.lockbox.ui.PdfScreen
import uk.jj.lockbox.ui.PhotoViewer
import uk.jj.lockbox.ui.PlayerScreen
import uk.jj.lockbox.ui.RecoveryCodeScreen
import uk.jj.lockbox.ui.Screen
import uk.jj.lockbox.ui.SettingsScreen
import uk.jj.lockbox.ui.TextScreen
import uk.jj.lockbox.ui.enrolBio
import uk.jj.lockbox.ui.isDark
import uk.jj.lockbox.ui.loadTheme
import uk.jj.lockbox.vault.LockState
import uk.jj.lockbox.vault.Vault

class MainActivity : FragmentActivity() {
    companion object { @JvmStatic var openingOff = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        loadTheme()
        applyTaskLabel()
        handleIntent(intent)
        // Animated opening on a cold start, never while LockBox is disguised as a calculator.
        val firstStart = savedInstanceState == null && !openingOff && !Disguise.on
        setContent {
            LocalizedContent(this@MainActivity) {
            var opening by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(firstStart) }
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                Root(this@MainActivity)
                if (opening) OpeningScreen(tr(R.string.app_name), tr(R.string.lb_an_encrypted_private_folder), androidx.compose.ui.graphics.Color(0xFF0B0F16),
                    androidx.compose.ui.graphics.Color.White, androidx.compose.ui.graphics.Color(0xFF3E91FF), androidx.compose.ui.graphics.Color(0xFF2470E0),
                    onFinished = { opening = false })
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Language.refresh()
        applyTaskLabel()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        val uris: List<Uri> = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            if (Vault.isUnlocked) { AppState.stack.clear(); AppState.stack.add(Screen.Home) }
            AppState.pendingShare.clear()
            AppState.pendingShare.addAll(uris)
        }
    }

    fun applyTaskLabel() {
        val label = if (Disguise.on) Disguise.NAMES[uk.jj.lockbox.vault.Prefs.disguise.coerceIn(0, Disguise.NAMES.size - 1)] else tr(R.string.app_name)
        try {
            if (Build.VERSION.SDK_INT >= 33) setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel(label).build())
            else @Suppress("DEPRECATION") setTaskDescription(ActivityManager.TaskDescription(label))
        } catch (_: Exception) {
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        LockManager.touch()
        return super.dispatchTouchEvent(ev)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        LockManager.touch()
    }

    override fun onStart() {
        super.onStart()
        LockManager.setForeground(true)
        applyTaskLabel()
    }

    override fun onStop() {
        super.onStop()
        LockManager.setForeground(false)
    }
}

@Composable
fun Root(activity: MainActivity) {
    val state by Vault.state.collectAsState()
    val dark = isDark(isSystemInDarkTheme())
    val code = AppState.recoveryCode
    val disguised = Disguise.on && !AppState.revealed && state != LockState.UNLOCKED
    val top = AppState.stack.lastOrNull()
    val darkBars = dark || disguised || (state == LockState.UNLOCKED && (top is Screen.Photos || top is Screen.Play || top is Screen.Pdf))
    SideEffect {
        val style = if (darkBars) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        activity.enableEdgeToEdge(style, style)
    }
    LockBoxTheme(dark) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when {
                state == LockState.UNLOCKED && code != null -> RecoveryCodeScreen(activity, code) {
                    AppState.recoveryCode = null
                    if (!AppState.startNotes && AppState.offerBio) {
                        AppState.offerBio = false
                        enrolBio(activity) { msg -> if (msg != null) AppState.notice = msg }
                    }
                }
                state == LockState.UNLOCKED && AppState.startNotes -> uk.jj.lockbox.ui.StartNotesScreen(activity) {
                    AppState.startNotes = false
                    if (AppState.offerBio) {
                        AppState.offerBio = false
                        enrolBio(activity) { msg -> if (msg != null) AppState.notice = msg }
                    }
                }
                state == LockState.UNLOCKED -> MainNav(activity)
                disguised -> CalculatorScreen(activity)
                state == LockState.LOCKED -> {
                    BackHandler(enabled = Disguise.on) { AppState.revealed = false }
                    LockScreen(activity)
                }
                else -> {
                    BackHandler(enabled = Disguise.on) { AppState.revealed = false }
                    Onboarding(activity)
                }
            }
        }
    }
}

@Composable
fun MainNav(activity: MainActivity) {
    val store = Vault.store ?: return
    val idx by store.index.collectAsState()
    BackHandler(enabled = AppState.stack.size > 1) { AppState.pop() }
    LaunchedEffect(Unit) {
        if (Vault.mustSetNewSecret) {
            Vault.mustSetNewSecret = false
            AppState.stack.add(Screen.ChangeSecret)
            AppState.notice = if (Vault.shortPinUpgrade) tr(R.string.lb_pins_now_need_at_least_digits, Vault.MIN_PIN, Vault.MIN_PIN)
                else (if (Vault.method == "PIN") tr(R.string.lb_you_re_in_now_set_a) else tr(R.string.lb_you_re_in_now_set_a_alt))
            Vault.shortPinUpgrade = false
        }
    }
    val depth = AppState.stack.size
    val s = AppState.stack.lastOrNull() ?: Screen.Home
    key(depth, s) {
        when (s) {
            Screen.Home -> HomeScreen(activity, store)
            is Screen.Browse -> BrowserScreen(activity, store, s.filter)
            is Screen.Photos -> PhotoViewer(activity, store, s.ids, s.start)
            is Screen.Play, is Screen.Pdf, is Screen.Text -> {
                val id = when (s) { is Screen.Play -> s.id; is Screen.Pdf -> s.id; is Screen.Text -> s.id; else -> "" }
                val item = idx.items.firstOrNull { it.id == id }
                if (item == null) LaunchedEffect(Unit) { AppState.pop() }
                else when (s) {
                    is Screen.Play -> PlayerScreen(activity, store, item)
                    is Screen.Pdf -> PdfScreen(store, item)
                    else -> TextScreen(store, item)
                }
            }
            Screen.Notes -> NotesScreen(store)
            is Screen.NoteEdit -> NoteEditScreen(store, s.id)
            Screen.Cards -> CardsScreen(store)
            is Screen.CardEdit -> CardEditScreen(store, s.id, s.type)
            Screen.Settings -> SettingsScreen(activity)
            Screen.ChangeSecret -> ChangeSecretScreen()
            Screen.BackupScreen -> BackupScreen(activity, store)
            Screen.Intruders -> IntrudersScreen()
            Screen.Health -> HealthScreen(activity, store)
            Screen.Checks -> ChecksScreen()
            Screen.About -> AboutScreen(activity)
            Screen.Help -> uk.jj.lockbox.ui.HelpScreen()
        }
    }
    AppState.notice?.let { uk.jj.lockbox.ui.InfoDialog("LockBox", it) { AppState.notice = null } }
}
