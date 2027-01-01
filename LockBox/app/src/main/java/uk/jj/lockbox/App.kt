// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import uk.jj.lockbox.io.Thumbs
import uk.jj.lockbox.io.VaultProvider
import uk.jj.lockbox.quick.LockWidget
import uk.jj.lockbox.sec.Bio
import uk.jj.lockbox.sec.KeystoreBinder
import uk.jj.lockbox.vault.LockState
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.Vault
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

class App : Application() {
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Language.refresh()
    }
    override fun onCreate() {
        super.onCreate()
        Vault.binderFactory = { KeystoreBinder(this) }
        Vault.bioKeyRemover = { Bio.removeKey() }
        Vault.init(this)
        Language.init(this)
        LockManager.init(this)
    }
}

/** Decides when the vault shuts by itself: phone screen off, no touches for the chosen time, face-down or shake. */
object LockManager : SensorEventListener {
    private lateinit var app: Context
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var lastInput = SystemClock.elapsedRealtime()
    @Volatile private var suspendedUntil = 0L
    private val busy = AtomicInteger(0)
    private var sensorsOn = false
    private var faceDownSince = 0L
    private var foreground = false

    private val tick = object : Runnable {
        override fun run() {
            check()
            if (Vault.isUnlocked) handler.postDelayed(this, 1000)
        }
    }

    fun init(context: Context) {
        app = context.applicationContext
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (Prefs.lockOnScreenOff) Vault.lock()
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        Vault.onUnlock.add {
            touch()
            suspendedUntil = 0
            handler.post { started() }
        }
        Vault.onLock.add {
            handler.post {
                uk.jj.lockbox.ui.AppState.reset()
                Thumbs.clear()
                VaultProvider.clear()
                Clip.clearIfOurs(app)
                updateSensors()
                LockWidget.refresh(app)
            }
        }
    }

    /** Call when the vault has just been opened. */
    fun started() {
        touch()
        suspendedUntil = 0
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1000)
        updateSensors()
        LockWidget.refresh(app)
    }

    fun touch() { lastInput = SystemClock.elapsedRealtime() }

    /** Long jobs (import, backup, playing a video) keep the vault open while they run. */
    fun hold() { busy.incrementAndGet() }
    fun release() { if (busy.decrementAndGet() < 0) busy.set(0); touch() }

    /** The phone's own file picker is on screen: allow up to five minutes there. */
    fun suspendForPicker() { suspendedUntil = SystemClock.elapsedRealtime() + 5 * 60_000 }
    fun pickerDone() { suspendedUntil = 0; touch() }

    fun setForeground(f: Boolean) { foreground = f; updateSensors(); if (f) check() }

    fun check() {
        if (!Vault.isUnlocked) return
        val secs = Prefs.autoLockSeconds
        if (secs <= 0) return
        val now = SystemClock.elapsedRealtime()
        if (busy.get() > 0) { lastInput = now; return }
        if (now < suspendedUntil) return
        if (now - lastInput >= secs * 1000L) Vault.lock()
    }

    private fun updateSensors() {
        val want = foreground && Vault.isUnlocked && (Prefs.faceDownLock || Prefs.shakeLock)
        val sm = app.getSystemService(SensorManager::class.java) ?: return
        if (want && !sensorsOn) {
            val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_NORMAL)
            sensorsOn = true
            faceDownSince = 0
        } else if (!want && sensorsOn) {
            sm.unregisterListener(this)
            sensorsOn = false
        }
    }

    fun settingsChanged() = updateSensors()

    override fun onSensorChanged(e: SensorEvent) {
        val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
        val now = SystemClock.elapsedRealtime()
        if (Prefs.faceDownLock) {
            if (z < -8.5f && kotlin.math.abs(x) < 3f && kotlin.math.abs(y) < 3f) {
                if (faceDownSince == 0L) faceDownSince = now
                else if (now - faceDownSince > 800) { faceDownSince = 0; Vault.lock() }
            } else faceDownSince = 0
        }
        if (Prefs.shakeLock) {
            val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            if (g > 2.7f) Vault.lock()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/** Copies to the clipboard, marks it as private, and clears it again after the chosen time. */
object Clip {
    private val handler = Handler(Looper.getMainLooper())
    private var ours: String? = null

    fun copy(c: Context, text: String) {
        val cm = c.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("LockBox", text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
        cm.setPrimaryClip(clip)
        ours = text
        handler.removeCallbacksAndMessages(this)
        val secs = Prefs.clipboardSeconds
        if (secs > 0) handler.postAtTime({ clearIfOurs(c) }, this, SystemClock.uptimeMillis() + secs * 1000L)
    }

    fun clearIfOurs(c: Context) {
        val mine = ours ?: return
        ours = null
        try {
            val cm = c.getSystemService(ClipboardManager::class.java) ?: return
            val cur = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            if (cur == null || cur == mine) cm.clearPrimaryClip()
        } catch (_: Exception) {
            try { c.getSystemService(ClipboardManager::class.java)?.clearPrimaryClip() } catch (_: Exception) {}
        }
    }
}

/** Switches the home-screen icon between LockBox and the calculator names. */
object Disguise {
    val NAMES get() = listOf("LockBox", tr(R.string.calc_a), tr(R.string.calc_b), tr(R.string.calc_c))
    private val ALIASES = listOf(".LauncherDefault", ".LauncherCalcA", ".LauncherCalcB", ".LauncherCalcC")
    val on: Boolean get() = Prefs.disguise != 0

    fun apply(c: Context, choice: Int) {
        Prefs.disguise = choice
        val pm = c.packageManager
        fun set(cls: String, enabled: Boolean) {
            pm.setComponentEnabledSetting(
                ComponentName(c.packageName, c.packageName + cls),
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        ALIASES.forEachIndexed { i, a -> if (i == choice) set(a, true) }
        ALIASES.forEachIndexed { i, a -> if (i != choice) set(a, false) }
        // Anything that shows the real name is hidden while the disguise is on.
        val open = choice == 0
        set(".ShareTarget", open)
        set(".quick.LockTileService", open)
        set(".quick.LockWidget", open)
    }
}

fun lockStateLabel(s: LockState) = when (s) {
    LockState.UNLOCKED -> tr(R.string.lb_unlocked)
    LockState.LOCKED -> tr(R.string.locked)
    LockState.NO_VAULT -> tr(R.string.lb_not_set_up)
}
