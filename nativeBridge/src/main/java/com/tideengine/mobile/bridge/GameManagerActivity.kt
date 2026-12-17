package com.tideengine.mobile.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.*
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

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
        hideSystemBars()
        accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID).orEmpty()
        if (accountId.isBlank()) { finish(); return }
        webView = createWebView()
        setContent {
            TideTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF171717))) {
                    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                    if (loading) {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(text = statusText, color = Color(0xFFE8E8E8), style = COUITheme.textStyles.bodyM)
                        }
                    }
                    if (failed) {
                        TideErrorBanner(message = statusText, modifier = Modifier.align(Alignment.BottomCenter), onRetry = ::loadBin)
                    }
                    FloatingBackButton(onBack = { finish() })
                }
            }
        }
        loadBin()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        settings.configureWebView()
        setBackgroundColor(android.graphics.Color.rgb(0x17, 0x17, 0x17))
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (request?.url?.toString() == wrapperUrl) {
                    // 包装页必须处于服务端真实源下，才能与游戏 iframe 同源完成 postMessage 握手。
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(wrapperHtml.toByteArray(Charsets.UTF_8)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                loading = true
                // 刷新包装页后 iframe 会重新请求 Bin，需要再次下发。
                injected = false
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                loading = false
                val hex = binHex
                // 服务端 manager-bin.js 只接受同源父页通过 postMessage 下发的 Bin，
                // 顶层直接打开 game.html 会提示重新登录；由包装页完成握手后再提供给游戏 iframe。
                if (hex != null && !injected) {
                    injected = true
                    val script = "window.__tideFit && window.__tideFit(); window.__tideProvideBin && window.__tideProvideBin(" + JSONObject.quote(hex) + ");"
                    view?.evaluateJavascript(script) { statusText = getString(R.string.game_loaded) }
                } else {
                    statusText = getString(R.string.game_loaded)
                }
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
                    function reply(requestId) {
                      if (!binHex || !frame.contentWindow) return;
                      frame.contentWindow.postMessage({ type: 'managerBinResponse', windowId: windowId, requestId: requestId, hex: binHex }, window.location.origin);
                    }
                    window.__tideProvideBin = function (hex) {
                      if (typeof hex !== 'string' || !hex.length || hex.length > 8 * 1024 * 1024 || hex.length % 2 || !/^[0-9a-f]+$/i.test(hex)) return 'invalid';
                      binHex = hex;
                      while (pending.length) reply(pending.shift());
                      return 'ok';
                    };
                    window.addEventListener('message', function (event) {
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

/** 全屏游戏上方的悬浮返回按钮，可拖动避开游戏界面。 */
@Composable
private fun FloatingBackButton(onBack: () -> Unit) {
    val label = stringResource(R.string.common_back)
    val density = LocalDensity.current
    val margin = with(density) { 12.dp.toPx() }
    val buttonSize = with(density) { 48.dp.toPx() }
    var offset by remember { mutableStateOf(Offset(margin, margin * 4)) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val maxX = (constraints.maxWidth - buttonSize - margin).coerceAtLeast(margin)
        val maxY = (constraints.maxHeight - buttonSize - margin).coerceAtLeast(margin)
        LaunchedEffect(maxX, maxY) {
            offset = Offset(offset.x.coerceIn(margin, maxX), offset.y.coerceIn(margin, maxY))
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0x99171717))
                .border(1.dp, Color(0x55FFFFFF), CircleShape)
                .semantics {
                    contentDescription = label
                    role = Role.Button
                }
                .clickable(onClick = onBack)
                .pointerInput(maxX, maxY, margin, buttonSize) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offset = Offset(
                            (offset.x + dragAmount.x).coerceIn(margin, maxX),
                            (offset.y + dragAmount.y).coerceIn(margin, maxY),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(22.dp)) {
                val stroke = 2.5.dp.toPx()
                drawLine(Color.White, Offset(size.width * 0.24f, size.height * 0.5f), Offset(size.width * 0.78f, size.height * 0.5f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(size.width * 0.24f, size.height * 0.5f), Offset(size.width * 0.48f, size.height * 0.26f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(size.width * 0.24f, size.height * 0.5f), Offset(size.width * 0.48f, size.height * 0.74f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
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
