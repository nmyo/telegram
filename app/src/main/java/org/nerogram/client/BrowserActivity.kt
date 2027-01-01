package org.nerogram.client

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.nerogram.client.ui.theme.NeroTheme
import java.net.URI

internal fun browserUrl(url: String): Boolean = url.startsWith("https://", true) && webUrl(url) == url

internal fun Context.openWebLink(url: String, external: Boolean = false): Boolean = runCatching {
    // Keep cleartext outside the app; never relax the manifest's network policy.
    val intent = when {
        !external && browserUrl(url) && WebView.getCurrentWebViewPackage() != null ->
            Intent(this, BrowserActivity::class.java).setData(Uri.parse(url))
        webUrl(url) == url || url.startsWith("tg://", true) ->
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        else -> return@runCatching false
    }
    startActivity(intent)
    true
}.getOrDefault(false).also { if (!it) Toast.makeText(this, ui("无法打开链接"), Toast.LENGTH_SHORT).show() }

class BrowserActivity : ComponentActivity() {
    private var web: WebView? = null
    private var address by mutableStateOf("")
    private var loadProgress by mutableIntStateOf(0)
    private var back by mutableStateOf(false)
    private var forward by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = intent.dataString?.takeIf(::browserUrl) ?: return finish()
        val lock = (application as NeroApp).appLock
        if (lock.enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        address = initial
        setContent {
            NeroTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (lock.locked) LockPrompt(lock) else Column(Modifier.safeDrawingPadding().imePadding()) {
                        BackHandler(back) { web?.goBack() }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ finish() }) { Text(ui("关闭")) }
                            Text(URI(address).rawAuthority, Modifier.weight(1f), maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr))
                            TextButton({ web?.reload() }) { Text(ui("刷新")) }
                        }
                        if (loadProgress < 100) LinearProgressIndicator({ loadProgress / 100f }, Modifier.fillMaxWidth())
                        AndroidView(factory = { createBrowser(address) }, modifier = Modifier.fillMaxWidth().weight(1f),
                            onRelease = { view ->
                                if (web === view) web = null
                                view.stopLoading()
                                view.destroy()
                            })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton({ web?.goBack() }, enabled = back) { Text(ui("返回")) }
                            TextButton({ web?.goForward() }, enabled = forward) { Text(ui("前进")) }
                            TextButton({ openWebLink(address, external = true) }) { Text(ui("在浏览器中打开")) }
                        }
                    }
                }
            }
        }
    }

    private fun createBrowser(initial: String) = WebView(this).apply {
        web = this
        settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptEnabled = true
            domStorageEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url.toString()
                if (browserUrl(target)) return false
                if (request.isForMainFrame && request.hasGesture() && target.startsWith("tg://", true))
                    openWebLink(target)
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                if (view !== web) return
                if (url != null && browserUrl(url)) address = url
                back = view.canGoBack()
                forward = view.canGoForward()
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (view === web) loadProgress = newProgress
            }
        }
        loadUrl(initial)
    }

    override fun onPause() {
        web?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
    }
}
