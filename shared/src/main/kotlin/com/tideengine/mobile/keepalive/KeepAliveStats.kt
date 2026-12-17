package com.tideengine.mobile.keepalive

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.os.PowerManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Cactus RemoteService 独立进程后缀，统计与进程存活检测共用。 */
const val KEEP_ALIVE_REMOTE_PROCESS_SUFFIX = ":cactusRemoteService"

object KeepAliveEventKind {
    const val MAIN_LAUNCH = "main_launch"
    const val REMOTE_LAUNCH = "remote_launch"
    const val WORK = "work"
    const val STOP = "stop"
}

@Serializable
data class KeepAliveEvent(
    val at: Long,
    val kind: String,
    val count: Int = 0,
)

data class KeepAliveSnapshot(
    val mainLaunches: Int,
    val mainLastLaunchAt: Long,
    val remoteLaunches: Int,
    val remoteLastLaunchAt: Long,
    val workCallbacks: Int,
    val lastWorkAt: Long,
    val lastTimes: Int,
    val stopCallbacks: Int,
    val lastStopAt: Long,
    val events: List<KeepAliveEvent>,
    val mainProcessPid: Int?,
    val remoteProcessPid: Int?,
    val localServiceRunning: Boolean,
    val ignoringBatteryOptimizations: Boolean,
    val notificationsEnabled: Boolean,
)

@Serializable
private data class MainStatsFile(
    val mainLaunches: Int = 0,
    val mainLastLaunchAt: Long = 0,
    val workCallbacks: Int = 0,
    val lastWorkAt: Long = 0,
    val lastTimes: Int = 0,
    val stopCallbacks: Int = 0,
    val lastStopAt: Long = 0,
    val events: List<KeepAliveEvent> = emptyList(),
)

@Serializable
private data class RemoteStatsFile(
    val launches: Int = 0,
    val lastLaunchAt: Long = 0,
    val events: List<KeepAliveEvent> = emptyList(),
)

/**
 * App 内保活统计的持久化入口。
 *
 * 主进程（Cactus LocalService 与回调）只写 [MAIN_FILE]，保活独立进程只写
 * [REMOTE_FILE]：SharedPreferences 在 Android 上是按进程缓存的，跨进程读写
 * 不可见，两个进程各写各的文件才能互不覆盖地累计计数。写入先落临时文件再
 * 原子替换，避免读到半截 JSON；统计失败只丢弃本次记录，不影响保活本身。
 */
object KeepAliveStats {
    private const val MAIN_FILE = "keepalive-main.json"
    private const val REMOTE_FILE = "keepalive-remote.json"
    private const val MAX_EVENTS = 40
    private const val MAX_SNAPSHOT_EVENTS = 20
    private const val LOCAL_SERVICE_CLASS = "com.gyf.cactus.service.LocalService"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    fun recordMainLaunch(context: Context) {
        updateMain(context) { data ->
            val now = System.currentTimeMillis()
            data.copy(
                mainLaunches = data.mainLaunches + 1,
                mainLastLaunchAt = now,
                events = appendEvent(data.events, KeepAliveEvent(now, KeepAliveEventKind.MAIN_LAUNCH)),
            )
        }
    }

    fun recordWork(context: Context, times: Int) {
        updateMain(context) { data ->
            val now = System.currentTimeMillis()
            data.copy(
                workCallbacks = data.workCallbacks + 1,
                lastWorkAt = now,
                lastTimes = times,
                events = appendEvent(data.events, KeepAliveEvent(now, KeepAliveEventKind.WORK, times)),
            )
        }
    }

    fun recordStop(context: Context) {
        updateMain(context) { data ->
            val now = System.currentTimeMillis()
            data.copy(
                stopCallbacks = data.stopCallbacks + 1,
                lastStopAt = now,
                events = appendEvent(data.events, KeepAliveEvent(now, KeepAliveEventKind.STOP)),
            )
        }
    }

