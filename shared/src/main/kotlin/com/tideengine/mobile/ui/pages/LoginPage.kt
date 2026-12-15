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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.dto.PublicUser
import com.tideengine.mobile.auth.cap.InvisibleCapHost
import com.tideengine.mobile.ui.components.CaptchaSliderDialog
import com.tideengine.mobile.ui.components.CouiPageScaffold
import com.tideengine.mobile.ui.components.TideGhostButton
import com.tideengine.mobile.ui.components.TideLogo
import com.tideengine.mobile.ui.components.TidePrimaryButton
import com.tideengine.mobile.ui.components.errorText
import com.tideengine.mobile.ui.components.isWideWindow
import com.tideengine.mobile.ui.legal.PRIVACY_POLICY
import com.tideengine.mobile.ui.legal.USER_AGREEMENT
import com.tideengine.mobile.ui.legal.toAnnotatedString
import com.tideengine.mobile.shared.R
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.FullPageStatement
import io.github.suqi8.coui.kmp.basic.InputView
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.preference.CheckboxPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val USERNAME_REGEX = Regex("^[a-zA-Z0-9_]{3,32}$")
private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
private val EMAIL_CODE_REGEX = Regex("^\\d{6}$")

@Composable
fun LoginPage(onAuthenticated: (PublicUser) -> Unit, modifier: Modifier = Modifier) {
    val scheme = COUITheme.colorScheme
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val capVerifier = ServiceLocator.capVerifier

    var registerMode by rememberSaveable { mutableStateOf(false) }
    var allowRegistration by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            allowRegistration = ServiceLocator.auth.options().allowRegistration
        } catch (throwable: Throwable) {
            // 选项拉取失败不阻塞登录；提交登录时仍会再次拉取并展示真实错误。
            if (throwable is CancellationException) throw throwable
        }
    }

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

    fun submitLogin() {
        // 空内容不再弹「请输入账号和密码」提示（登录按钮在空字段时禁用）；
        // 该分支只作为兜底，静默返回
        val account = identifier.trim()
        if (account.isBlank() || password.isBlank() || loading) return
        loading = true
        error = null
        scope.launch {
            try {
                val capToken = if (ServiceLocator.auth.options().capEnabled) {
                    capVerifier.verify(ServiceLocator.apiBaseUrl, action = "login", subject = account)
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

    // 根容器不滚动：协议浮层必须渲染在滚动容器之外——它在自身带内滚动，
    // 放进 verticalScroll 会收到无限高度约束，COUI 的 overscroll 测量节点
    // 直接抛异常（真机点协议链接即闪退）；遮罩也必须铺满根容器而非仅内容区。
    BackHandler(enabled = sheetVisible) { sheetVisible = false }
    BackHandler(enabled = registerMode && !sheetVisible) { registerMode = false }
    CouiPageScaffold(title = stringResource(R.string.app_name), modifier = modifier, wide = isWideWindow()) { page ->
        Box(modifier = Modifier.fillMaxSize()) {
            // 登录、注册和邮箱验证码共用同一个隐藏 WebView 宿主，避免滑块弹窗打开时 CAP 容器被回收。
            InvisibleCapHost(capVerifier)
            if (registerMode) {
                RegisterForm(
                    contentPadding = page.contentPadding,
                    onAuthenticated = onAuthenticated,
                    onBack = {
                        registerMode = false
                        error = null
                    },
                    onShowLegal = { legalId = it; sheetVisible = true },
                )
            } else {
                LoginForm(
                    contentPadding = page.contentPadding,
                    identifier = identifier,
                    onIdentifierChange = { identifier = it },
                    password = password,
                    onPasswordChange = { password = it },
                    rememberMe = rememberMe,
                    onRememberMeChange = { rememberMe = it },
                    loading = loading,
                    error = error.orEmpty(),
                    onRegister = if (allowRegistration) {
                        {
                            error = null
                            registerMode = true
                        }
                    } else null,
                    onSubmit = { submitLogin() },
                    onShowLegal = { legalId = it; sheetVisible = true },
                )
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

@Composable
private fun LoginForm(
    contentPadding: PaddingValues,
    identifier: String,
    onIdentifierChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    rememberMe: Boolean,
    onRememberMeChange: (Boolean) -> Unit,
    loading: Boolean,
    error: String,
    onRegister: (() -> Unit)?,
    onSubmit: () -> Unit,
    onShowLegal: (String) -> Unit,
) {
    val scheme = COUITheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 头部：logo + 副标题，全部居中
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
                    onValueChange = onIdentifierChange,
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.login_account),
                    label = stringResource(R.string.login_account_hint),
                    enabled = !loading,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                )

                InputView(
                    value = password,
                    onValueChange = onPasswordChange,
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

            FormError(error)

            Card(modifier = Modifier.padding(top = 16.dp).fillMaxWidth()) {
                CardListGroup {
                    item {
                        CheckboxPreference(
                            title = stringResource(R.string.login_remember), checked = rememberMe,
                            onCheckedChange = onRememberMeChange, enabled = !loading,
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
                onClick = onSubmit,
            )

            if (onRegister != null) {
                Spacer(Modifier.height(4.dp))
                TideGhostButton(
                    text = stringResource(R.string.login_register_link),
                    enabled = !loading,
                    onClick = onRegister,
                )
            }

            Spacer(Modifier.height(12.dp))

            AgreementText(onShowLegal = onShowLegal)
            Spacer(Modifier.height(10.dp))
            ServerFootnote()
        }
    }
}

@Composable
private fun RegisterForm(
    contentPadding: PaddingValues,
    onAuthenticated: (PublicUser) -> Unit,
    onBack: () -> Unit,
    onShowLegal: (String) -> Unit,
) {
    val scheme = COUITheme.colorScheme
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var displayName by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var emailCode by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var sendingCode by remember { mutableStateOf(false) }
    var cooldown by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var sliderVisible by remember { mutableStateOf(false) }
    var sliderEmail by remember { mutableStateOf("") }

    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1000)
            cooldown -= 1
        }
    }

    fun validEmail(value: String): Boolean = value.length <= 160 && EMAIL_REGEX.matches(value)

    fun requestEmailCode() {
        if (sendingCode || loading || cooldown > 0) return
        val target = email.trim()
        if (!validEmail(target)) {
            error = resources.getString(R.string.register_error_email)
            return
        }
        error = null
        sliderEmail = target
        sliderVisible = true
    }

    fun sendEmailCode(emailForCode: String, nextCaptchaToken: String) {
        if (sendingCode) return
        sendingCode = true
        error = null
        scope.launch {
            try {
                val result = ServiceLocator.auth.sendEmailCode(emailForCode, nextCaptchaToken)
                if (email.trim() == emailForCode) {
                    cooldown = result.cooldown.coerceAtLeast(0)
                }
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                error = errorText(throwable, resources)
            } finally {
                sendingCode = false
            }
        }
    }

    fun submitRegistration() {
        if (loading || sendingCode) return
        val display = displayName.trim()
        val user = username.trim()
        val mail = email.trim()
        val code = emailCode.trim()
        val pass = password
        val confirm = confirmPassword
        val validationError = when {
            display.length !in 1..40 -> R.string.register_error_display_name
            !USERNAME_REGEX.matches(user) -> R.string.register_error_username
            !validEmail(mail) -> R.string.register_error_email
            !EMAIL_CODE_REGEX.matches(code) -> R.string.register_error_code
            pass.length !in 8..72 -> R.string.register_error_password
            pass != confirm -> R.string.register_error_password_mismatch
            else -> null
        }
        if (validationError != null) {
            error = resources.getString(validationError)
            return
        }
        loading = true
        error = null
        scope.launch {
            try {
                val capEnabled = ServiceLocator.auth.options().capEnabled
                val capToken = if (capEnabled) {
                    ServiceLocator.capVerifier.verify(
                        ServiceLocator.apiBaseUrl,
                        action = "register",
                        subject = mail,
                    )
                } else null
                val response = ServiceLocator.auth.register(
                    username = user,
                    email = mail,
                    displayName = display,
                    password = pass,
                    emailCode = code,
                    capToken = capToken,
                )
                onAuthenticated(response.user)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                error = errorText(throwable, resources)
            } finally {
                loading = false
            }
        }
    }

    val inputsEnabled = !loading && !sendingCode
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TideLogo()
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.register_title),
                style = COUITheme.textStyles.buttonL,
                color = scheme.labelPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.register_subtitle),
                style = COUITheme.textStyles.bodyM,
                color = scheme.labelSecondary,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(24.dp))

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InputView(
                    value = displayName,
                    onValueChange = { displayName = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.register_display_name),
                    label = stringResource(R.string.register_display_name_hint),
                    enabled = inputsEnabled,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next,
                    ),
                )

                InputView(
                    value = username,
                    onValueChange = { username = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.register_username),
                    label = stringResource(R.string.register_username_hint),
                    enabled = inputsEnabled,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next,
                    ),
                )

                InputView(
                    value = email,
                    onValueChange = {
                        email = it
                        cooldown = 0
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.register_email),
                    label = stringResource(R.string.register_email_hint),
                    enabled = inputsEnabled,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                )

                TideGhostButton(
                    text = when {
                        cooldown > 0 -> stringResource(R.string.register_send_code_countdown, cooldown)
                        sendingCode -> stringResource(R.string.common_processing)
                        else -> stringResource(R.string.register_send_code)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = inputsEnabled && cooldown == 0 && email.isNotBlank() && !sendingCode,
                    onClick = { requestEmailCode() },
                )

                InputView(
                    value = emailCode,
                    onValueChange = { emailCode = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.register_code),
                    label = stringResource(R.string.register_code_hint),
                    enabled = inputsEnabled,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                )

                InputView(
                    value = password,
                    onValueChange = { password = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.register_password),
                    label = stringResource(R.string.register_password_hint),
                    enabled = inputsEnabled,
                    showPasswordToggle = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                )

                InputView(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.register_confirm_password),
                    label = stringResource(R.string.register_confirm_password_hint),
                    enabled = inputsEnabled,
                    showPasswordToggle = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                )
            }

            FormError(error.orEmpty())

            Spacer(Modifier.height(16.dp))

            TidePrimaryButton(
                text = stringResource(R.string.register_submit),
                enabled = inputsEnabled &&
                    displayName.isNotBlank() && username.isNotBlank() && email.isNotBlank() &&
                    emailCode.isNotBlank() && password.isNotBlank() && confirmPassword.isNotBlank(),
                loading = loading,
                onClick = { submitRegistration() },
            )

            Spacer(Modifier.height(4.dp))

            TideGhostButton(
                text = stringResource(R.string.register_back_to_login),
                enabled = inputsEnabled,
                onClick = onBack,
            )

            Spacer(Modifier.height(12.dp))

            AgreementText(onShowLegal = onShowLegal)
            Spacer(Modifier.height(10.dp))
            ServerFootnote()
        }
    }

    if (sliderVisible) {
        CaptchaSliderDialog(
            email = sliderEmail,
            onDismiss = { sliderVisible = false },
            onVerified = { token ->
                sliderVisible = false
                sendEmailCode(sliderEmail, token)
            },
        )
    }
}

