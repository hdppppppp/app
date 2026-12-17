package com.tideengine.mobile.ui.pages

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tideengine.mobile.keepalive.KeepAliveEvent
import com.tideengine.mobile.keepalive.KeepAliveEventKind
import com.tideengine.mobile.keepalive.KeepAliveStats
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.CouiPage
import com.tideengine.mobile.ui.components.TideConfirmDialog
import com.tideengine.mobile.ui.components.TideGhostButton
import com.tideengine.mobile.ui.components.isWideWindow
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.preference.BasicComponent
import io.github.suqi8.coui.kmp.preference.CardListGroup
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val EVENT_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

/**
 * 保活统计页：把 Cactus 进程启动、保活回调、停止回调与当前进程/服务状态
 * 展示在 App 内，真机测试无需连接电脑看 logcat。页面停留期间每秒刷新一次，
 * 覆盖跨进程写入的保活进程计数。数据仅本机保存，不涉及登录账号与业务信息。
 */
@Composable
fun KeepAliveStatsPage(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(KeepAliveStats.snapshot(context)) }
    var confirmReset by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            snapshot = KeepAliveStats.snapshot(context)
            delay(1000)
        }
    }

    CouiPage(
        title = stringResource(R.string.keepalive_title),
        modifier = modifier,
        onBack = onBack,
        wide = isWideWindow(),
        bottomPadding = bottomPadding,
        overlays = {
            TideConfirmDialog(
                show = confirmReset,
                title = stringResource(R.string.keepalive_reset),
                message = stringResource(R.string.keepalive_reset_message),
                confirmText = stringResource(R.string.keepalive_reset_confirm),
                onConfirm = {
                    KeepAliveStats.reset(context)
                    confirmReset = false
                    snapshot = KeepAliveStats.snapshot(context)
                },
                onDismiss = { confirmReset = false },
            )
        },
    ) {
        item(key = "status") {
            PreferenceCategory(title = stringResource(R.string.keepalive_section_status))
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_main_process),
                            summary = processSummary(snapshot.mainProcessPid),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_remote_process),
                            summary = processSummary(snapshot.remoteProcessPid),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_local_service),
                            summary = stringResource(
                                if (snapshot.localServiceRunning) R.string.keepalive_running else R.string.keepalive_not_running,
                            ),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_battery),
                            summary = stringResource(
                                if (snapshot.ignoringBatteryOptimizations) {
                                    R.string.keepalive_battery_ignored
                                } else {
                                    R.string.keepalive_battery_optimized
                                },
                            ),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_notification),
                            summary = stringResource(
                                if (snapshot.notificationsEnabled) {
                                    R.string.keepalive_notification_enabled
                                } else {
                                    R.string.keepalive_notification_disabled
                                },
                            ),
                        )
                    }
                }
            }
            if (!snapshot.ignoringBatteryOptimizations) {
                TideGhostButton(
                    text = stringResource(R.string.keepalive_request_battery),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:${context.packageName}"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                )
            }
        }
        item(key = "counters") {
            PreferenceCategory(title = stringResource(R.string.keepalive_section_counters))
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_main_launches),
                            summary = snapshot.mainLaunches.toString(),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_main_last_launch),
                            summary = formatEventTime(snapshot.mainLastLaunchAt),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_remote_launches),
                            summary = snapshot.remoteLaunches.toString(),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_remote_last_launch),
                            summary = formatEventTime(snapshot.remoteLastLaunchAt),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_work_callbacks),
                            summary = snapshot.workCallbacks.toString(),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_times),
                            summary = snapshot.lastTimes.toString(),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_last_work),
                            summary = formatEventTime(snapshot.lastWorkAt),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_stop_callbacks),
                            summary = snapshot.stopCallbacks.toString(),
                        )
                    }
                    item {
                        BasicComponent(
                            title = stringResource(R.string.keepalive_last_stop),
                            summary = formatEventTime(snapshot.lastStopAt),
                        )
                    }
                }
            }
        }
        item(key = "events") {
            PreferenceCategory(title = stringResource(R.string.keepalive_section_events))
            Card(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    if (snapshot.events.isEmpty()) {
                        item { BasicComponent(title = stringResource(R.string.keepalive_events_empty)) }
                    }
                    snapshot.events.forEachIndexed { index, event ->
                        item(key = "event_$index") {
                            BasicComponent(
                                title = eventTitle(event),
                                summary = formatEventTime(event.at),
                            )
                        }
                    }
                }
            }
        }
        item(key = "reset") {
            TideGhostButton(
                text = stringResource(R.string.keepalive_reset),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                danger = true,
                onClick = { confirmReset = true },
            )
        }
    }
}

@Composable
private fun processSummary(pid: Int?): String = if (pid == null) {
    stringResource(R.string.keepalive_not_running)
} else {
    stringResource(R.string.keepalive_running_pid, pid)
}

@Composable
private fun eventTitle(event: KeepAliveEvent): String = when (event.kind) {
    KeepAliveEventKind.MAIN_LAUNCH -> stringResource(R.string.keepalive_event_main_launch)
    KeepAliveEventKind.REMOTE_LAUNCH -> stringResource(R.string.keepalive_event_remote_launch)
    KeepAliveEventKind.WORK -> stringResource(R.string.keepalive_event_work, event.count)
    KeepAliveEventKind.STOP -> stringResource(R.string.keepalive_event_stop)
    else -> event.kind
}

private fun formatEventTime(at: Long): String {
    if (at <= 0) return "—"
    return EVENT_TIME_FORMATTER
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(at))
}
