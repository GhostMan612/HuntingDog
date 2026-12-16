// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.huntingdog.ui.theme.HuntingDogTheme
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * HD-26: isolated synthetic component renders. Visual checks must not
 * depend on a full-screen screenshot of a FLAG_SECURE window or on a
 * banner standing in for a body: each component is rendered alone, its
 * own semantics are asserted, and the captured pixels must be non-blank
 * (a uniform frame - blank body or protected capture - fails).
 */
@RunWith(AndroidJUnit4::class)
class SyntheticComponentRenderTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun syntheticButtonRendersItsOwnLabelAndNonBlankPixels() {
        compose.setContent {
            HuntingDogTheme(nightVisionMode = true) {
                Column(Modifier.testTag("synthetic-button")) {
                    CyberdeckButton(onClick = {}) { Text("Drop pin") }
                }
            }
        }
        compose.onNodeWithText("Drop pin").assertIsDisplayed()
        assertNonBlank("synthetic-button")
    }

    @Test
    fun syntheticDialogRendersTitleBodyAndActionsInRedLight() {
        compose.setContent {
            HuntingDogTheme(nightVisionMode = true) {
                AlertDialog(
                    onDismissRequest = {},
                    title = { Text("Delete pin?") },
                    text = { Text("This removes the saved pin from the vault.") },
                    confirmButton = { TextButton(onClick = {}) { Text("Delete") } },
                    dismissButton = { TextButton(onClick = {}) { Text("Cancel") } },
                    modifier = Modifier.testTag("synthetic-dialog")
                )
            }
        }
        compose.onNodeWithText("Delete pin?").assertIsDisplayed()
        compose.onNodeWithText("This removes the saved pin from the vault.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        // HD-34 rides along: no pixel of the red-light dialog may be a
        // bright neutral (white/blue default leaking through a role).
        val pixels = compose.onNodeWithTag("synthetic-dialog").captureToImage().toPixelMap()
        var brightNeutral = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val c = pixels[x, y]
            if (c.green > 0.55f && c.blue > 0.55f) brightNeutral++
        }
        assertTrue("red-light dialog leaked $brightNeutral bright neutral pixels", brightNeutral == 0)
    }

    private fun assertNonBlank(tag: String) {
        val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        val colors = mutableSetOf<Int>()
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            colors.add(pixels[x, y].toArgb())
            if (colors.size > 4) return
        }
        assertTrue("synthetic render of $tag is blank/uniform (${colors.size} colours)", colors.size > 4)
    }
}