@Composable
private fun FormError(message: String) {
    if (message.isBlank()) return
    Text(
        text = message,
        style = COUITheme.textStyles.bodyM,
        color = COUITheme.colorScheme.error,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@Composable
private fun AgreementText(onShowLegal: (String) -> Unit) {
    val scheme = COUITheme.colorScheme
    val agreementPrefix = stringResource(R.string.login_agreement_prefix)
    val agreementUser = stringResource(R.string.login_agreement_user)
    val agreementAnd = stringResource(R.string.login_agreement_and)
    val agreementPrivacy = stringResource(R.string.login_agreement_privacy)
    Text(
        text = buildAnnotatedString {
            append(agreementPrefix)
            withStyle(SpanStyle(color = scheme.primary)) {
                withLink(
                    LinkAnnotation.Clickable("user") { onShowLegal("user") },
                ) { append(agreementUser) }
            }
            append(agreementAnd)
            withStyle(SpanStyle(color = scheme.primary)) {
                withLink(
                    LinkAnnotation.Clickable("privacy") { onShowLegal("privacy") },
                ) { append(agreementPrivacy) }
            }
        },
        style = COUITheme.textStyles.bodyXS,
        color = scheme.labelSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ServerFootnote() {
    val scheme = COUITheme.colorScheme
    // 服务地址脚注：只展示主机与端口，去掉协议头，居中弱化
    Text(
        text = stringResource(R.string.login_server, ServiceLocator.apiBaseUrl.substringAfter("://")),
        style = COUITheme.textStyles.bodyXS,
        color = scheme.labelSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}
