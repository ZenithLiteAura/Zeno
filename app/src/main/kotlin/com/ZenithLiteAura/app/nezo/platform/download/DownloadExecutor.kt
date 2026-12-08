package com.ZenithLiteAura.app.nezo.platform.download

import android.content.Context
import com.ZenithLiteAura.app.nezo.platform.Notifier
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 后台下载执行器：在 **已常驻的 `MonitorService` 进程内**串行跑下载队列。
 *
 * 为什么需要它：Android 12+ 不允许后台启动 `dataSync` 前台服务（DownloadService），
 * 但 `MonitorService` 已经是常驻 specialUse 前台服务并持有进程，直接在里面跑下载即可
 * （同一个应用进程，队列/通知/日志都复用现有实现）。
 *
 * - `DownloadService` 仍负责「前台时」的下载（有独立前台服务通知）；
 * - 本执行器负责「后台且 MonitorService 在跑」的场景；
 * - 同一时刻只允许一个执行循环（幂等）；队列空闲后自动退出并撤掉进度通知。
 */
internal object DownloadExecutor {

    private const val IDLE_WAIT_MS = 1200L
    private const val PROGRESS_THROTTLE_MS = 500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var job: Job? = null

    @Volatile
    private var lastNotifyAt = 0L
    private var lastPercent = -1

    fun isRunning(): Boolean = job?.isActive == true

    /** 幂等：队列里有排队任务时，在常驻服务里开始串行执行 */
    fun runPending(context: Context) {
        val app = context.applicationContext
        val queue = runCatching { DownloadQueue.get(app) }.getOrNull() ?: return
        if (!queue.hasPending()) return

        synchronized(this) {
            if (job?.isActive == true) return
            lastNotifyAt = 0L
            lastPercent = -1
            job = scope.launch { execute(app) }
        }
        PlatformLog.info("后台下载执行器启动（常驻服务内，排队 ${queue.queuedCount()} 个）")
    }

    /** 服务销毁/关闭监听时停止执行（排队任务保留，等下次服务起来/回前台继续） */
    fun stop() {
        val current = synchronized(this) { job.also { job = null } }
        if (current != null) {
            runCatching { current.cancel() }
            PlatformLog.info("后台下载执行器已停止")
        }
    }

    private suspend fun execute(app: Context) {
        val queue = runCatching { DownloadQueue.get(app) }.getOrNull()
        if (queue == null) {
            finish(app)
            return
        }

        val observer = scope.launch {
            runCatching {
                queue.tasks.collect { postProgress(app, queue) }
            }
        }

        try {
            while (true) {
                queue.drain()
                if (queue.hasPending()) {
                    delay(120)
                    continue
                }
                delay(IDLE_WAIT_MS)
                if (queue.hasPending()) continue
                break
            }
        } catch (t: Throwable) {
            if (t is CancellationException) {
                PlatformLog.info("后台下载执行器被取消（服务停止）")
            } else {
                PlatformLog.error("后台下载执行异常", t)
            }
        } finally {
            observer.cancel()
            // DownloadService 可能同时在跑（前台场景），别把它的进度通知撤掉
            if (!DownloadService.isRunning()) {
                runCatching { DownloadNotifier.cancelProgress(app) }
            }
            PlatformLog.info("后台下载执行器结束（剩余排队 ${queue.queuedCount()} 个）")
        }
    }

    private fun finish(app: Context) {
        runCatching { DownloadNotifier.cancelProgress(app) }
    }

    /** 进度通知：固定 ID + onChangeOnly 节流（≥500ms 或 ≥2%），与 DownloadService 一致 */
    private fun postProgress(app: Context, queue: DownloadQueue) {
        runCatching {
            val running = queue.runningJob()
            val queued = queue.queuedCount()
            if (running == null && queued == 0) {
                DownloadNotifier.cancelProgress(app)
                return
            }

            val now = System.currentTimeMillis()
            val percent = if (running != null && running.total > 0) running.done * 100 / running.total else -1
            val timeOk = now - lastNotifyAt >= PROGRESS_THROTTLE_MS
            val percentOk = percent >= 0 && lastPercent >= 0 && (percent - lastPercent) >= 2
            if (!timeOk && !percentOk) return

            lastNotifyAt = now
            lastPercent = percent
            val notification = DownloadNotifier.buildProgressNotification(app, running, queued)
            Notifier.safeNotify(app, DownloadNotifier.PROGRESS_NOTIFICATION_ID, notification)
        }
    }
}