    fun recordRemoteLaunch(context: Context) {
        runCatching {
            synchronized(lock) {
                val now = System.currentTimeMillis()
                val data = readRemote(context) ?: RemoteStatsFile()
                val updated = data.copy(
                    launches = data.launches + 1,
                    lastLaunchAt = now,
                    events = appendEvent(data.events, KeepAliveEvent(now, KeepAliveEventKind.REMOTE_LAUNCH)),
                )
                writeFile(
                    context,
                    REMOTE_FILE,
                    json.encodeToString(RemoteStatsFile.serializer(), updated),
                )
            }
        }
    }

    fun snapshot(context: Context): KeepAliveSnapshot = synchronized(lock) {
        val main = runCatching { readMain(context) }.getOrNull() ?: MainStatsFile()
        val remote = runCatching { readRemote(context) }.getOrNull() ?: RemoteStatsFile()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val remotePid = runCatching {
            activityManager?.runningAppProcesses
                ?.firstOrNull { it.processName == context.packageName + KEEP_ALIVE_REMOTE_PROCESS_SUFFIX }
                ?.pid
        }.getOrNull()
        @Suppress("DEPRECATION")
        val serviceRunning = runCatching {
            activityManager?.getRunningServices(Int.MAX_VALUE)
                ?.any { it.service.className == LOCAL_SERVICE_CLASS } == true
        }.getOrDefault(false)
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        KeepAliveSnapshot(
            mainLaunches = main.mainLaunches,
            mainLastLaunchAt = main.mainLastLaunchAt,
            remoteLaunches = remote.launches,
            remoteLastLaunchAt = remote.lastLaunchAt,
            workCallbacks = main.workCallbacks,
            lastWorkAt = main.lastWorkAt,
            lastTimes = main.lastTimes,
            stopCallbacks = main.stopCallbacks,
            lastStopAt = main.lastStopAt,
            events = (main.events + remote.events)
                .sortedByDescending { it.at }
                .take(MAX_SNAPSHOT_EVENTS),
            mainProcessPid = android.os.Process.myPid(),
            remoteProcessPid = remotePid,
            localServiceRunning = serviceRunning,
            ignoringBatteryOptimizations = runCatching {
                powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
            }.getOrDefault(false),
            notificationsEnabled = runCatching {
                notificationManager?.areNotificationsEnabled() == true
            }.getOrDefault(false),
        )
    }

    fun reset(context: Context) {
        synchronized(lock) {
            runCatching {
                context.getFileStreamPath(MAIN_FILE)?.delete()
                context.getFileStreamPath(REMOTE_FILE)?.delete()
            }
        }
    }

    private fun updateMain(context: Context, transform: (MainStatsFile) -> MainStatsFile) {
        runCatching {
            synchronized(lock) {
                val data = readMain(context) ?: MainStatsFile()
                writeFile(
                    context,
                    MAIN_FILE,
                    json.encodeToString(MainStatsFile.serializer(), transform(data)),
                )
            }
        }
    }

    private fun appendEvent(events: List<KeepAliveEvent>, event: KeepAliveEvent): List<KeepAliveEvent> =
        (events + event).takeLast(MAX_EVENTS)

    private fun readMain(context: Context): MainStatsFile? = readText(context, MAIN_FILE)?.let { text ->
        runCatching { json.decodeFromString(MainStatsFile.serializer(), text) }.getOrNull()
    }

    private fun readRemote(context: Context): RemoteStatsFile? = readText(context, REMOTE_FILE)?.let { text ->
        runCatching { json.decodeFromString(RemoteStatsFile.serializer(), text) }.getOrNull()
    }

    private fun readText(context: Context, name: String): String? {
        val file = context.getFileStreamPath(name)
        return if (file.isFile) file.readText() else null
    }

    private fun writeFile(context: Context, name: String, text: String) {
        val target = context.getFileStreamPath(name)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "$name.${android.os.Process.myPid()}.tmp")
        temp.writeText(text)
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
