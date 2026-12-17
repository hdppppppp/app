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
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.api.dto.GameAccountDto
import com.tideengine.mobile.api.dto.GameAccountEntitlementStatus
import com.tideengine.mobile.api.dto.TaskSwitchDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AccountsTab(
    refreshKey: Int,
    onRefresh: () -> Unit,
    onSessionExpired: () -> Unit,
    onOpenManager: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    var accounts by remember { mutableStateOf<List<GameAccountDto>>(emptyList()) }
    var switches by remember { mutableStateOf<List<TaskSwitchDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var pendingRemove by remember { mutableStateOf<String?>(null) }
    var activationAccountId by remember { mutableStateOf<String?>(null) }
    var activationCode by remember { mutableStateOf("") }
    var activationError by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    fun handleFailure(throwable: Throwable) {
        if (throwable is CancellationException) throw throwable
        if (throwable is ApiException && throwable.isUnauthorized) {
            onSessionExpired()
        } else {
            error = errorText(throwable, resources)
        }
    }

    LaunchedEffect(refreshKey) {
        loading = true
        error = null
        notice = null
        try {
            accounts = ServiceLocator.gameAccounts.list()
            switches = ServiceLocator.gameAccounts.listSwitches()
        } catch (throwable: Throwable) {
            handleFailure(throwable)
        } finally {
            loading = false
            refreshing = false
        }
    }

    fun setPrimary(account: GameAccountDto) {
        if (busyKey != null) return
        busyKey = account.id
        scope.launch {
            try {
                ServiceLocator.gameAccounts.setPrimary(account.id)
                accounts = ServiceLocator.gameAccounts.list()
                notice = resources.getString(R.string.accounts_primary_success, account.nickname)
            } catch (throwable: Throwable) {
                handleFailure(throwable)
            } finally {
                busyKey = null
            }
        }
    }

    fun remove(account: GameAccountDto) {
        if (busyKey != null) return
        busyKey = account.id
        scope.launch {
            try {
                ServiceLocator.gameAccounts.remove(account.id)
                accounts = accounts.filterNot { it.id == account.id }
                switches = switches.filterNot { it.gameAccountId == account.id }
                pendingRemove = null
                notice = resources.getString(R.string.accounts_unbind_success, account.nickname)
            } catch (throwable: Throwable) {
                handleFailure(throwable)
            } finally {
                busyKey = null
            }
        }
    }

    fun redeem(account: GameAccountDto) {
        if (busyKey != null) return
        val code = activationCode.trim()
        if (code.length !in 20..80) {
            activationError = resources.getString(R.string.accounts_activation_invalid)
            return
        }
        busyKey = "activation:${account.id}"
        activationError = null
        notice = null
        scope.launch {
            try {
                val result = ServiceLocator.gameAccounts.redeem(account.id, code)
                accounts = accounts.map {
                    if (it.id == account.id) it.copy(entitlement = result.entitlement) else it
                }
                activationAccountId = null
                activationCode = ""
                notice = resources.getString(R.string.accounts_activation_success, account.nickname)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                if (throwable is ApiException && throwable.isUnauthorized) {
                    activationAccountId = null
                    onSessionExpired()
                } else {
                    activationError = errorText(throwable, resources)
                }
            } finally {
                busyKey = null
            }
        }
    }

    fun toggleSwitch(account: GameAccountDto, item: TaskSwitchDto) {
        if (busyKey != null) return
        val key = "${account.id}:${item.handlerType}"
        busyKey = key
        scope.launch {
            try {
                val updated = if (item.enabled) {
                    ServiceLocator.gameAccounts.disableSwitch(account.id, item.handlerType)
                } else {
                    ServiceLocator.gameAccounts.enableSwitch(account.id, item.handlerType)
                }
                switches = switches.map {
                    if (it.gameAccountId == account.id && it.handlerType == item.handlerType) updated else it
                }
            } catch (throwable: Throwable) {
                handleFailure(throwable)
            } finally {
                busyKey = null
            }
        }
    }

    val switchesByAccount = switches.groupBy { it.gameAccountId }

    CouiPage(
        modifier = modifier, title = stringResource(R.string.nav_accounts), wide = isWideWindow(), bottomPadding = bottomPadding,
        refreshing = refreshing,
        onRefresh = {
            if (!loading && !refreshing) {
                refreshing = true
                onRefresh()
            }
        },
        refreshEnabled = !loading,
        overlays = {
            val account = accounts.find { it.id == pendingRemove }
            TideConfirmDialog(
                show = account != null, title = stringResource(R.string.accounts_unbind),
                message = stringResource(R.string.accounts_unbind_message, account?.nickname.orEmpty()),
                confirmText = stringResource(R.string.accounts_unbind), busy = busyKey != null,
                onConfirm = { account?.let { remove(it) } }, onDismiss = { pendingRemove = null },
            )
            val activationAccount = accounts.find { it.id == activationAccountId }
            TideInputDialog(
                show = activationAccount != null,
                title = stringResource(
                    if (activationAccount?.entitlement?.status == GameAccountEntitlementStatus.Active) {
                        R.string.accounts_activation_renew
                    } else {
                        R.string.accounts_activation_title
                    },
                ),
                message = stringResource(R.string.accounts_activation_message),
                inputTitle = stringResource(R.string.accounts_activation_code),
                value = activationCode, onValueChange = { activationCode = it },
                confirmText = stringResource(R.string.accounts_activation_confirm),
                onConfirm = { activationAccount?.let { redeem(it) } },
                onDismiss = {
                    activationAccountId = null
                    activationCode = ""
                    activationError = null
                },
                busy = activationAccount != null && busyKey == "activation:${activationAccount.id}",
                error = activationError,
            )
        },
    ) {
        if (loading && !refreshing) item { TideLoadingRow(text = stringResource(R.string.accounts_loading)) }
        error?.let { message -> item { TideErrorBanner(message, onRetry = onRefresh) } }
        notice?.let { message -> item { TideNoticeBanner(message) } }
        if (!loading && accounts.isEmpty() && error == null) item { TideEmptyState(stringResource(R.string.accounts_empty)) }
        items(accounts, key = { it.id }) { account ->
            AccountCard(
                account, switchesByAccount[account.id].orEmpty(), busy = busyKey != null,
                onSetPrimary = { setPrimary(account) }, onAskRemove = { pendingRemove = account.id },
                onToggleSwitch = { toggleSwitch(account, it) }, onOpenManager = { onOpenManager(account.id) },
                onAskActivate = {
                    if (busyKey == null) {
                        activationAccountId = account.id
                        activationCode = ""
                        activationError = null
                    }
                },
            )
        }
    }
}

@Composable
private fun AccountCard(
    account: GameAccountDto,
    switches: List<TaskSwitchDto>,
    busy: Boolean,
    onSetPrimary: () -> Unit,
    onAskRemove: () -> Unit,
    onToggleSwitch: (TaskSwitchDto) -> Unit,
    onOpenManager: () -> Unit,
    onAskActivate: () -> Unit,
) {
    val entitlementStatus = account.entitlement?.status
    val entitlementSummary = when (entitlementStatus) {
        GameAccountEntitlementStatus.Active -> account.entitlement?.expiresAt?.let {
            stringResource(R.string.accounts_entitlement_active_until, formatIsoDate(it))
        } ?: stringResource(R.string.accounts_entitlement_active)
        GameAccountEntitlementStatus.Expired -> account.entitlement?.expiresAt?.let {
            stringResource(R.string.accounts_entitlement_expired_at, formatIsoDate(it))
        } ?: stringResource(R.string.accounts_entitlement_expired)
        GameAccountEntitlementStatus.Inactive, null -> stringResource(R.string.accounts_entitlement_inactive)
    }
    PreferenceCategory(title = account.nickname)
    Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        CardListGroup {
            item {
                BasicComponent(
                    title = account.nickname, summary = account.serverName,
                    endActions = { if (account.isPrimary) TideTag(stringResource(R.string.accounts_primary)) },
                )
            }
            item { BasicComponent(title = stringResource(R.string.accounts_role_id), summary = account.roleId) }
            item { BasicComponent(title = stringResource(R.string.accounts_bound_at), summary = formatIsoDate(account.boundAt)) }
            item { BasicComponent(title = stringResource(R.string.accounts_entitlement), summary = entitlementSummary) }
            item {
                BasicComponent(
                    title = stringResource(
                        if (entitlementStatus == GameAccountEntitlementStatus.Active) {
                            R.string.accounts_activation_renew
                        } else {
                            R.string.accounts_activation_title
                        },
                    ),
                    enabled = !busy, onClick = onAskActivate,
                )
            }
            item { ArrowPreference(title = stringResource(R.string.accounts_open_game), enabled = !busy, onClick = onOpenManager) }
            if (!account.isPrimary) item {
                BasicComponent(title = stringResource(R.string.accounts_set_primary), enabled = !busy, onClick = onSetPrimary)
            }
            item { BasicComponent(title = stringResource(R.string.accounts_unbind), enabled = !busy, onClick = onAskRemove) }
        }
    }
    if (switches.isNotEmpty()) {
        PreferenceCategory(title = stringResource(R.string.accounts_switches))
        Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            CardListGroup {
                switches.forEach { taskSwitch -> item(key = taskSwitch.handlerType) {
                    SwitchPreference(
                        title = taskSwitch.label,
                        summary = if (taskSwitch.enabled) stringResource(R.string.accounts_next_run, formatIsoDate(taskSwitch.nextRunAt))
                            else taskSwitch.description.ifBlank { stringResource(R.string.common_disabled) },
                        checked = taskSwitch.enabled, onCheckedChange = { onToggleSwitch(taskSwitch) }, enabled = !busy,
                    )
                } }
            }
        }
    }
}
