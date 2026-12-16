// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.graphics.Color
import android.net.http.SslError
import android.os.Build
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import com.huntingdog.ui.theme.cyberdeck.CyberdeckIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.net.URI

object DnrUrlPolicy {
    fun isAllowed(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "dnr.state.mn.us" ||
            host.endsWith(".dnr.state.mn.us")
    }

    fun hostOf(url: String?): String? =
        runCatching { URI(url.orEmpty().trim()).host?.lowercase() }.getOrNull()
}

/**
 * HD-34: the embedded DNR page is the one surface the red-light theme
 * cannot reach through Material roles. In red-light mode the WebView gets
 * a near-black red background before first paint (no white flash while the
 * page loads) and platform force-dark where the OS supports it (API 29+),
 * so the page itself renders dark instead of bright white.
 */
internal fun dnrWebForceDark(nightVisionMode: Boolean, sdkInt: Int): Boolean =
    nightVisionMode && sdkInt >= Build.VERSION_CODES.Q

/** HD-34: WebView background painted before the page loads. */
internal fun dnrWebBackgroundArgb(nightVisionMode: Boolean): Int =
    if (nightVisionMode) 0xFF050000.toInt() else Color.WHITE

@Composable
fun DnrMiniBrowserScreen(url: String, nightVisionMode: Boolean = false, onClose: () -> Unit) {
    val context = LocalContext.current
    var currentUrl by remember(url) { mutableStateOf(url) }
    var pageTitle by remember(url) { mutableStateOf("") }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var blockedMessage by remember(url) { mutableStateOf<String?>(null) }
    var pageError by remember(url) { mutableStateOf<String?>(null) }
    var tlsError by remember(url) { mutableStateOf(false) }
    val webView = remember {
        WebView(context).apply {
            // HD-34: night background + force-dark before any load, so the
            // embedded page never flashes bright in red-light mode.
            setBackgroundColor(dnrWebBackgroundArgb(nightVisionMode))
            if (dnrWebForceDark(nightVisionMode, Build.VERSION.SDK_INT)) {
                @Suppress("DEPRECATION")
                settings.forceDark = WebSettings.FORCE_DARK_ON
            }
            settings.javaScriptEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) pageTitle = title
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    if (DnrUrlPolicy.isAllowed(target)) {
                        blockedMessage = null
                        pageError = null
                        tlsError = false
                        currentUrl = target
                        return false
                    }
                    blockedMessage =
                        "Blocked: only official Minnesota DNR HTTPS pages open in this in-app browser."
                    return true
                }

                override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: android.graphics.Bitmap?) {
                    if (!startedUrl.isNullOrBlank() && !DnrUrlPolicy.isAllowed(startedUrl)) {
                        view?.stopLoading()
                        blockedMessage =
                            "Blocked: only official Minnesota DNR HTTPS pages open in this in-app browser."
                        return
                    }
                    if (!startedUrl.isNullOrBlank()) currentUrl = startedUrl
                    pageError = null
                    tlsError = false
                }

                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    if (!finishedUrl.isNullOrBlank()) currentUrl = finishedUrl
                    canBack = view?.canGoBack() == true
                    canForward = view?.canGoForward() == true
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        pageError = "No connection. Official MN DNR pages need internet; offline reference data remains available in the Atlas tab."
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorData: WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true) {
                        pageError = "The page could not be loaded (HTTP ${errorData?.statusCode ?: "error"})."
                    }
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    handler?.cancel()
                    tlsError = true
                }
            }
        }
    }
    LaunchedEffect(webView, url) {
        if (DnrUrlPolicy.isAllowed(url)) {
            webView.loadUrl(url)
        } else {
            blockedMessage =
                "Blocked: only official Minnesota DNR HTTPS pages open in this in-app browser."
        }
    }
    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CyberdeckIconButton(
                        enabled = canBack,
                        onClick = { webView.goBack() },
                        icon = Icons.Default.ArrowBack,
                        contentDescription = "Back"
                    )
                    CyberdeckIconButton(
                        enabled = canForward,
                        onClick = { webView.goForward() },
                        icon = Icons.Default.ArrowForward,
                        contentDescription = "Forward"
                    )
                    CyberdeckIconButton(
                        onClick = { webView.reload() },
                        icon = Icons.Default.Refresh,
                        contentDescription = "Reload"
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(
                            pageTitle.ifBlank { DnrUrlPolicy.hostOf(currentUrl) ?: "Minnesota DNR" },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1
                        )
                        Text(
                            DnrUrlPolicy.hostOf(currentUrl) ?: currentUrl,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                    CyberdeckIconButton(
                        onClick = onClose,
                        icon = Icons.Default.Close,
                        contentDescription = "Close"
                    )
                }
                blockedMessage?.let { message ->
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { webView },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (tlsError) {
                        Column(
                            Modifier.fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Certificate error: the secure connection to this Minnesota DNR page could not be verified. The page was not loaded.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = {
                                    tlsError = false
                                    webView.reload()
                                }) { Text("Retry") }
                                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onClose) {
                                    Text("Back to Atlas")
                                }
                            }
                        }
                    }
                    pageError?.let { message ->
                        Column(
                            Modifier.fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(message)
                            Text(
                                "Requested: ${DnrUrlPolicy.hostOf(currentUrl) ?: currentUrl}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            // HD-38: the reference list stays underneath this
                            // dialog, so going back returns to the same search
                            // text and list position.
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = {
                                    pageError = null
                                    val target = currentUrl
                                    if (DnrUrlPolicy.isAllowed(target)) {
                                        webView.loadUrl(target)
                                    } else {
                                        webView.reload()
                                    }
                                }) { Text("Retry") }
                                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onClose) {
                                    Text("Back to Atlas")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
