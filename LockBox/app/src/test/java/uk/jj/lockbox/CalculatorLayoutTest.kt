// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jj.lockbox.vault.Prefs
import uk.jj.lockbox.vault.Vault
import uk.jj.lockbox.ui.AppState

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalculatorLayoutTest {
 @get:Rule val rule = createEmptyComposeRule()
 private fun checkPanel(){
  val ctx = ApplicationProvider.getApplicationContext<Context>()
  MainActivity.openingOff = true
  Vault.init(ctx)
  AppState.reset()
  Prefs.disguise = 1
  try {
   ActivityScenario.launch(MainActivity::class.java).use {
    rule.waitForIdle()
    for(digit in listOf("2","÷","0")) rule.onNode(hasText(digit) and hasClickAction()).performClick()
    rule.onNodeWithText("=").performTouchInput { click() }
    rule.waitForIdle()
    val bottom = rule.onNodeWithText("=").fetchSemanticsNode().boundsInRoot
    val fourth = rule.onNodeWithText("+").fetchSemanticsNode().boundsInRoot
    check(bottom.top >= fourth.bottom && bottom.height > 0f)
    rule.onNodeWithText("Can't divide by zero").assertIsDisplayed()
   }
  } finally {Prefs.disguise = 0}
 }
 @Test @Config(qualifiers="w360dp-h640dp-port-mdpi") fun portrait()=checkPanel()
 @Test @Config(qualifiers="w640dp-h360dp-land-mdpi") fun landscape()=checkPanel()
}
