package com.tideengine.mobile.ui.components

import android.content.res.Resources
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.shared.R
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.blur.MaterialBlurDefaults
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.layout.DialogDefaults
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.preference.InputView
import io.github.suqi8.coui.kmp.theme.COUITheme

object TideDefaults {
    val PageInset = 16.dp
    val CardGap = 16.dp
    val TouchHeight = 44.dp
}

@Composable
fun TideLogo(modifier: Modifier = Modifier, size: Int = 72) {
    Surface(
        modifier = modifier.size(size.dp), shape = CircleShape,
        color = COUITheme.colorScheme.primary, contentColor = COUITheme.colorScheme.onPrimary,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.brand_mark), style = COUITheme.textStyles.headlineL)
        }
    }
}

/** 表单内容使用统一内边距；偏好行卡片应直接用 CardListGroup 的行内边距。 */
@Composable
fun TideCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier.padding(horizontal = TideDefaults.PageInset).padding(bottom = TideDefaults.CardGap).fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun TidePrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = TideDefaults.TouchHeight),
        enabled = enabled && !loading, colors = ButtonDefaults.buttonColorsPrimary(),
    ) {
        Text(if (loading) stringResource(R.string.common_processing) else text, style = COUITheme.textStyles.buttonL)
    }
}

@Composable
fun TideGhostButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = COUITheme.colorScheme
    TextButton(
        text = text, onClick = onClick, modifier = modifier.heightIn(min = TideDefaults.TouchHeight), enabled = enabled,
        colors = ButtonDefaults.textButtonColorsBorderless(textColor = if (danger) scheme.error else scheme.primary),
        textStyle = COUITheme.textStyles.buttonM,
    )
}

@Composable
fun TideTag(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = COUITheme.colorScheme.labelSecondary,
    background: Color = COUITheme.colorScheme.container4,
) {
    TagView(text = text, modifier = modifier, colors = TagViewDefaults.tagViewColors(containerColor = background, contentColor = color))
}

@Composable
fun TideEmptyState(text: String, modifier: Modifier = Modifier) {
    EmptyState(title = text, modifier = modifier.fillMaxWidth().padding(32.dp), sizeType = EmptyStateSizeType.Small)
}

@Composable
fun TideErrorBanner(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    val scheme = COUITheme.colorScheme
    TopTips(
        text = message, modifier = modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp),
        actionText = if (onRetry != null) stringResource(R.string.common_retry) else null, onAction = onRetry,
        colors = TopTipsDefaults.topTipsColors(containerColor = scheme.errorTextBg, contentColor = scheme.error),
    )
}

@Composable
fun TideNoticeBanner(message: String, modifier: Modifier = Modifier) {
    TopTips(text = message, modifier = modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp))
}

@Composable
fun TideLoadingRow(modifier: Modifier = Modifier, text: String = stringResource(R.string.common_loading)) {
    Row(modifier.fillMaxWidth().padding(28.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, color = COUITheme.colorScheme.labelSecondary, style = COUITheme.textStyles.bodyM)
    }
}

@Composable
fun TideStatRow(label: String, value: String, modifier: Modifier = Modifier) {
    BasicComponent(modifier = modifier, title = label, summary = value)
}

/** 确认弹窗必须放在页面 overlays 中，不能随列表行回收而消失。 */
@Composable
fun TideConfirmDialog(
    show: Boolean,
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    destructive: Boolean = true,
) {
    val blur = panelBlur(MaterialBlurDefaults::dialog)
    val action = DialogButtonBarAction(confirmText, enabled = !busy, recommended = !destructive, onClick = onConfirm)
    OverlayDialog(
        show = show, modifier = modifier, title = title, summary = message,
        backgroundModifier = blur?.backgroundModifier ?: Modifier,
        backgroundColor = blur?.backgroundColor ?: DialogDefaults.backgroundColor(), materialStroke = blur != null,
        onDismissRequest = { if (!busy) onDismiss() },
    ) {
        DialogButtonBar(
            negative = DialogButtonBarAction(stringResource(R.string.common_cancel), enabled = !busy, onClick = onDismiss),
            positive = if (destructive) null else action, neutral = if (destructive) action else null,
        )
    }
}

/** 带单行输入框的弹窗；用于激活码等无法用确认弹窗收集的短文本。 */
@Composable
fun TideInputDialog(
    show: Boolean,
    title: String,
    message: String?,
    inputTitle: String,
    value: String,
    onValueChange: (String) -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    error: String? = null,
) {
    val blur = panelBlur(MaterialBlurDefaults::dialog)
    OverlayDialog(
        show = show, modifier = modifier, title = title, summary = message,
        backgroundModifier = blur?.backgroundModifier ?: Modifier,
        backgroundColor = blur?.backgroundColor ?: DialogDefaults.backgroundColor(), materialStroke = blur != null,
        onDismissRequest = { if (!busy) onDismiss() },
        customContent = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!error.isNullOrBlank()) {
                    Text(error, color = COUITheme.colorScheme.error, style = COUITheme.textStyles.bodyM)
                }
                InputView(
                    value = value, onValueChange = onValueChange, title = inputTitle,
                    modifier = Modifier.fillMaxWidth(), enabled = !busy,
                )
            }
        },
    ) {
        DialogButtonBar(
            negative = DialogButtonBarAction(stringResource(R.string.common_cancel), enabled = !busy, onClick = onDismiss),
            positive = DialogButtonBarAction(confirmText, enabled = !busy, recommended = true, onClick = onConfirm),
        )
    }
}

fun errorText(throwable: Throwable, resources: Resources): String = when (throwable) {
    is ApiException -> if (throwable.isNetworkError) resources.getString(R.string.error_network) else throwable.message
    is AvatarProcessException -> resources.getString(throwable.messageRes)
    else -> resources.getString(R.string.error_operation)
}

fun formatIsoDate(value: String?): String {
    if (value.isNullOrBlank()) return "—"
    return runCatching {
        java.time.Instant.parse(value).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrDefault(value.replace('T', ' ').take(16))
}
