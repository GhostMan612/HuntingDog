// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationDrawerUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun fourTabsReachableInOrderAndSettingsDrawerOpensAndCloses() {
        compose.waitForAppContent()
        for (tab in listOf("Map", "Atlas", "Survival", "Vault")) {
            compose.onNodeWithText(tab).performClick()
            compose.onNodeWithText("Hunting Dog • $tab").assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("Open global settings").performClick()
        compose.onNodeWithText(
            if (BuildConfig.IS_PRO_EDITION) "Pro edition • no billing SDK"
            else "Edition & billing"
        ).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Red-light mode").assertExists()
        compose.onNodeWithContentDescription("Back to app").performClick()
        compose.onNodeWithContentDescription("Open Settings").performClick()
        // HD-20: AI configuration is a collapsed fold in the Tune drawer.
        compose.onNodeWithText("Hound AI configuration").performScrollTo().assertExists()
        compose.onNodeWithContentDescription("Close Settings").performClick()
        compose.onNodeWithText("Hound AI configuration").assertDoesNotExist()
        compose.onNodeWithText("Hunting Dog • Vault").assertIsDisplayed()
    }
}
