// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35], application = android.app.Application::class)
class LanguageTest {
    @Test fun choicesAndFormatting() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Language.init(ctx)
        val labels = listOf("Language", "Langue", "Idioma", "Sprache", "Lingua", "Idioma", "Язык", "Dil", "भाषा", "Bahasa", "语言")
        val tags = listOf("en", "fr", "es", "de", "it", "pt-BR", "ru", "tr", "hi", "id", "zh-Hans")
        assertEquals(listOf("") + tags, Language.options().map { it.first })
        try {
            tags.forEachIndexed { i, tag ->
                Language.select(tag)
                assertEquals(labels[i], tr(R.string.language))
                Language.refresh()
                assertEquals(tag, Language.choice)
                assertEquals(labels[i], tr(R.string.language))
                assertEquals(tag, if (i in 1..7 || tag == "id") "1,5" else "1.5", Language.decimal("1.5"))
            }
            Language.select("ru")
            for ((n, word) in listOf(1 to "объект", 2 to "объекта", 5 to "объектов", 11 to "объектов", 21 to "объект")) {
                assertEquals("$n $word", qty(R.plurals.lb_items, n, n))
            }
            Language.select("")
            Language.refresh()
            assertEquals("", Language.choice)
        } finally {
            Language.select("en")
        }
    }
}
