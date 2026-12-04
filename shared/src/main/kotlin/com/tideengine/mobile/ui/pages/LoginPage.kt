package com.tideengine.mobile.ui.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.stringResource
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.CouiPageScaffold
import com.tideengine.mobile.ui.components.isWideWindow
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.dto.PublicUser
import com.tideengine.mobile.auth.cap.InvisibleCapHost
import com.tideengine.mobile.auth.cap.InvisibleCapVerifier
import com.tideengine.mobile.ui.components.TideLogo
import com.tideengine.mobile.ui.components.TidePrimaryButton
import com.tideengine.mobile.ui.components.errorText
import com.tideengine.mobile.ui.legal.PRIVACY_POLICY
import com.tideengine.mobile.ui.legal.USER_AGREEMENT
import com.tideengine.mobile.ui.legal.toAnnotatedString
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.preference.CheckboxPreference
import io.github.suqi8.coui.kmp.basic.FullPageStatement
import io.github.suqi8.coui.kmp.basic.InputView
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.launch

@Composable
fun LoginPage(onAuthenticated: (PublicUser) -> Unit, modifier: Modifier = Modifier) {
    val scheme = COUITheme.colorScheme
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val capVerifier = remember { InvisibleCapVerifier() }

    // InputView 只接收纯 String，状态随之简化（不再需要 TextFieldValue.Saver）
    var identifier by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rememberMe by rememberSaveable { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 协议文档在 App 内以浮层展示，不跳网页（WebView 冷启动代价高、体验差）。
    // legalDoc 在关闭时保留（只是不再可见），退出动画期间仍要渲染内容
    var legalId by rememberSaveable { mutableStateOf("user") }
    val legalDoc = if (legalId == "privacy") PRIVACY_POLICY else USER_AGREEMENT
    var sheetVisible by rememberSaveable { mutableStateOf(false) }

    fun submit() {
        // 空内容不再弹「请输入账号和密码」提示（登录按钮在空字段时禁用）；
        // 该分支只作为兜底，静默返回
        val account = identifier.trim()
        if (account.isBlank() || password.isBlank() || loading) return
        loading = true
        error = null
        scope.launch {
            try {
                val capToken = if (ServiceLocator.auth.options().capEnabled) {
                    capVerifier.verify(ServiceLocator.apiBaseUrl, account)
                } else null
                val response = ServiceLocator.auth.login(account, password, rememberMe, capToken)
                onAuthenticated(response.user)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                error = errorText(throwable, resources)
            } finally {
                loading = false
            }
        }
    }

    val agreementPrefix = stringResource(R.string.login_agreement_prefix)
    val agreementUser = stringResource(R.string.login_agreement_user)
    val agreementAnd = stringResource(R.string.login_agreement_and)
    val agreementPrivacy = stringResource(R.string.login_agreement_privacy)

    // 根容器不滚动：协议浮层必须渲染在滚动容器之外——它在自身带内滚动，
    // 放进 verticalScroll 会收到无限高度约束，COUI 的 overscroll 测量节点
    // 直接抛异常（真机点协议链接即闪退）；遮罩也必须铺满根容器而非仅内容区。
    BackHandler(enabled = sheetVisible) { sheetVisible = false }
    CouiPageScaffold(title = stringResource(R.string.app_name), modifier = modifier, wide = isWideWindow()) { page ->
    Box(modifier = Modifier.fillMaxSize()) {
        InvisibleCapHost(capVerifier)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(page.contentPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 头部：logo + 标题 + 副标题，全部居中
            TideLogo()
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.login_subtitle),
                style = COUITheme.textStyles.bodyM,
                color = scheme.labelSecondary,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(28.dp))

            // 输入区：COUI InputView（ColorOS 设置同款「卡片单输入」，2.x 默认
            // cardBackground 即可见卡片色）。账号框不开 showClearButton —— 清除
            // 按钮按焦点与内容条件出现，出现时撑高输入行导致视觉抖动；密码可见
            // 切换是常驻元素，高度恒定可保留
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InputView(
                    value = identifier,
                    onValueChange = { identifier = it },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.login_account),
                    label = stringResource(R.string.login_account_hint),
                    enabled = !loading,
                    errorMessage = error.orEmpty(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                )

                InputView(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.login_password),
                    // 与服务端密码策略（8-72 位）一致的引导提示
                    label = stringResource(R.string.login_password_hint),
                    enabled = !loading,
                    showPasswordToggle = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                )
            }

            Card(modifier = Modifier.padding(top = 16.dp).fillMaxWidth()) {
                CardListGroup {
                    item {
                        CheckboxPreference(
                            title = stringResource(R.string.login_remember), checked = rememberMe,
                            onCheckedChange = { rememberMe = it }, enabled = !loading,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            TidePrimaryButton(
                text = stringResource(R.string.login_submit),
                // 空内容时禁用登录（不再弹「请输入账号和密码」提示）
                enabled = !loading && identifier.isNotBlank() && password.isNotBlank(),
                loading = loading,
                onClick = { submit() },
            )

            Spacer(Modifier.height(20.dp))

            // 协议声明：与 Web 端登录页一致；链接在 App 内浮层打开，不走浏览器。
            // 链接颜色用外层 withStyle 提供（TextLinkStyles 构造参数各版本不一致，
            // 不直接依赖它）
            Text(
                text = buildAnnotatedString {
                    append(agreementPrefix)
                    withStyle(SpanStyle(color = scheme.primary)) {
                        withLink(
                            LinkAnnotation.Clickable("user") {
                                legalId = "user"
                                sheetVisible = true
                            },
                        ) { append(agreementUser) }
                    }
                    append(agreementAnd)
                    withStyle(SpanStyle(color = scheme.primary)) {
                        withLink(
                            LinkAnnotation.Clickable("privacy") {
                                legalId = "privacy"
                                sheetVisible = true
                            },
                        ) { append(agreementPrivacy) }
                    }
                },
                style = COUITheme.textStyles.bodyXS,
                color = scheme.labelSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))

            // 服务地址脚注：只展示主机与端口，去掉协议头，居中弱化
            Text(
                text = stringResource(R.string.login_server, ServiceLocator.apiBaseUrl.substringAfter("://")),
                style = COUITheme.textStyles.bodyXS,
                color = scheme.labelSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        }

        // 协议页渲染在滚动容器之外（COUI FullPageStatement：居中标题 + 可滚动
        // 正文 + 底部主按钮），铺满根容器；打开 / 关闭带淡入淡出 + 缩放动画，
        // 关闭时 legalDoc 保留供退出动画渲染
        AnimatedVisibility(
            visible = sheetVisible,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.92f,
                animationSpec = tween(200),
            ),
            exit = fadeOut(tween(140)) + scaleOut(
                targetScale = 0.96f,
                animationSpec = tween(160),
            ),
        ) {
            legalDoc.let { doc ->
                FullPageStatement(
                    title = doc.title,
                    content = doc.toAnnotatedString(),
                    primaryButtonText = stringResource(R.string.login_acknowledge),
                    onPrimaryButtonClick = { sheetVisible = false },
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scheme.backgroundElevated),
                )
            }
        }
    }
    }
}
