// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import uk.jj.lockbox.quick.LockWidget
import java.text.DecimalFormatSymbols
import java.util.Locale

object Language {
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("language", Context.MODE_PRIVATE)
    private val tags = listOf("en", "fr", "es", "de", "it", "pt-BR", "ru", "tr", "hi", "id", "zh-Hans")
    var choice by mutableStateOf("en")
        private set
    var locale by mutableStateOf(Locale.UK)
        private set
    var strings by mutableStateOf<Resources?>(null)
        private set
    val translated get() = locale.language != "en"

    fun init(context: Context) {
        app = context.applicationContext
        refresh()
    }

    private fun supported(value: Locale): String? {
        val language = value.toLanguageTag().substringBefore('-')
        return tags.firstOrNull { it.substringBefore('-') == language }
    }

    fun options(): List<Pair<String, String>> = listOf("" to tr(R.string.automatic)) +
        tags.zip(app.resources.getStringArray(R.array.language_names).toList())

    fun select(tag: String) {
        require(tag.isEmpty() || tag in tags)
        prefs.edit().putString("choice", tag).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            prefs.edit().putBoolean("managed", true).apply()
            app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        }
        applyChoice(tag)
    }

    fun refresh() {
        val stored = prefs.getString("choice", "en") ?: "en"
        var tag = stored
        if (Build.VERSION.SDK_INT >= 33) {
            val manager = app.getSystemService(LocaleManager::class.java)
            val requested = manager.applicationLocales
            if (!requested.isEmpty) {
                tag = supported(requested[0]) ?: "en"
                prefs.edit().putBoolean("managed", true).putString("choice", tag).apply()
            } else if (prefs.getBoolean("managed", false)) {
                tag = ""
                prefs.edit().putString("choice", "").apply()
            } else if (prefs.contains("choice") && tag.isNotEmpty()) {
                manager.applicationLocales = LocaleList.forLanguageTags(tag)
                prefs.edit().putBoolean("managed", true).apply()
            }
        }
        applyChoice(tag)
    }

    private fun applyChoice(tag: String) {
        val system = if (Build.VERSION.SDK_INT >= 33) app.getSystemService(LocaleManager::class.java).systemLocales
            else Resources.getSystem().configuration.locales
        val selected = tag.ifEmpty { (0 until system.size()).firstNotNullOfOrNull { supported(system[it]) } ?: "en" }
        val next = if (selected == "en") Locale.UK else Locale.forLanguageTag(selected)
        val changed = locale != next || choice != tag
        choice = tag
        locale = next
        strings = app.createConfigurationContext(Configuration().apply { setLocale(next) }).resources
        if (changed) LockWidget.refresh(app)
    }

    fun decimal(value: String): String =
        if (DecimalFormatSymbols.getInstance(locale).decimalSeparator == ',') value.replace('.', ',') else value
}

fun tr(id: Int, vararg args: Any?): String {
    val res = Language.strings ?: return id.toString()
    return if (args.isEmpty()) res.getString(id) else res.getString(id, *args)
}

fun qty(id: Int, n: Int, vararg args: Any?): String =
    requireNotNull(Language.strings).getQuantityString(id, n, *args)

@Composable
fun LocalizedContent(activity: MainActivity, content: @Composable () -> Unit) {
    val lang = Language.locale
    val configuration = Configuration(LocalConfiguration.current).apply { setLocale(lang) }
    val context = remember(lang, configuration) {
        android.view.ContextThemeWrapper(activity, R.style.Theme_LockBox).apply {
            applyOverrideConfiguration(Configuration().apply { setLocale(lang) })
        }
    }
    LaunchedEffect(lang) { activity.applyTaskLabel() }
    CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides configuration, content = content)
}
