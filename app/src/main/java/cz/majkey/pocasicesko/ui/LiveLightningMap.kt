package cz.majkey.pocasicesko.ui

import android.annotation.SuppressLint
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cz.majkey.pocasicesko.R
import kotlinx.coroutines.delay

@Composable
internal fun LiveLightningMap(url: String, onBack: () -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) {
        DialogSystemBars()
        WithTextScale { LiveMapContent(url, onBack) }
    }
}

@Composable
private fun LiveMapContent(url: String, onBack: () -> Unit) {
    val openLink = radarLinkOpener()
    var attempt by remember { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize().testTag("live-map")) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("live-back")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(stringResource(R.string.live_strikes), style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Blitzortung.org", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { attempt++ }) {
                    Icon(Icons.Rounded.Refresh, stringResource(R.string.live_reload))
                }
                IconButton(onClick = { openLink(url) }) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.live_browser))
                }
            }
            key(attempt) {
                ProviderMap(url, retry = { attempt++ }, browser = { openLink(url) })
            }
        }
    }
}

private enum class LiveLoad { WAITING, READY, FAILED }

// Display the provider's own interactive map. Never expose a native bridge or read strike data.
@Composable
@SuppressLint("SetJavaScriptEnabled")
private fun ProviderMap(url: String, retry: () -> Unit, browser: () -> Unit) {
    var state by remember { mutableStateOf(LiveLoad.WAITING) }
    LaunchedEffect(state) {
        if (state == LiveLoad.WAITING) {
            delay(20_000)
            if (state == LiveLoad.WAITING) state = LiveLoad.FAILED
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (state == LiveLoad.FAILED) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp).testTag("live-error"),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.live_failed))
                Button(onClick = retry) { Text(stringResource(R.string.retry)) }
                TextButton(onClick = browser) { Text(stringResource(R.string.live_browser)) }
            }
            return@Box
        }
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
            val container = FrameLayout(context)
            // Devices can have a disabled or broken system WebView.
            val web = try { WebView(context) } catch (_: RuntimeException) { null }
            if (web == null) state = LiveLoad.FAILED
            else {
                container.addView(web)
                web.settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    setGeolocationEnabled(false)
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                CookieManager.getInstance().apply {
                    setAcceptCookie(false)
                    setAcceptThirdPartyCookies(web, false)
                }
                web.webViewClient = object : WebViewClient() {
                    // Permit the map's own refresh, but keep links to other pages out of this window.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url
                        return target.scheme != "https" || target.encodedAuthority != "map.blitzortung.org" ||
                            target.encodedPath !in setOf("/", "/index.php")
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) state = LiveLoad.FAILED
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                        if (request.isForMainFrame) state = LiveLoad.FAILED
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        container.removeView(view)
                        view.destroy()
                        state = LiveLoad.FAILED
                        return true
                    }

                    override fun onPageFinished(view: WebView, page: String) {
                        if (state != LiveLoad.WAITING) return
                        // A successful HTTP response alone leaves a blank map on devices without WebGL.
                        view.evaluateJavascript("""
                            (() => {
                              const gl = document.createElement('canvas').getContext('webgl2');
                              if (!gl) return false;
                              const ext = gl.getExtension('WEBGL_lose_context');
                              if (ext) ext.loseContext();
                              return true;
                            })()
                        """.trimIndent()) { supported ->
                            if (state == LiveLoad.WAITING) {
                                state = if (supported == "true") LiveLoad.READY else LiveLoad.FAILED
                            }
                        }
                    }
                }
                web.loadUrl(url)
            }
            container
        }, onReset = null, onRelease = { container ->
            val web = container.getChildAt(0) as? WebView
            container.removeAllViews()
            web?.destroy()
        })
        if (state == LiveLoad.WAITING) {
            Surface(Modifier.fillMaxSize().testTag("live-loading")) {
                Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}
