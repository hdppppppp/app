package com.tideengine.mobile.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import java.io.ByteArrayInputStream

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
    @Volatile
    private var wrapperHtml = ""
    @Volatile
    private var wrapperUrl = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID).orEmpty()
        if (accountId.isBlank()) { finish(); return }
        WebView.setWebContentsDebuggingEnabled(true)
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
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (request?.url?.toString() == wrapperUrl) {
                    Log.i("TideGame", "intercept wrapper len=" + wrapperHtml.length)
                    // 包装页必须处于服务端真实源下，才能与游戏 iframe 同源完成 postMessage 握手。
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(wrapperHtml.toByteArray(Charsets.UTF_8)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                Log.w("TideGame", "error main=" + request?.isForMainFrame + " url=" + request?.url + " code=" + error?.errorCode + " desc=" + error?.description)
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                Log.w("TideGame", "httpError main=" + request?.isForMainFrame + " url=" + request?.url + " status=" + errorResponse?.statusCode)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                Log.i("TideGame", "pageStarted url=" + url)
                loading = true
                // 刷新包装页后 iframe 会重新请求 Bin，需要再次下发。
                injected = false
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                Log.i("TideGame", "pageFinished url=" + url + " hexLen=" + (binHex?.length ?: -1) + " injected=" + injected)
                loading = false
                val hex = binHex
                // 服务端 manager-bin.js 只接受同源父页通过 postMessage 下发的 Bin，
                // 顶层直接打开 game.html 会提示重新登录；由包装页完成握手后再提供给游戏 iframe。
                if (hex != null && !injected) {
                    injected = true
                    val script = "window.__tideFit && window.__tideFit(); window.__tideProvideBin && window.__tideProvideBin(" + JSONObject.quote(hex) + ");"
                    view?.evaluateJavascript(script) { result ->
                        Log.i("TideGame", "provideResult=" + result)
                        statusText = getString(R.string.game_loaded)
                    }
                } else {
                    statusText = getString(R.string.game_loaded)
                }
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                Log.i("TideGame", "console " + consoleMessage.message() + " @" + consoleMessage.lineNumber())
                return true
            }
        }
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
        val gameUrl = base + "/game/game.html?fileName=" + encode(fileName) + "&fromManager=true&windowId=" + encode(accountId)
        wrapperHtml = buildWrapperHtml(gameUrl)
        // 用服务端同源地址承载包装页并本地拦截响应，复刻 Web 多开管理器的父页角色；
        // 直接顶层加载 game.html 会被 manager-bin.js 判定为非法来源并显示重新登录提示。
        wrapperUrl = base + "/game/__tide_native_manager__.html?t=" + System.currentTimeMillis()
        webView.loadUrl(wrapperUrl)
    }

    private fun buildWrapperHtml(gameUrl: String): String {
        val gameUrlJs = JSONObject.quote(gameUrl)
        val fileNameJs = JSONObject.quote(fileName)
        val windowIdJs = JSONObject.quote(accountId)
        return """
            <!DOCTYPE html>
            <html>
              <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width,user-scalable=no,initial-scale=1,maximum-scale=1" />
                <style>
                  html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #171717; overflow: hidden; }
                  iframe { position: fixed; display: block; left: 0; top: 0; width: 100%; height: 100%; border: 0; }
                </style>
              </head>
              <body>
                <iframe id="game"></iframe>
                <script>
                  (function () {
                    'use strict';
                    var gameUrl = $gameUrlJs;
                    var fileName = $fileNameJs;
                    var windowId = $windowIdJs;
                    var frame = document.getElementById('game');
                    var binHex = null;
                    var pending = [];
                    var started = false;
                    // Android WebView 的包装页根元素百分比高度和 100vh 可能为 0（已实测 363x0），
                    // 必须按 window.innerWidth/innerHeight 显式给 iframe 像素尺寸，否则游戏以 0 高度启动后只出声不出画。
                    function fit() {
                      var w = Math.max(0, window.innerWidth || document.documentElement.clientWidth || 0);
                      var h = Math.max(0, window.innerHeight || document.documentElement.clientHeight || 0);
                      if (window.visualViewport) {
                        w = Math.max(w, window.visualViewport.width || 0);
                        h = Math.max(h, window.visualViewport.height || 0);
                      }
                      frame.style.width = w + 'px';
                      frame.style.height = h + 'px';
                      return w > 0 && h > 0;
                    }
                    function start() {
                      if (started || !fit()) return;
                      started = true;
                      frame.src = gameUrl;
                    }
                    window.__tideFit = fit;
                    console.log('wrapper start origin=' + window.location.origin + ' url=' + gameUrl + ' size=' + window.innerWidth + 'x' + window.innerHeight);
                    frame.addEventListener('load', function () { console.log('wrapper frame load'); });
                    function reply(requestId) {
                      if (!binHex || !frame.contentWindow) return;
                      console.log('wrapper reply requestId=' + requestId);
                      frame.contentWindow.postMessage({ type: 'managerBinResponse', windowId: windowId, requestId: requestId, hex: binHex }, window.location.origin);
                    }
                    window.__tideProvideBin = function (hex) {
                      console.log('wrapper provide len=' + (hex && hex.length));
                      if (typeof hex !== 'string' || !hex.length || hex.length > 8 * 1024 * 1024 || hex.length % 2 || !/^[0-9a-f]+$/i.test(hex)) return 'invalid';
                      binHex = hex;
                      while (pending.length) reply(pending.shift());
                      return 'ok';
                    };
                    window.addEventListener('message', function (event) {
                      console.log('wrapper msg origin=' + event.origin + ' sameSource=' + (event.source === frame.contentWindow) + ' type=' + (event.data && event.data.type));
                      if (event.origin !== window.location.origin || event.source !== frame.contentWindow) return;
                      var data = event.data;
                      if (!data || data.type !== 'managerBinRequest' || data.windowId !== windowId || data.fileName !== fileName
                        || typeof data.requestId !== 'string' || !data.requestId.length || data.requestId.length > 128) return;
                      if (binHex) reply(data.requestId); else pending.push(data.requestId);
                    });
                    window.addEventListener('pagehide', function () { binHex = null; pending.length = 0; }, { once: true });
                    window.addEventListener('resize', function () { fit(); start(); });
                    if (window.visualViewport) window.visualViewport.addEventListener('resize', function () { fit(); start(); });
                    start();
                    var fitTries = 0;
                    var fitTimer = window.setInterval(function () {
                      fit();
                      start();
                      if (started || ++fitTries > 100) window.clearInterval(fitTimer);
                    }, 50);
                  })();
                </script>
              </body>
            </html>
        """.trimIndent()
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
