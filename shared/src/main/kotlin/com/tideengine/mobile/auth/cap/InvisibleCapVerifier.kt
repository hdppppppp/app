package com.tideengine.mobile.auth.cap

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.api.dto.CapChallengeDto
import com.tideengine.mobile.api.dto.CapContextRequest
import com.tideengine.mobile.api.dto.CapRedeemRequest
import com.tideengine.mobile.data.AuthRepository
import java.io.ByteArrayInputStream
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

private const val BRIDGE_NAME = "CapBridge"

/** WebView、消息桥与令牌均只存活于当前登录尝试；不得记录或持久化令牌。 */
internal class InvisibleCapVerifier(private val auth: AuthRepository) {
    private var container: FrameLayout? = null
    private var activeView: WebView? = null
    private var pending: CompletableDeferred<String>? = null
    private val mutex = Mutex()

    fun attach(view: FrameLayout) {
        container = view
    }

    fun detach(view: FrameLayout) {
        if (container !== view) return
        container = null
        pending?.cancel()
        activeView?.let(::release)
    }

    suspend fun verify(baseUrl: String, identifier: String): String =
        verify(baseUrl, action = "login", subject = identifier, capChallenge = null)

    /**
     * 登录、注册与邮箱验证码共用同一无感验证页。
     * 滑块挑战签发的 CAP 证明通过 ready 回复原样透传，WebView 不缓存任何验证结果。
     */
    suspend fun verify(
        baseUrl: String,
        action: String,
        subject: String,
        capChallenge: CapChallengeDto? = null,
    ): String = withContext(Dispatchers.Main.immediate) {
        require(action == "login" || action == "register" || action == "email_code")
        mutex.withLock {
            require(subject.isNotBlank() && subject.length <= 160)
            val policy = CapOriginPolicy(baseUrl)
            check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
            val parent = checkNotNull(container)
            val result = CompletableDeferred<String>()
            val requestId = UUID.randomUUID().toString()
            val targetUrl = "${policy.pageUrl}#$requestId"
            val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val apiRequests = mutableSetOf<String>()
            var view: WebView? = null
            pending = result
            try {
                withTimeout(60000) {
                    WebView.setWebContentsDebuggingEnabled(false)
                    val webView = createView(parent.context, policy, targetUrl, result)
                    view = webView
                    activeView = webView
                    WebViewCompat.addWebMessageListener(webView, BRIDGE_NAME, setOf(policy.origin)) {
                            sourceView, message, sourceOrigin, isMainFrame, reply ->
                        if (sourceView !== activeView || !isMainFrame ||
                            !policy.matchesOrigin(sourceOrigin.toString()) || sourceView.url != targetUrl ||
                            message.type != WebMessageCompat.TYPE_STRING || !result.isActive
                        ) return@addWebMessageListener
                        val raw = message.data ?: return@addWebMessageListener
                        when (val payload = parseCapMessage(raw, requestId, CapBridgeContext(action, subject))) {
                            CapBridgeResult.Ready -> reply.postMessage(buildJsonObject {
                                put("version", 1)
                                put("id", requestId)
                                put("action", action)
                                put("subject", subject)
                                put("client", "android")
                                if (capChallenge != null) {
                                    put("capChallenge", Json.encodeToJsonElement(CapChallengeDto.serializer(), capChallenge))
                                }
                            }.toString())
                            is CapBridgeResult.ApiRequest -> {
                                val apiRequest = payload.request
                                if (apiRequests.isNotEmpty() || !apiRequests.add(apiRequest.requestId)) return@addWebMessageListener
                                bridgeScope.launch {
                                    val response = performCapRequest(apiRequest)
                                    apiRequests.remove(apiRequest.requestId)
                                    if (sourceView === activeView && result.isActive) {
                                        reply.postMessage(buildJsonObject {
                                            put("version", 1)
                                            put("id", requestId)
                                            put("type", "api-response")
                                            put("requestId", apiRequest.requestId)
                                            put("status", response.first)
                                            put("body", response.second)
                                        }.toString())
                                    }
                                }
                            }
                            is CapBridgeResult.Solved -> result.complete(payload.token)
                            CapBridgeResult.Failed -> fail(result)
                            null -> Unit
                        }
                    }
                    parent.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    webView.loadUrl(targetUrl)
                    result.await()
                }
            } finally {
                bridgeScope.cancel()
                result.cancel()
                pending = null
                view?.let(::release)
            }
        }
    }

