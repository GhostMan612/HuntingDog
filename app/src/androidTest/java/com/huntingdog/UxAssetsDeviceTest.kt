// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UxAssetsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun mapToolsSheetHoldsSecondaryControls() {
        compose.waitForAppContent()
        compose.onNodeWithText("Map tools").assertIsDisplayed()
        compose.onNodeWithText("Wind from", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Map tools").performClick()
        compose.onNodeWithText("Import offline pack").performScrollTo().assertIsDisplayed()
                compose.onNodeWithContentDescription("Expand Wind").performScrollTo().performClick()
        compose.onNodeWithText("Wind from", substring = true).performScrollTo().assertExists()
    }
}
