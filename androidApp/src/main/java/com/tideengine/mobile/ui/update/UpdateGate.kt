package com.tideengine.mobile.ui.update

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.taotao.music.update.UpdateStage
import com.taotao.music.update.UpdateStatus
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.blur.MaterialBlurDefaults
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.layout.DialogDefaults
import io.github.suqi8.coui.kmp.overlay.OverlayDialog

private val OPTIONAL_STAGES = setOf(UpdateStage.AVAILABLE, UpdateStage.DOWNLOADING, UpdateStage.READY, UpdateStage.FAILED)

/** 强制更新必须先于登录渲染；下载失败仍保留门禁，不能绕过升级要求。 */
@Composable
fun UpdateGate(
    status: UpdateStatus,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (status.blocking) {
        ForceUpdatePage(status, onInstall, onDownload, onRetry)
    } else {
        content()
        OptionalUpdateDialog(status, onDownload, onInstall, onDismiss, onRetry)
    }
}

@Composable
private fun ForceUpdatePage(status: UpdateStatus, onInstall: () -> Unit, onDownload: () -> Unit, onRetry: () -> Unit) {
    CouiPage(title = stringResource(R.string.update_title), wide = isWideWindow()) {
        item {
            TideNoticeBanner(stringResource(R.string.update_required))
            TideCard {
                status.release?.let { release ->
                    Text(release.versionName + " (" + release.versionCode + ")")
                    if (release.releaseNote.isNotBlank()) Text(release.releaseNote)
                }
                when (status.stage) {
                    UpdateStage.DOWNLOADING -> {
                        Text(stringResource(R.string.update_downloading, status.progressPercent.toString() + "%"))
                        LinearProgressIndicator(progress = status.progressPercent / 100f, modifier = Modifier.fillMaxWidth())
                    }
                    UpdateStage.READY -> {
                        TidePrimaryButton(stringResource(R.string.update_install), onClick = onInstall)
                        TideGhostButton(stringResource(R.string.update_redownload), onClick = onDownload)
                    }
                    UpdateStage.FAILED -> {
                        Text(status.error ?: stringResource(R.string.update_failed))
                        TidePrimaryButton(stringResource(R.string.common_retry), onClick = onRetry)
                    }
                    else -> TidePrimaryButton(
                        stringResource(if (status.release == null) R.string.update_check else R.string.update_download),
                        onClick = if (status.release == null) onRetry else onDownload,
                    )
                }
            }
        }
    }
}

/** 弹窗在下载到就绪期间保持同一实例，快网下也不会丢失进度反馈。 */
@Composable
private fun OptionalUpdateDialog(status: UpdateStatus, onDownload: () -> Unit, onInstall: () -> Unit, onDismiss: () -> Unit, onRetry: () -> Unit) {
    val blur = panelBlur(MaterialBlurDefaults::dialog)
    val downloading = status.stage == UpdateStage.DOWNLOADING
    var downloadHidden by remember(status.release?.versionCode) { mutableStateOf(false) }

    // 下载中的隐藏只改变展示，不能清空运行时仍需使用的版本与安装包元数据。
    val dismiss = { if (downloading) downloadHidden = true else onDismiss() }
    val actionText = stringResource(when (status.stage) {
        UpdateStage.READY -> R.string.update_install
        UpdateStage.FAILED -> R.string.common_retry
        else -> R.string.update_download
    })
    OverlayDialog(
        show = !status.forced && status.stage in OPTIONAL_STAGES && !(downloading && downloadHidden),
        title = stringResource(when (status.stage) {
            UpdateStage.READY -> R.string.update_ready
            UpdateStage.FAILED -> R.string.update_failed
            else -> R.string.update_title
        }),
        summary = if (downloading) stringResource(R.string.update_downloading, status.progressPercent.toString() + "%")
            else if (status.stage == UpdateStage.FAILED) status.error ?: stringResource(R.string.update_failed)
            else status.release?.versionName.orEmpty(),
        backgroundModifier = blur?.backgroundModifier ?: Modifier,
        backgroundColor = blur?.backgroundColor ?: DialogDefaults.backgroundColor(), materialStroke = blur != null,
        onDismissRequest = dismiss,
        customContent = if (downloading) {{
            LinearProgressIndicator(progress = status.progressPercent / 100f, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }} else null,
    ) {
        DialogButtonBar(
            negative = DialogButtonBarAction(stringResource(if (downloading) R.string.update_hide else R.string.update_later), onClick = dismiss),
            positive = if (downloading) null else DialogButtonBarAction(actionText, recommended = true, onClick = {
                when (status.stage) {
                    UpdateStage.READY -> onInstall()
                    UpdateStage.FAILED -> onRetry()
                    else -> onDownload()
                }
            }),
        )
    }
}
