package com.tideengine.mobile.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.*
import io.github.suqi8.coui.kmp.basic.LinearProgressIndicator
import io.github.suqi8.coui.kmp.basic.Text
import kotlinx.coroutines.*
import org.json.JSONObject

/** 只适配原生外壳；游戏页面继续由原有 WebView 加载，凭据不得写日志。 */
class GameManagerActivity : AppCompatActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var webView: WebView
    private var statusText by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var failed by mutableStateOf(false)
    private var accountId = ""
    private var fileName = "account"
    private var binHex: String? = null
    private var injected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID).orEmpty()
        if (accountId.isBlank()) { finish(); return }
        webView = createWebView()
        setContent {
            TideTheme {
                CouiPageScaffold(
                    title = stringResource(R.string.game_title), onBack = { finish() }, topBarStyle = CouiTopBarStyle.Small,
                    actions = { TideGhostButton(stringResource(R.string.common_refresh), enabled = !loading, onClick = { if (failed) loadBin() else webView.reload() }) },
                ) { page ->
                    Column(Modifier.fillMaxSize().padding(page.contentPadding)) {
                        if (failed) TideErrorBanner(statusText, onRetry = ::loadBin)
                        else Text(statusText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        AndroidView(factory = { webView }, modifier = Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
        loadBin()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        settings.configureWebView()
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { loading = true }
            override fun onPageFinished(view: WebView?, url: String?) {
                loading = false
                val hex = binHex
                if (hex != null && !injected) {
                    val key = fileName + "-bincontent"
                    val script = "localStorage.setItem(" + JSONObject.quote(key) + ", " + JSONObject.quote(hex) + ");"
                    view?.evaluateJavascript(script) {
                        injected = true
                        statusText = getString(R.string.game_reloading)
                        view.reload()
                    }
                } else { statusText = getString(R.string.game_loaded) }
            }
        }
        webChromeClient = WebChromeClient()
    }

    private fun loadBin() {
        if (loading && statusText.isNotEmpty()) return
        if (!ServiceLocator.isInitialized) {
            failed = true
            loading = false
            statusText = getString(R.string.boot_uninitialized)
            return
        }
        loading = true
        failed = false
        statusText = getString(R.string.game_loading_account)
        scope.launch {
            try {
                val bin = ServiceLocator.gameAccounts.binFile(accountId)
                fileName = bin.fileName
                binHex = bin.hex
                injected = false
                statusText = getString(R.string.game_opening)
                loadGamePage()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                loading = false
                failed = true
                statusText = if (error is ApiException) error.message else getString(R.string.game_load_failed)
            }
        }
    }

    private fun loadGamePage() {
        val base = ServiceLocator.apiBaseUrl.trimEnd('/')
        webView.loadUrl(base + "/game/game.html?fileName=" + encode(fileName) + "&fromManager=true&windowId=" + encode(accountId))
    }

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    override fun onDestroy() {
        scope.cancel()
        binHex = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ACCOUNT_ID = "accountId"
        fun start(context: Context, accountId: String) {
            context.startActivity(Intent(context, GameManagerActivity::class.java).putExtra(EXTRA_ACCOUNT_ID, accountId))
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebSettings.configureWebView() {
    javaScriptEnabled = true
    domStorageEnabled = true
    databaseEnabled = true
    mediaPlaybackRequiresUserGesture = false
    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    cacheMode = WebSettings.LOAD_DEFAULT
    loadWithOverviewMode = true
    useWideViewPort = true
}
