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
import com.tideengine.mobile.api.dto.OperationLogDto
import com.tideengine.mobile.api.dto.OperationLogStatus
import kotlinx.coroutines.CancellationException

@Composable
fun LogsTab(refreshKey: Int, onRefresh: () -> Unit, onSessionExpired: () -> Unit, modifier: Modifier = Modifier, bottomPadding: Dp = 0.dp) {
    val resources = LocalResources.current
    var logs by remember { mutableStateOf<List<OperationLogDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(refreshKey) {
        loading = true
        error = null
        try {
            logs = ServiceLocator.logs.list(pageSize = 30).items
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) throw throwable
            if (throwable is ApiException && throwable.isUnauthorized) onSessionExpired() else error = errorText(throwable, resources)
        } finally {
            loading = false
            refreshing = false
        }
    }
    CouiPage(
        modifier = modifier, title = stringResource(R.string.nav_logs), wide = isWideWindow(), bottomPadding = bottomPadding,
        refreshing = refreshing,
        onRefresh = {
            if (!loading && !refreshing) {
                refreshing = true
                onRefresh()
            }
        },
        refreshEnabled = !loading,
    ) {
        if (loading && !refreshing) item { TideLoadingRow(text = stringResource(R.string.logs_loading)) }
        error?.let { message -> item { TideErrorBanner(message, onRetry = onRefresh) } }
        if (!loading && logs.isEmpty() && error == null) item { TideEmptyState(stringResource(R.string.logs_empty)) }
        items(logs, key = { it.id }) { LogRow(it) }
    }
}

@Composable
private fun LogRow(log: OperationLogDto) {
    val scheme = COUITheme.colorScheme
    Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        CardListGroup {
            item {
                BasicComponent(
                    title = log.taskName.ifBlank { log.handlerType },
                    summary = stringResource(R.string.logs_details, log.action, log.nickname ?: "—", formatIsoDate(log.createdAt)),
                    bottomAction = {
                        TideTag(
                            text = stringResource(when (log.status) {
                                OperationLogStatus.Succeeded -> R.string.status_success
                                OperationLogStatus.Failed -> R.string.status_failed
                                OperationLogStatus.Skipped -> R.string.status_skipped
                            }),
                            color = if (log.status == OperationLogStatus.Failed) scheme.error else scheme.labelSecondary,
                            background = if (log.status == OperationLogStatus.Failed) scheme.errorTextBg else scheme.container4,
                        )
                    },
                )
            }
            if (!log.error.isNullOrBlank()) item {
                BasicComponent(title = stringResource(R.string.logs_error), summary = log.error)
            }
            log.durationMs?.let { duration -> item {
                BasicComponent(title = stringResource(R.string.logs_duration), summary = stringResource(R.string.logs_duration_value, duration, log.triggeredBy))
            } }
        }
    }
}
