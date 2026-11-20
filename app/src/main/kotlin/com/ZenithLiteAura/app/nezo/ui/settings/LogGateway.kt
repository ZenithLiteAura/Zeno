package com.ZenithLiteAura.app.nezo.ui.settings

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.ZenithLiteAura.app.nezo.platform.diag.LogCollector
import com.ZenithLiteAura.app.nezo.platform.diag.LogEntry
import kotlinx.coroutines.flow.StateFlow

/** UI 侧日志行 = host-shell 的 [LogEntry]（字段一一对应）。 */
typealias LogLine = LogEntry

/**
 * 日志与诊断桥：直连 `platform.diag.LogCollector`。
 * 采集、过滤、导出都在平台层，UI 只读 [entriesFlow] 并调用 start/stop/clear/export。
 */
object LogGateway {

    val available: Boolean get() = true

    val entriesFlow: StateFlow<List<LogEntry>> get() = LogCollector.entriesFlow

    fun start(context: Context, minLevel: String, channel: String) {
        LogCollector.start(context, minLevel, channel)
    }

    fun stop() {
        LogCollector.stop()
    }

    fun clear() {
        LogCollector.clear()
    }

    fun exportLines(): List<String> = LogCollector.exportLines()

    fun exportTo(context: Context, uri: Uri): Boolean = LogCollector.exportTo(context, uri)

    /** 只切换「显示/采集过滤级别」，不重启采集。 */
    fun setMinLevel(level: String) {
        LogCollector.setMinLevel(level)
    }

    /** 采集是否在跑（进入页面时据此显示「开始采集」还是「停止」）。 */
    fun isRunning(): Boolean = LogCollector.isRunning()

    /** 恢复上次会话落盘的日志（进入页面时调用一次）。 */
    fun loadPersisted(context: Context) {
        LogCollector.loadPersisted(context)
    }

    // ── 历史记录（直连 LogCollector.histories / deleteHistory / readHistory） ──

    fun histories(context: Context): List<LogHistoryItem> =
        LogCollector.histories(context).map {
            LogHistoryItem(id = it.id, name = it.name, timeMs = it.timeMs, lines = it.lines)
        }

    fun deleteHistory(context: Context, id: String): Boolean = LogCollector.deleteHistory(context, id)

    fun readHistory(context: Context, id: String): List<String> = LogCollector.readHistory(context, id)
}

/** 一次历史会话（name 形如「11-19 13:05 · 系统 · 320 条」）。 */
data class LogHistoryItem(
    val id: String,
    val name: String,
    val timeMs: Long,
    val lines: Int,
)

/** 组合期读取实时日志。 */
@Composable
fun rememberLogLines(): List<LogLine> {
    val entries by LogGateway.entriesFlow.collectAsState()
    return entries
}