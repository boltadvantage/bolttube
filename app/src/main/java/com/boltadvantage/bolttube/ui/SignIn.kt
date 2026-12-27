package com.boltadvantage.bolttube.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.boltadvantage.bolttube.playback.PlayerController
import com.boltadvantage.bolttube.yt.Account

private const val YOUTUBE = "https://www.youtube.com"
private const val START = "https://accounts.google.com/ServiceLogin?service=youtube&continue=" +
    "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3D%252F"

/** Explains what signing in means, then shows Google's sign-in page. Shown while [Account.signInOpen] is set. */
@Composable
fun SignInFlow() {
    val ctx = LocalContext.current
    var agreed by rememberSaveable { mutableStateOf(false) }
    val close = { Account.signInOpen.value = false }
    if (!agreed) {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Sign in to YouTube?") },
            text = {
                Text(
                    "BoltTube stays signed out for everything it can. Your sign-in is only used for a video " +
                        "that YouTube refuses to play without one.\n\n" +
                        "• You sign in on Google's own page. BoltTube never sees your password and keeps the session on this phone only.\n\n" +
                        "• Google will know that your account asked for those videos. Subscriptions, searches and all other playback stay anonymous.\n\n" +
                        "• A separate Google account just for this keeps it apart from your main one.\n\n" +
                        "You can sign out at any time from the menu on the Channels tab."
                )
            },
            confirmButton = { TextButton(onClick = { agreed = true }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
        return
    }
    SignInScreen(onClose = close, onSignedIn = {
        close()
        Toast.makeText(ctx, "Signed in. Used only when YouTube insists.", Toast.LENGTH_LONG).show()
        if (PlayerController.needsSignIn.value) PlayerController.reload()
    })
}

/** Removes everything the sign-in page left in the WebView: BoltTube keeps its own copy of the session. */
private fun wipeWebData() {
    CookieManager.getInstance().apply { removeAllCookies(null); flush() }
    WebStorage.getInstance().deleteAllData()
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SignInScreen(onClose: () -> Unit, onSignedIn: () -> Unit) {
    val ctx = LocalContext.current
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }

    /** Takes the session out of the WebView if the sign-in has completed. */
    fun capture(): Boolean {
        val cookies = CookieManager.getInstance().getCookie(YOUTUBE)
        if (!Account.isSession(cookies)) return false
        Account.save(cookies)
        wipeWebData()
        onSignedIn()
        return true
    }

    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onClose() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("Sign in to YouTube") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Cancel") } },
                actions = {
                    TextButton(onClick = {
                        if (!capture()) Toast.makeText(ctx, "Not signed in yet", Toast.LENGTH_SHORT).show()
                    }) { Text("Done") }
                },
            )
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Column(Modifier.height(2.dp)) {}
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    wipeWebData() // always start from a clean, signed-out page
                    WebView(c).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // Google turns away sign-ins from pages that announce themselves as an embedded WebView
                        settings.userAgentString = settings.userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                        }
                        CookieManager.getInstance().setAcceptCookie(true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) { loading = true }
                            override fun onPageFinished(view: WebView, url: String) {
                                loading = false
                                if (android.net.Uri.parse(url).host?.endsWith("youtube.com") == true) capture()
                            }
                        }
                        loadUrl(START)
                        web = this
                    }
                },
                onRelease = { it.stopLoading(); it.destroy(); wipeWebData() },
            )
        }
    }
}
