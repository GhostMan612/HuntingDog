// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.runtime.mutableStateOf
import com.huntingdog.ui.HuntingDogApp
import com.huntingdog.ui.SystemBarAppearance
import com.huntingdog.ui.UiPreferences
import com.huntingdog.ui.applySystemBarStyle
import com.huntingdog.ui.systemBarStyle

class MainActivity : ComponentActivity() {
    private val verification = mutableStateOf<VerificationRequest?>(null)
    private var sequence = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        // P6 layer 1: pick the launch theme BEFORE super.onCreate(), so the
        // window background the system draws first is already the right one.
        // Red-light is a stored user preference, read from the same file the
        // app reads in HuntingDogApp (noBackupFilesDir); a fresh install has
        // no file and gets the dark launch theme. The manifest already applies
        // Theme.HuntingDog.Launch; this call only overrides it with the red
        // variant when red-light mode is stored.
        val preferences = UiPreferences.load(applicationContext.noBackupFilesDir)
        if (preferences.redLight) {
            setTheme(R.style.Theme_HuntingDog_Launch_Red)
        } else {
            setTheme(R.style.Theme_HuntingDog_Launch)
        }
        // P6 layer 2: the AndroidX splash screen (branded icon from the
        // v31 theme attrs) on every API level. Per the SplashScreen docs this
        // runs before super.onCreate().
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // P6 layer 1: switch from the launch theme to the app theme before
        // any Compose content is set.
        setTheme(R.style.Theme_HuntingDog)
        // HD-34: the window background and both system bars match the stored
        // mode from the first app frame, so the handoff from the launch window
        // (and any later permission dialog) cannot expose a bright default.
        // Red-light wins over the light/dark preference inside systemBarStyle.
        applySystemBarStyle(
            window,
            systemBarStyle(redLight = preferences.redLight, darkTheme = preferences.darkTheme)
        )
        handleVerification(intent)
        // P3-e: keep vault pins, mesh QR packs and recon plans out of the
        // recents screenshot / screen recording surface. HD-26 keeps this in
        // production; only an explicit debug verification session lifts it.
        applyRecentsProtection()
        setContent { HuntingDogApp(verification = verification.value) }
    }

    // HD-34: a permission dialog (or another activity on top) can return with
    // the platform default bar appearance; re-assert the last app-owned one.
    override fun onResume() {
        super.onResume()
        applySystemBarStyle(window, SystemBarAppearance.current)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBarStyle(window, SystemBarAppearance.current)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVerification(intent)
        applyRecentsProtection()
    }

    /**
     * HD-26: the production window stays FLAG_SECURE. A debug build driven by
     * an explicit verification deep link is a physical-QA capture session, and
     * the verifier needs a real screenshot instead of a protected black frame.
     * Release builds, and debug launches without that link, keep the flag.
     */
    private fun applyRecentsProtection() {
        val captureSession = BuildConfig.DEBUG && verification.value != null
        if (captureSession) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun handleVerification(intent: Intent) {
        if (BuildConfig.DEBUG && intent.action == Intent.ACTION_VIEW) {
            intent.data?.let { VerificationRequest.parse(it, ++sequence) }?.let { verification.value = it }
        }
    }
}

data class VerificationRequest(val tab: String, val night: Boolean, val sequence: Long) {
    companion object {
        private val tabs = mapOf("/map" to "Map", "/atlas" to "Atlas", "/survival" to "Survival", "/vault" to "Vault", "/settings" to "Settings")
        fun parse(uri: Uri, sequence: Long): VerificationRequest? {
            if (uri.scheme != "huntingdog" || uri.host != "verify" || uri.port != -1 || uri.userInfo != null || uri.fragment != null) return null
            val tab = tabs[uri.encodedPath] ?: return null
            if (uri.queryParameterNames.any { it != "night" }) return null
            val values = uri.getQueryParameters("night")
            if (values.size > 1 || values.any { it !in listOf("0", "1") }) return null
            return VerificationRequest(tab, values.singleOrNull() == "1", sequence)
        }
    }
}
