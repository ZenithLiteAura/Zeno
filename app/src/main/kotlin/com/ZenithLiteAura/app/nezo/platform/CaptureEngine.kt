package com.ZenithLiteAura.app.nezo.platform

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.content.Context
import com.ZenithLiteAura.app.nezo.data.ClipRepo
import com.ZenithLiteAura.app.nezo.platform.download.AutoDownloadHook
import com.clipnest.core.CaptureResult

/**
 * 采集引擎：所有收录通路（应用内监听 / 分享 / 悬浮球 / 通知按钮）最终都走这里。
 * 命中即落库（ClipRepo.captureText），并根据「收录提示」设置决定是否发系统通知。
 */
object CaptureEngine {

    /**
     * 收录一段文本。
     * @return null = 没命中任何规则（不打扰用户）；非 null = 命中，item 为落库后的条目
     */
    fun capture(context: Context, text: String?, source: String = "clipboard"): CaptureResult? {
        if (text.isNullOrBlank()) return null

        // 禁止把自家日志文本当成剪贴板内容收录（日志行 / 历史记录头 / nezo-log- 文件名样式）
        if (OwnLogFilter.isOwnLogText(text)) {
            PlatformLog.info("忽略日志文本（source=$source）：不当作可收录内容")
            return null
        }

        val result = runCatching { ClipRepo.captureText(text, source) }
            .onFailure { PlatformLog.error("采集失败（$source）", it) }
            .getOrNull() ?: return null

        val item = result.item ?: return result
        PlatformLog.info("收录成功[$source] ${item.platformName} ${item.author} ${item.url}")

        // 前台时 UI 自己会提示（Snackbar/卡片高亮），**前台一律不弹黑色悬浮卡片**。
        // AppVisibility 靠 Activity 计数，个别 ROM（HyperOS）可能滞后，再用 ActivityManager importance 复核一次。
        val settings = runCatching { ClipRepo.settings.value }.getOrNull()
        if (!isAppForeground(context)) {
            val toastResult = runCatching { CaptureToast.show(context.applicationContext, item) }
                .onFailure { PlatformLog.warn("收录悬浮提示失败：${it.message}") }
                .getOrDefault(CaptureToast.Result.NO_PERMISSION)

            // SHOWN = 已弹卡片；THROTTLED = 刚弹过/同文案重复（同样不再发通知，避免「点哪都闪」）
            if (toastResult == CaptureToast.Result.NO_PERMISSION && settings?.notify == true) {
                runCatching { Notifier.notifyCaptured(context, item) }
                    .onFailure { PlatformLog.warn("收录通知失败：${it.message}") }
            }
        }

        // 自动下载钩子：抖音作品按 settings.autoDownload 异步解析并入队。
        // 钩子内部自己收敛所有异常，且永远先入队（后台不起前台服务），绝不影响采集主流程。
        runCatching { AutoDownloadHook.onCaptured(context.applicationContext, item) }
            .onFailure { PlatformLog.warn("自动下载钩子调用失败：${it.message}") }

        return result
    }

    /**
     * App 是否在前台（严格版）：进程内 `AppVisibility` 计数 + `ActivityManager` importance 双重判断。
     * 任一判为前台就不弹悬浮卡片（前台已有 Snackbar 提示）。
     */
    private fun isAppForeground(context: Context): Boolean {
        if (AppVisibility.isForeground) return true
        return runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching false
            val processName = context.applicationInfo?.processName ?: context.packageName
            am.runningAppProcesses?.any {
                it.processName == processName && it.importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            } == true
        }.getOrDefault(false)
    }
    /** 直接读剪贴板再收录（悬浮球 / 通知按钮用） */
    fun captureClipboard(context: Context, source: String = "clipboard"): CaptureResult? =
        capture(context, ClipboardIo.readText(context), source)
}