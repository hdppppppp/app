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
import com.tideengine.mobile.api.dto.TaskDto
import com.tideengine.mobile.api.dto.TaskExecutionStatus
import com.tideengine.mobile.api.dto.TaskScheduleType
import com.tideengine.mobile.api.dto.UpdateTaskRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun TasksTab(
    refreshKey: Int,
    onRefresh: () -> Unit,
    onSessionExpired: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    var tasks by remember { mutableStateOf<List<TaskDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<String?>(null) }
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
            tasks = ServiceLocator.tasks.list(pageSize = 50).items
        } catch (throwable: Throwable) {
            handleFailure(throwable)
        } finally {
            loading = false
            refreshing = false
        }
    }

    fun toggle(task: TaskDto) {
        if (busyId != null) return
        busyId = task.id
        notice = null
        scope.launch {
            try {
                ServiceLocator.tasks.setEnabled(task.id, !task.enabled)
                tasks = tasks.map { if (it.id == task.id) it.copy(enabled = !task.enabled) else it }
            } catch (throwable: Throwable) {
                handleFailure(throwable)
            } finally {
                busyId = null
            }
        }
    }

    fun setDryRun(task: TaskDto, dryRun: Boolean) {
        if (busyId != null) return
        busyId = task.id
        error = null
        notice = null
        scope.launch {
            try {
                val updated = ServiceLocator.tasks.update(
                    task.id,
                    UpdateTaskRequest(
                        id = task.id,
                        handlerType = "seven_day_reward",
                        handlerParams = buildJsonObject { put("dryRun", dryRun) },
                    ),
                )
                tasks = tasks.map { if (it.id == task.id) updated else it }
                notice = resources.getString(R.string.tasks_seven_day_dry_run_updated, task.name)
            } catch (throwable: Throwable) {
                handleFailure(throwable)
            } finally {
                busyId = null
            }
        }
    }

    fun run(task: TaskDto) {
        if (busyId != null) return
        busyId = task.id
        notice = null
        scope.launch {
            try {
                val execution = ServiceLocator.tasks.run(task.id)
                notice = when (execution?.status) {
                    TaskExecutionStatus.Succeeded -> resources.getString(R.string.tasks_run_success, task.name)
                    TaskExecutionStatus.Failed -> resources.getString(R.string.tasks_run_failed, task.name, execution?.error ?: resources.getString(R.string.common_no_details))
                    TaskExecutionStatus.Skipped -> resources.getString(R.string.tasks_run_skipped, task.name)
                    else -> resources.getString(R.string.tasks_run_submitted)
                }
            } catch (throwable: Throwable) {
                handleFailure(throwable)
            } finally {
                busyId = null
            }
        }
    }

    CouiPage(
        modifier = modifier, title = stringResource(R.string.nav_tasks), wide = isWideWindow(), bottomPadding = bottomPadding,
        refreshing = refreshing,
        onRefresh = {
            if (!loading && !refreshing) {
                refreshing = true
                onRefresh()
            }
        },
        refreshEnabled = !loading,
    ) {
        if (loading && !refreshing) item { TideLoadingRow(text = stringResource(R.string.tasks_loading)) }
        error?.let { message -> item { TideErrorBanner(message, onRetry = onRefresh) } }
        notice?.let { message -> item { TideNoticeBanner(message) } }
        if (!loading && tasks.isEmpty() && error == null) {
            item { TideEmptyState(stringResource(R.string.tasks_empty)) }
        }
        items(items = tasks, key = { it.id }) { task ->
            TaskRow(
                task,
                busy = busyId != null,
                onToggle = { toggle(task) },
                onRun = { run(task) },
                onDryRunChange = { setDryRun(task, it) },
            )
        }
    }
}

@Composable
private fun TaskRow(
    task: TaskDto,
    busy: Boolean,
    onToggle: () -> Unit,
    onRun: () -> Unit,
    onDryRunChange: (Boolean) -> Unit,
) {
    val dryRun = (task.handlerParams["dryRun"] as? JsonPrimitive)?.booleanOrNull ?: true
    Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        CardListGroup {
            item {
                SwitchPreference(
                    title = task.name, summary = task.description.ifBlank { task.handlerType },
                    checked = task.enabled, onCheckedChange = { onToggle() }, enabled = !busy,
                )
            }
            item {
                BasicComponent(title = stringResource(R.string.tasks_schedule), summary = stringResource(task.scheduleType.labelResource()))
            }
            item { BasicComponent(title = stringResource(R.string.tasks_next_run), summary = formatIsoDate(task.nextRunAt)) }
            item { BasicComponent(title = stringResource(R.string.tasks_last_run), summary = formatIsoDate(task.lastRunAt)) }
            if (task.handlerType == "seven_day_reward") {
                item(key = "dry_run") {
                    SwitchPreference(
                        title = stringResource(R.string.tasks_seven_day_dry_run),
                        summary = stringResource(R.string.tasks_seven_day_dry_run_summary),
                        checked = dryRun,
                        onCheckedChange = onDryRunChange,
                        enabled = !busy,
                    )
                }
            }
            item {
                BasicComponent(title = stringResource(R.string.tasks_run), onClick = onRun, enabled = !busy && task.enabled)
            }
        }
    }
}

private fun TaskScheduleType.labelResource(): Int = when (this) {
    TaskScheduleType.Once -> R.string.schedule_once
    TaskScheduleType.Daily -> R.string.schedule_daily
    TaskScheduleType.Weekly -> R.string.schedule_weekly
    TaskScheduleType.Monthly -> R.string.schedule_monthly
    TaskScheduleType.Interval -> R.string.schedule_interval
}
