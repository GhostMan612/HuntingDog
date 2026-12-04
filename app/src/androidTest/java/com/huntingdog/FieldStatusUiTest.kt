// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.huntingdog.core.sensors.FieldTelemetry
import com.huntingdog.ui.sensors.FieldStatusStrip
import com.huntingdog.ui.theme.HuntingDogTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FieldStatusUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun statusStripUsesRedNightSurfaceAndText() {
        compose.setContent {
            HuntingDogTheme(nightVisionMode = true) {
                FieldStatusStrip(FieldTelemetry(), Modifier.testTag("field-status")) { }
            }
        }
        val pixels = compose.onNodeWithTag("field-status").captureToImage().toPixelMap()
        assertEquals(0xFF140404.toInt(), pixels[1, 1].toArgb())
        val hasRedText = (0 until pixels.height).any { y -> (0 until pixels.width).any { x ->
            val color = pixels[x, y]
            color.red > 0.2f && color.red > color.green * 2 && color.red > color.blue * 2
        } }
        assertTrue("Night status text must use the red theme, not a white variant token", hasRedText)
    }
}