    private suspend fun performCapRequest(request: CapApiRequest): Pair<Int, JsonElement> = try {
        when (request.operation) {
            "challenge" -> 200 to Json.encodeToJsonElement(auth.capChallenge(Json.decodeFromJsonElement<CapContextRequest>(request.input)))
            "redeem" -> 200 to Json.encodeToJsonElement(auth.capRedeem(Json.decodeFromJsonElement<CapRedeemRequest>(request.input)))
            else -> 400 to capError(400, "BAD_REQUEST", "验证请求格式不正确")
        }
    } catch (error: ApiException) {
        val status = error.status.takeIf { it in 400..599 } ?: 503
        val body = error.payload?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            ?: capError(status, error.code ?: "SERVICE_UNAVAILABLE", error.message)
        status to body
    } catch (_: Throwable) {
        503 to capError(503, "SERVICE_UNAVAILABLE", "人机验证服务暂不可用，请稍后重试")
    }

    private fun capError(status: Int, code: String, message: String): JsonElement = buildJsonObject {
        put("defined", false)
        put("code", code)
        put("status", status)
        put("message", message.take(200))
        put("data", JsonNull)
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun createView(
        context: Context,
        policy: CapOriginPolicy,
        targetUrl: String,
        result: CompletableDeferred<String>,
    ): WebView = WebView(context).apply {
        val resourceLoader = if (policy.usesLocalOrigin) CapResourceLoader(policy) else null
        settings.apply {
            // CAP 的模块脚本与 Worker 需要 JS；文件访问、混合内容与弹窗始终禁止。
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        setBackgroundColor(Color.TRANSPARENT)
        alpha = 0.01f
        visibility = View.VISIBLE
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        isLongClickable = false
        isHapticFeedbackEnabled = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, false)
        setDownloadListener { _, _, _, _, _ -> }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, false, false)
            }
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.cancel()
                return true
            }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.cancel()
                return true
            }
            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String, result: JsPromptResult): Boolean {
                result.cancel()
                return true
            }
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                callback.onReceiveValue(null)
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame) fail(result)
                return true
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (policy.allowsRequest(request.url.toString(), request.method, request.isForMainFrame)) {
                    if (resourceLoader == null) return null
                    val resource = resourceLoader.load(request.url.toString(), request.isForMainFrame)
                    if (resource != null) {
                        return WebResourceResponse(resource.mimeType, resource.encoding, 200, "OK",
                            mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"),
                            ByteArrayInputStream(resource.bytes))
                    }
                }
                if (request.isForMainFrame) view.post { fail(result) }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (url != targetUrl) {
                    view.stopLoading()
                    fail(result)
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail(result)
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame) fail(result)
            }
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                fail(result)
            }
            override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
                request.cancel()
                fail(result)
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail(result)
                return true
            }
        }
    }

    private fun fail(result: CompletableDeferred<String>) {
        result.completeExceptionally(IllegalStateException("CAP unavailable"))
    }

    private fun release(view: WebView) {
        if (activeView !== view) return
        activeView = null
        WebViewCompat.removeWebMessageListener(view, BRIDGE_NAME)
        view.stopLoading()
        view.webChromeClient = null
        view.webViewClient = WebViewClient()
        (view.parent as? ViewGroup)?.removeView(view)
        view.removeAllViews()
        view.destroy()
    }
}

/** 保持已挂载且可运行的 1dp 容器，不绘制内容、不接受触摸或辅助功能焦点。 */
@Composable
internal fun InvisibleCapHost(verifier: InvisibleCapVerifier, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier.requiredSize(1.dp).clearAndSetSemantics { },
        factory = { context ->
            object : FrameLayout(context) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean = false
            }.apply {
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                verifier.attach(this)
            }
        },
        onRelease = verifier::detach,
    )
}
