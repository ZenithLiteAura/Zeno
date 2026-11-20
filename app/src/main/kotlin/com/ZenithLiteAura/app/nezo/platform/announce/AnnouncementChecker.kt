package com.ZenithLiteAura.app.nezo.platform.announce

import android.content.Context
import com.ZenithLiteAura.app.nezo.platform.PlatformBridge
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 公告检查器：App 启动后延迟 3 秒拉一次，结果通过 [PlatformBridge.announcementFlow] 推给 UI。
 * 只跑一次（冷启动），失败静默（只记日志，不打扰用户）。
 */
object AnnouncementChecker {

    private const val START_DELAY_MS = 3000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var launched = false

    /** App 启动调用（幂等） */
    fun start(context: Context) {
        if (launched) return
        launched = true

        val appContext = context.applicationContext
        AnnouncementRepo.attach(appContext)

        scope.launch {
            delay(START_DELAY_MS)
            val announcement = runCatching { AnnouncementRepo.fetch() }
                .onFailure { PlatformLog.warn("公告拉取失败：${it.message}") }
                .getOrNull()
            PlatformBridge.publishAnnouncement(announcement)
            if (announcement != null) {
                PlatformLog.info("公告已就绪：${announcement.id}「${announcement.title()}」")
            }
        }
    }

    /** 手动刷新（开发者选项/公告被关闭后重新拉） */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        AnnouncementRepo.attach(appContext)
        scope.launch {
            val announcement = runCatching { AnnouncementRepo.fetch() }
                .onFailure { PlatformLog.warn("公告刷新失败：${it.message}") }
                .getOrNull()
            PlatformBridge.publishAnnouncement(announcement)
        }
    }
}