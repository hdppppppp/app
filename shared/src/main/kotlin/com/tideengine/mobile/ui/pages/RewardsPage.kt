package com.tideengine.mobile.ui.pages

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.api.dto.RewardDeliveryMode
import com.tideengine.mobile.api.dto.RewardGrantDto
import com.tideengine.mobile.api.dto.RewardGrantStatus
import com.tideengine.mobile.api.dto.RewardNotificationDto
import com.tideengine.mobile.api.dto.RewardNotificationStatus
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.preference.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private const val PAGE_SIZE = 10

/**
 * 站内奖励与邮件通知列表。
 *
 * 奖励由服务端按账号发放，客户端只负责筛选、查看与领取可领取的奖励；列表与
 * 详情使用同一套 DTO，领取后直接以服务端返回结果更新当前行，避免本地猜测状态。
 */
@Composable
fun RewardsPage(
    onBack: () -> Unit,
    onSessionExpired: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var statusFilter by remember { mutableStateOf<RewardGrantStatus?>(null) }
    var rewards by remember { mutableStateOf<List<RewardGrantDto>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var loadMoreLoading by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableStateOf(0) }
    var appliedFilter by remember { mutableStateOf<RewardGrantStatus?>(statusFilter) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun handleFailure(throwable: Throwable) {
        if (throwable is CancellationException) throw throwable
        if (throwable is ApiException && throwable.isUnauthorized) {
            onSessionExpired()
        } else {
            error = errorText(throwable, resources)
        }
    }

    LaunchedEffect(statusFilter, refreshKey) {
        if (appliedFilter != statusFilter) {
            appliedFilter = statusFilter
            rewards = emptyList()
            total = 0
            page = 1
        }
        loading = true
        error = null
        notice = null
        try {
            val result = ServiceLocator.rewards.listMine(page = 1, pageSize = PAGE_SIZE, status = statusFilter)
            rewards = result.items
            total = result.total
            page = result.page.takeIf { it > 0 } ?: 1
        } catch (throwable: Throwable) {
            handleFailure(throwable)
        } finally {
            loading = false
            refreshing = false
        }
    }

    fun loadMore() {
        if (loading || loadMoreLoading || rewards.size >= total) return
        val nextPage = page + 1
        loadMoreLoading = true
        error = null
        scope.launch {
            try {
                val result = ServiceLocator.rewards.listMine(page = nextPage, pageSize = PAGE_SIZE, status = statusFilter)
                val knownIds = rewards.mapTo(mutableSetOf()) { it.id }
                rewards = rewards + result.items.filterNot { it.id in knownIds }
                total = result.total
                page = result.page.takeIf { it > 0 } ?: nextPage
            } catch (throwable: Throwable) {
                handleFailure(throwable)
            } finally {
                loadMoreLoading = false
            }
        }
    }

    fun claim(reward: RewardGrantDto) {
        if (busyId != null) return
        busyId = reward.id
        error = null
        notice = null
        scope.launch {
            try {
                val updated = ServiceLocator.rewards.claim(reward.id)
                rewards = rewards.map { if (it.id == reward.id) updated else it }
                notice = resources.getString(R.string.rewards_claim_success, updated.title)
            } catch (throwable: Throwable) {
                handleFailure(throwable)
                // 领取失败可能意味着奖励已过期或状态已变化，拉取详情修正当前行再展示按钮。
                if (!(throwable is ApiException && throwable.isUnauthorized)) {
                    runCatching { ServiceLocator.rewards.detailMine(reward.id) }
                        .getOrNull()
                        ?.let { updated -> rewards = rewards.map { if (it.id == reward.id) updated else it } }
                }
            } finally {
                busyId = null
            }
        }
    }

    CouiPage(
        modifier = modifier,
        title = stringResource(R.string.rewards_title),
        wide = isWideWindow(),
        onBack = onBack,
        refreshing = refreshing,
        onRefresh = {
            if (!loading && !refreshing) {
                refreshing = true
                refreshKey++
            }
        },
        refreshEnabled = !loading,
    ) {
        item(key = "filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf<RewardGrantStatus?>(null) + RewardGrantStatus.entries
                options.forEach { option ->
                    val selected = statusFilter == option
                    val label = if (selected) "✓ " + rewardStatusLabel(option) else rewardStatusLabel(option)
                    TideGhostButton(
                        text = label,
                        onClick = { if (statusFilter != option) statusFilter = option },
                    )
                }
            }
        }
        if (loading && !refreshing) item { TideLoadingRow(text = stringResource(R.string.rewards_loading)) }
        error?.let { message -> item { TideErrorBanner(message, onRetry = { refreshKey++ }) } }
        notice?.let { message -> item { TideNoticeBanner(message) } }
        if (!loading && rewards.isEmpty() && error == null) {
            item { TideEmptyState(stringResource(R.string.rewards_empty)) }
        }
        items(rewards, key = { it.id }) { reward ->
            RewardCard(
                reward = reward,
                busy = busyId != null,
                claiming = busyId == reward.id,
                onClaim = { claim(reward) },
            )
        }
        if (!loading && rewards.isNotEmpty() && rewards.size < total) {
            item(key = "load_more") {
                TideGhostButton(
                    text = stringResource(R.string.rewards_load_more),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    enabled = !loadMoreLoading,
                    onClick = { loadMore() },
                )
            }
        }
    }
}

