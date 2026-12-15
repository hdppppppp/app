package com.tideengine.mobile.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.api.dto.PublicUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 编辑资料页：头像（选择 / 恢复默认）与昵称修改，从「我的 → 编辑资料」进入。
 *
 * 头像为圆角方形（与「我的」页一致）；保存走 PATCH /api/auth/profile，仅更新
 * 显示名称。页面为「我的」Tab 内的子页，返回即回到「我的」。
 */
@Composable
fun EditProfilePage(
    user: PublicUser,
    onUserUpdated: (PublicUser) -> Unit,
    onSessionExpired: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = COUITheme.colorScheme
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val context = LocalContext.current

    var displayName by rememberSaveable { mutableStateOf(user.displayName) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    var avatarBusy by remember { mutableStateOf(false) }
    var confirmResetAvatar by remember { mutableStateOf(false) }
    var avatarError by remember { mutableStateOf<String?>(null) }
    var avatarNotice by remember { mutableStateOf<String?>(null) }

    fun handleFailure(throwable: Throwable, target: (String) -> Unit) {
        if (throwable is CancellationException) throw throwable
        if (throwable is ApiException && throwable.isUnauthorized) {
            onSessionExpired()
        } else {
            target(errorText(throwable, resources))
        }
    }

    suspend fun uploadAvatar(uri: Uri) {
        avatarBusy = true
        avatarError = null
        avatarNotice = null
        confirmResetAvatar = false
        try {
            val avatar = createAvatarDataUrl(context, uri)
            val updated = ServiceLocator.auth.updateAvatar(avatar)
            avatarNotice = resources.getString(R.string.profile_avatar_success)
            onUserUpdated(updated)
        } catch (throwable: Throwable) {
            handleFailure(throwable) { avatarError = it }
        } finally {
            avatarBusy = false
        }
    }

    val pickAvatarImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch { uploadAvatar(uri) }
        }
    }

    fun resetAvatar() {
        if (avatarBusy) return
        confirmResetAvatar = false
        avatarError = null
        avatarNotice = null
        avatarBusy = true
        scope.launch {
            try {
                val updated = ServiceLocator.auth.resetAvatar()
                avatarNotice = resources.getString(R.string.profile_avatar_reset_success)
                onUserUpdated(updated)
            } catch (throwable: Throwable) {
                handleFailure(throwable) { avatarError = it }
            } finally {
                avatarBusy = false
            }
        }
    }

    fun saveProfile() {
        val name = displayName.trim()
        if (name.isEmpty() || name == user.displayName || saving) return
        saving = true
        error = null
        notice = null
        scope.launch {
            try {
                val updated = ServiceLocator.auth.updateProfile(name)
                notice = resources.getString(R.string.profile_saved)
                onUserUpdated(updated)
            } catch (throwable: Throwable) {
                handleFailure(throwable) { error = it }
            } finally {
                saving = false
            }
        }
    }

    CouiPage(
        title = stringResource(R.string.profile_edit), modifier = modifier, onBack = onBack, wide = isWideWindow(),
        overlays = {
            TideConfirmDialog(
                show = confirmResetAvatar, title = stringResource(R.string.profile_reset_avatar),
                message = stringResource(R.string.profile_reset_avatar_message), confirmText = stringResource(R.string.common_confirm),
                busy = avatarBusy, onConfirm = ::resetAvatar, onDismiss = { confirmResetAvatar = false },
            )
        },
    ) {
        item(key = "avatar") {
            PreferenceCategory(title = stringResource(R.string.profile_avatar))
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = stringResource(R.string.profile_change_avatar), summary = stringResource(R.string.profile_avatar_hint),
                            enabled = !avatarBusy,
                            onClick = { pickAvatarImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            startAction = {
                                Surface(
                                    modifier = Modifier.size(64.dp), shape = RoundedCornerShape(20.dp),
                                    color = scheme.container4, contentColor = scheme.labelPrimary,
                                ) {
                                    AvatarImage(user.avatarUrl, fallback = { Text(user.displayName.take(1).uppercase(), style = COUITheme.textStyles.headlineXS) })
                                }
                            },
                        )
                    }
                    if (!user.avatarUrl.isNullOrEmpty()) item {
                        BasicComponent(title = stringResource(R.string.profile_reset_avatar), enabled = !avatarBusy, onClick = { confirmResetAvatar = true })
                    }
                }
            }
        }
        item(key = "nickname") {
            PreferenceCategory(title = stringResource(R.string.profile_nickname))
            TideCard {
                InputView(
                    value = displayName, onValueChange = { displayName = it.take(50) }, modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.profile_nickname), enabled = !saving,
                )
                TidePrimaryButton(
                    text = stringResource(R.string.profile_save_nickname), loading = saving,
                    enabled = displayName.trim().isNotBlank() && displayName.trim() != user.displayName, onClick = ::saveProfile,
                )
            }
        }
        item(key = "details") {
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item { BasicComponent(title = stringResource(R.string.profile_username), summary = "@" + user.username) }
                    item { BasicComponent(title = stringResource(R.string.profile_email), summary = user.email) }
                }
            }
        }
        avatarError?.let { message -> item { TideErrorBanner(message) } }
        avatarNotice?.let { message -> item { TideNoticeBanner(message) } }
        error?.let { message -> item { TideErrorBanner(message) } }
        notice?.let { message -> item { TideNoticeBanner(message) } }
    }
}
