package com.tideengine.mobile

import android.app.ActivityManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Process
import com.gyf.cactus.Cactus
import com.taotao.music.update.HotUpdate
import com.taotao.music.update.HotUpdateSession
import com.tideengine.mobile.connect.MulticastNetworkLock
import com.tideengine.mobile.connect.ServerConnectManager
import com.tideengine.mobile.connect.SharedPreferencesServerAddressStore
import com.tideengine.mobile.keepalive.KEEP_ALIVE_REMOTE_PROCESS_SUFFIX
import com.tideengine.mobile.keepalive.KeepAliveStats
import com.tideengine.mobile.shared.R as SharedR
import kotlinx.coroutines.launch

class TideApplication : Application() {

    lateinit var hotUpdate: HotUpdateSession
        private set

    lateinit var serverConnect: ServerConnectManager
        private set

    /** 本次启动生效的热修复补丁版本，0 表示没有。 */
    var activePatchVersion: Int = 0
        private set

    override fun onCreate() {
        super.onCreate()
        // Cactus 的 RemoteService 运行在 :cactusRemoteService 独立进程，同进程会再次
        // 执行 Application.onCreate；热更新、服务发现与引导只属于主进程，必须在
        // 这里提前返回，否则保活进程会重复初始化并抢占同一份状态与存储。
        // 保活进程只记一次启动统计，供 App 内「保活统计」页判断它被系统重启过几次。
        val processName = currentProcessName()
        if (processName != packageName) {
            if (processName == packageName + KEEP_ALIVE_REMOTE_PROCESS_SUFFIX) {
                KeepAliveStats.recordRemoteLaunch(this)
            }
            return
        }
        KeepAliveStats.recordMainLaunch(this)
        // UA 供服务端登录会话解析「登录设备」：潮汐引擎 App <版本> · Android。
        // 形态为「APP 前缀 + 机型 + 系统」：TideEngine-APP/<版本> (<机型>; Android <版本>)
        val userAgent = "TideEngine-APP/${BuildConfig.VERSION_NAME}" +
            " (${android.os.Build.MODEL}; Android ${android.os.Build.VERSION.RELEASE})"
        MobileBootstrap.install(this, BuildConfig.API_BASE_URL, userAgent)
        // 热更新接入（上游 README 的三步纪律）：
        // ① 尽早加载已安装补丁，晚于第一次业务调用就白打了；
        // ② 创建管理器并把 ① 的返回值传给 initialPatchVersion，避免启动时
        //    已加载的补丁被误判成「有新补丁」再下载一遍；
        // ③ 启动后立即检查一次更新，静默失败不打扰用户。热更新服务器与业务 API
        //    相互独立，检查不等待局域网服务发现完成，否则离线或探测失败会拖住更新。
        activePatchVersion = HotUpdate.installPatches(this)
        hotUpdate = HotUpdate.create(this, TideUpdateHost(this), initialPatchVersion = activePatchVersion)
        // 地址与发现模式共用一份 SharedPreferences 实现（同一实例同时满足
        // ServerAddressStore 与 DiscoveryModeStore 两个窄接口）
        val serverAddressStore = SharedPreferencesServerAddressStore(this)
        serverConnect = ServerConnectManager(
            defaultBaseUrl = BuildConfig.API_BASE_URL,
            store = serverAddressStore,
            modeStore = serverAddressStore,
            networkLock = MulticastNetworkLock(this),
            onReady = {},
        )
        serverConnect.start()
        hotUpdate.launchCheck()
        startKeepAlive()
    }

    private fun currentProcessName(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            activityManager.runningAppProcesses
                ?.firstOrNull { it.pid == Process.myPid() }
                ?.processName
        }
    }

    /**
     * Cactus 保活测试接入：双进程前台服务 + 无声音乐 + 一像素。
     * 关闭隐藏通知（Android 8+ 删除渠道后重启会触发 invalid channel 崩溃）和
     * WorkManager（Cactus 内部 15 秒周期低于系统 15 分钟下限，必然注册失败），
     * 通知保持可见，便于真机观察保活与回调次数。
     */
    private fun startKeepAlive() {
        Cactus.instance.apply {
            isDebug(true)
            setChannelId("tide_keepalive")
            setChannelName("后台保活")
            setTitle("潮汐引擎后台运行中")
            setContent("Cactus 保活测试运行中")

            // 系统按透明度生成通知图标，带底色的桌面图标会变成实心色块。
            setSmallIcon(SharedR.drawable.ic_tide_logo)
            hideNotification(false)
            hideNotificationAfterO(false)
            setWorkerEnabled(false)
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                setPendingIntent(
                    PendingIntent.getActivity(
                        this@TideApplication,
                        0,
                        launchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
        }.addCallback(
            stop = { KeepAliveStats.recordStop(this@TideApplication) },
            work = { times -> KeepAliveStats.recordWork(this@TideApplication, times) },
        ).register(this@TideApplication)
    }
}

/**
 * HotUpdateSession 的界面动作扩展：check / download / retry 是 suspend 函数，
 * UI 回调（onClick / onXxx lambda）不是协程上下文。Session 的 scope 是 private，
 * 这里自建主线程作用域 launch —— 与模块内部默认作用域（Main.immediate）一致，
 * UpdateManager 内部的互斥锁保证同一时刻只有一次检查/下载，不会因多次 launch 重复执行。
 */
fun HotUpdateSession.launchDownload() = launchUiAction { updateManager.download() }

fun HotUpdateSession.launchRetry() = launchUiAction { updateManager.retry() }

private fun HotUpdateSession.launchUiAction(block: suspend () -> Unit) {
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch { block() }
}
