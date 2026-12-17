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
import androidx.compose.foundation.shape.RoundedCornerShape
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.api.dto.PublicUser
import com.tideengine.mobile.auth.SavedAccount
import io.github.suqi8.coui.kmp.nav.core.NavDisplay
import io.github.suqi8.coui.kmp.nav.core.NavKey
import io.github.suqi8.coui.kmp.nav.core.rememberNavBackStack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
private sealed interface ProfileRoute : NavKey {
    @Serializable data object Overview : ProfileRoute
    @Serializable data object Edit : ProfileRoute
    @Serializable data object Mail : ProfileRoute
    @Serializable data object KeepAlive : ProfileRoute
}

@Composable
fun ProfileTab(
    user: PublicUser,
    onUserUpdated: (PublicUser) -> Unit,
    onSessionExpired: () -> Unit,
    onLoggedOut: () -> Unit,
    modifier: Modifier = Modifier,
    otherAccounts: List<SavedAccount> = emptyList(),
    switching: Boolean = false,
    onAddAccount: () -> Unit = {},
    onSwitchAccount: (SavedAccount) -> Unit = {},
    bottomPadding: Dp = 0.dp,
    onEditingProfileChange: (Boolean) -> Unit = {},
) {
    val stack = rememberNavBackStack<ProfileRoute>(ProfileRoute.Overview)
    LaunchedEffect(stack.lastOrNull()) { onEditingProfileChange(stack.lastOrNull() == ProfileRoute.Edit) }
    NavDisplay(backStack = stack, modifier = modifier, onBack = { if (stack.size > 1) stack.removeLastOrNull() }) {
        entry<ProfileRoute.Overview> {
            ProfileOverview(
                user = user, onSessionExpired = onSessionExpired, onLoggedOut = onLoggedOut,
                otherAccounts = otherAccounts, switching = switching, onAddAccount = onAddAccount,
                onSwitchAccount = onSwitchAccount, bottomPadding = bottomPadding,
                onEdit = { if (stack.lastOrNull() != ProfileRoute.Edit) stack.add(ProfileRoute.Edit) },
                onOpenMail = { if (stack.lastOrNull() != ProfileRoute.Mail) stack.add(ProfileRoute.Mail) },
                onOpenKeepAlive = { if (stack.lastOrNull() != ProfileRoute.KeepAlive) stack.add(ProfileRoute.KeepAlive) },
            )
        }
        entry<ProfileRoute.Edit> {
            EditProfilePage(user, onUserUpdated, onSessionExpired, onBack = { stack.removeLastOrNull() })
        }
        entry<ProfileRoute.Mail> {
            RewardsPage(onBack = { stack.removeLastOrNull() }, onSessionExpired = onSessionExpired)
        }
        entry<ProfileRoute.KeepAlive> {
            KeepAliveStatsPage(onBack = { stack.removeLastOrNull() }, bottomPadding = bottomPadding)
        }
    }
}

@Composable
private fun ProfileOverview(
    user: PublicUser,
    onSessionExpired: () -> Unit,
    onLoggedOut: () -> Unit,
    otherAccounts: List<SavedAccount>,
    switching: Boolean,
    onAddAccount: () -> Unit,
    onSwitchAccount: (SavedAccount) -> Unit,
    bottomPadding: Dp,
    onEdit: () -> Unit,
    onOpenMail: () -> Unit,
    onOpenKeepAlive: () -> Unit,
) {
    val scheme = COUITheme.colorScheme
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    // 密码仅保留在当前页面内存，不写入可恢复的实例状态。
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }

    fun changePassword() {
        if (saving) return
        if (currentPassword.isBlank() || newPassword.length !in 8..72) {
            error = resources.getString(R.string.profile_password_invalid)
            return
        }
        saving = true
        error = null
        notice = null
        scope.launch {
            try {
                ServiceLocator.auth.changePassword(currentPassword, newPassword)
                currentPassword = ""
                newPassword = ""
                notice = resources.getString(R.string.profile_password_success)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                if (throwable is ApiException && throwable.isUnauthorized) onSessionExpired() else error = errorText(throwable, resources)
            } finally { saving = false }
        }
    }

    CouiPage(
        title = stringResource(R.string.nav_profile), wide = isWideWindow(), bottomPadding = bottomPadding,
        overlays = {
            TideConfirmDialog(
                show = confirmLogout, title = stringResource(R.string.profile_logout),
                message = stringResource(R.string.profile_logout_message), confirmText = stringResource(R.string.profile_logout_confirm),
                onConfirm = { ServiceLocator.auth.logout(); confirmLogout = false; onLoggedOut() },
                onDismiss = { confirmLogout = false },
            )
        },
    ) {
        item(key = "identity") {
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = user.displayName, summary = "@" + user.username, onClick = onEdit,
                            startAction = {
                                Surface(
                                    modifier = Modifier.size(52.dp), shape = RoundedCornerShape(16.dp),
                                    color = scheme.container4, contentColor = scheme.labelPrimary,
                                ) {
                                    AvatarImage(url = user.avatarUrl, fallback = { Text(user.displayName.take(1).uppercase(), style = COUITheme.textStyles.headlineXS) })
                                }
                            },
                        )
                    }
                    item { BasicComponent(title = stringResource(R.string.profile_email), summary = user.email) }
                    item { ArrowPreference(title = stringResource(R.string.profile_mail), onClick = onOpenMail) }
                    item { ArrowPreference(title = stringResource(R.string.profile_edit), onClick = onEdit) }
                }
            }
        }
        item(key = "accounts") {
            PreferenceCategory(title = stringResource(R.string.profile_switch_account))
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    if (otherAccounts.isEmpty()) item { BasicComponent(title = stringResource(R.string.profile_no_accounts)) }
                    otherAccounts.forEach { account -> item(key = account.userId) {
                        BasicComponent(
                            title = account.displayName, summary = "@" + account.username, enabled = !switching,
                            onClick = { onSwitchAccount(account) },
                        )
                    } }
                    item { BasicComponent(title = stringResource(R.string.profile_add_account), enabled = !switching, onClick = onAddAccount) }
                }
            }
        }
        item(key = "password") {
            PreferenceCategory(title = stringResource(R.string.profile_change_password))
            TideCard {
                InputView(
                    value = currentPassword, onValueChange = { currentPassword = it }, title = stringResource(R.string.profile_current_password),
                    modifier = Modifier.fillMaxWidth(), enabled = !saving, showPasswordToggle = true,
                )
                InputView(
                    value = newPassword, onValueChange = { newPassword = it }, title = stringResource(R.string.profile_new_password),
                    modifier = Modifier.fillMaxWidth(), enabled = !saving, showPasswordToggle = true,
                )
                TidePrimaryButton(stringResource(R.string.profile_save_password), loading = saving, onClick = ::changePassword)
            }
        }
        error?.let { message -> item { TideErrorBanner(message) } }
        notice?.let { message -> item { TideNoticeBanner(message) } }
        item(key = "service") {
            PreferenceCategory(title = stringResource(R.string.profile_service))
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item { BasicComponent(title = stringResource(R.string.profile_server), summary = ServiceLocator.apiBaseUrl) }
                    item { BasicComponent(title = stringResource(R.string.profile_game), summary = stringResource(R.string.profile_game_summary)) }
                    item { ArrowPreference(title = stringResource(R.string.keepalive_title), onClick = onOpenKeepAlive) }
                    item { BasicComponent(title = stringResource(R.string.profile_logout), onClick = { confirmLogout = true }) }
                }
            }
        }
    }
}