@Composable
private fun RewardCard(
    reward: RewardGrantDto,
    busy: Boolean,
    claiming: Boolean,
    onClaim: () -> Unit,
) {
    Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        CardListGroup {
            item {
                BasicComponent(
                    title = reward.title,
                    summary = reward.reason.ifBlank { stringResource(R.string.rewards_no_reason) },
                    endActions = { TideTag(rewardStatusLabel(reward.status)) },
                    bottomAction = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TideTag(rewardDeliveryLabel(reward.deliveryMode))
                            TideTag(formatCents(reward.totalAmountCents))
                        }
                    },
                )
            }
            item {
                BasicComponent(
                    title = stringResource(R.string.rewards_items),
                    summary = reward.items.joinToString(", ") { item ->
                        val name = item.displayName.ifBlank { item.itemType }
                        "$name ${formatCents(item.amountCents)}"
                    }.ifBlank { formatCents(reward.totalAmountCents) },
                )
            }
            reward.expiresAt?.takeIf { it.isNotBlank() }?.let { value ->
                item { BasicComponent(title = stringResource(R.string.rewards_expires_at), summary = formatIsoDate(value)) }
            }
            reward.issuedAt?.takeIf { it.isNotBlank() }?.let { value ->
                item { BasicComponent(title = stringResource(R.string.rewards_issued_at), summary = formatIsoDate(value)) }
            }
            reward.claimedAt?.takeIf { it.isNotBlank() }?.let { value ->
                item { BasicComponent(title = stringResource(R.string.rewards_claimed_at), summary = formatIsoDate(value)) }
            }
            item {
                BasicComponent(
                    title = stringResource(R.string.rewards_notify_email),
                    summary = stringResource(
                        if (reward.notifyEmail) R.string.rewards_notify_enabled else R.string.rewards_notify_disabled,
                    ),
                )
            }
            reward.notification?.let { notification ->
                item {
                    BasicComponent(
                        title = stringResource(R.string.rewards_notification),
                        summary = notificationSummary(notification),
                    )
                }
                notification.lastError?.takeIf { it.isNotBlank() }?.let { message ->
                    item {
                        BasicComponent(
                            title = stringResource(R.string.rewards_notification_error),
                            summary = message,
                        )
                    }
                }
            }
            if (reward.deliveryMode == RewardDeliveryMode.Claimable && reward.status == RewardGrantStatus.Pending) {
                item {
                    TidePrimaryButton(
                        text = stringResource(R.string.rewards_claim),
                        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
                        enabled = !busy,
                        loading = claiming,
                        onClick = onClaim,
                    )
                }
            }
        }
    }
}

@Composable
private fun rewardStatusLabel(status: RewardGrantStatus?): String = stringResource(
    when (status) {
        null -> R.string.rewards_filter_all
        RewardGrantStatus.Pending -> R.string.rewards_filter_pending
        RewardGrantStatus.Issued -> R.string.rewards_filter_issued
        RewardGrantStatus.Claimed -> R.string.rewards_filter_claimed
        RewardGrantStatus.Expired -> R.string.rewards_filter_expired
        RewardGrantStatus.Cancelled -> R.string.rewards_filter_cancelled
        RewardGrantStatus.Failed -> R.string.rewards_filter_failed
    },
)

@Composable
private fun rewardDeliveryLabel(mode: RewardDeliveryMode): String = stringResource(
    when (mode) {
        RewardDeliveryMode.Direct -> R.string.rewards_delivery_direct
        RewardDeliveryMode.Claimable -> R.string.rewards_delivery_claimable
    },
)

@Composable
private fun notificationSummary(notification: RewardNotificationDto): String {
    val status = stringResource(
        when (notification.status) {
            RewardNotificationStatus.Pending -> R.string.rewards_notification_pending
            RewardNotificationStatus.Sending -> R.string.rewards_notification_sending
            RewardNotificationStatus.Sent -> R.string.rewards_notification_sent
            RewardNotificationStatus.Failed -> R.string.rewards_notification_failed
            RewardNotificationStatus.Unknown -> R.string.rewards_notification_unknown
        },
    )
    val parts = mutableListOf(
        status,
        stringResource(R.string.rewards_notification_attempts, notification.attempts),
    )
    notification.sentAt?.takeIf { it.isNotBlank() }?.let { value ->
        parts += stringResource(R.string.rewards_notification_sent_at, formatIsoDate(value))
    }
    return parts.joinToString(" · ")
}

private fun formatCents(cents: Long): String = String.format(Locale.ROOT, "¥%.2f", cents / 100.0)
