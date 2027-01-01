// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.quick

import uk.jj.lockbox.*

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import uk.jj.lockbox.R
import uk.jj.lockbox.vault.Vault

/** Quick Settings tile: one tap shuts the vault. */
class LockTileService : TileService() {
    override fun onStartListening() = refresh()

    override fun onClick() {
        Vault.lock()
        refresh()
    }

    private fun refresh() {
        val t = qsTile ?: return
        t.state = if (Vault.isUnlocked) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = if (Vault.isUnlocked) tr(R.string.tile_label) else tr(R.string.locked_box)
        t.updateTile()
    }
}

/** Home-screen button: one tap shuts the vault. */
class LockWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, views(context)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_LOCK) {
            Vault.lock()
            refresh(context)
        }
    }

    companion object {
        const val ACTION_LOCK = "uk.jj.lockbox.LOCK_NOW"

        private fun views(context: Context): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_lock)
            val pi = PendingIntent.getBroadcast(
                context, 0, Intent(context, LockWidget::class.java).setAction(ACTION_LOCK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            v.setOnClickPendingIntent(R.id.widget_root, pi)
            v.setTextViewText(R.id.widget_text, if (Vault.isUnlocked) tr(R.string.widget_text) else tr(R.string.locked))
            v.setTextViewTextSize(R.id.widget_text, android.util.TypedValue.COMPLEX_UNIT_SP, if (Language.translated) 11f else 14f)
            return v
        }

        fun refresh(context: Context) {
            try {
                val m = AppWidgetManager.getInstance(context)
                val ids = m.getAppWidgetIds(ComponentName(context, LockWidget::class.java))
                if (ids.isNotEmpty()) m.updateAppWidget(ids, views(context))
            } catch (_: Exception) {
            }
        }
    }
}
