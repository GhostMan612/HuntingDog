// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FiveTabUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun allFiveOfflineTabsAreReachable() {
        for (tab in listOf("Map", "Atlas", "Survival", "Vault", "Settings")) {
            compose.onNodeWithText(tab).performClick()
            compose.onNodeWithText("Hunting Dog • $tab").assertIsDisplayed()
        }
        compose.onNodeWithText(
            if (BuildConfig.IS_PRO_EDITION) "Pro edition • no billing SDK"
            else "Free edition • trial activation and checkout unavailable"
        ).assertIsDisplayed()
    }
}
