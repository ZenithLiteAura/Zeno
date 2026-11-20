package com.ZenithLiteAura.app.nezo.platform.diag

import android.content.Context
import android.net.Uri
import com.ZenithLiteAura.app.nezo.data.ClipRepo
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import com.ZenithLiteAura.app.nezo.platform.shizuku.ShizukuShell
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** 一条日志（app = 我们自己的 nezo.log；system = logcat） */
data class LogEntry(
    val timeMs: Long,
    val level: String,     // DEBUG / INFO / WARN / ERROR
    val channel: String,   // app | system
    val message: String,
)

/** 一次采集的历史记录（stop 时落盘） */
data class LogHistory(
    val id: String,
    val name: String,
    val timeMs: Long,
    val lines: Int,
    val file: File,
)

/**
 * 日志收集器（给设置页「日志与诊断」用）。
 *
 * 采集规则：
 * 1. **只收「点开始之后」的新日志**：`start()` 先 `clear()`；app 渠道 offset = 当前 `nezo.log` 长度；
 *    system 渠道先用 Shizuku 数出当前 logcat 末尾行数作为基线，再流式读取并跳过基线（不回放历史）；
 * 2. **状态持久化**：`start/stop/setMinLevel` 写 SharedPreferences(`nezo_diag`)，App 重启时 [loadPersisted] 恢复；
 * 3. **级别只做显示过滤**：内部全量保留最近 2000 条，`minLevel` 只影响 [entriesFlow]/[exportLines]；
 * 4. 默认 `minLevel = DEBUG`；
 * 5. **system 渠道走 Shizuku**：普通应用没有 `READ_LOGS`，只有 Shizuku（已授权）起 shell 进程才能读 logcat；
 *    没有 Shizuku 时提示「需要 Shizuku / root 才能读系统日志」；
 * 6. `stop()` 时把本次采集落盘到 `files/nezo/logs/history-<时间戳>.txt`，可用 [histories]/[readHistory]/[deleteHistory] 管理。
 *
 * 所有起点计算、文件/进程 IO、轮询都在后台单线程 executor 里，`start/stop` 立即返回。
 */
object LogCollector {

    private const val MAX_ENTRIES = 2000
    private const val POLL_INTERVAL_MS = 1000L
    private const val LOG_READ_LIMIT_BYTES = 512 * 1024
    private const val LOGCAT_TIMEOUT_MS = 3000L

    /** 日志文件超过这个大小：本轮直接从末尾开始（不读历史、不回放） */
    private const val APP_MAX_TAIL_BYTES = 2L * 1024 * 1024

    const val CHANNEL_APP = "app"
    const val CHANNEL_SYSTEM = "system"

    private const val PREFS_NAME = "nezo_diag"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LEVEL = "level"
    private const val KEY_CHANNEL = "channel"

    private const val HISTORY_DIR_NAME = "logs"
    private const val HISTORY_PREFIX = "history-"
    private const val HISTORY_SUFFIX = ".txt"
    /** 历史文件最多保留份数（用户要求至少 10 条，调大到 50） */
    private const val MAX_HISTORY = 50

    /** 单份历史文件最大 2MB（不按 512KB 截断；超过才丢弃最旧的行） */
    private const val HISTORY_MAX_BYTES = 2L * 1024 * 1024

    private val LEVEL_RANK = mapOf(
        "DEBUG" to 0,
        "INFO" to 1,
        "WARN" to 2,
        "ERROR" to 3,
    )

    private val lock = Any()

    /** 全量缓存（新的在尾部，最多 [MAX_ENTRIES] 条） */
    private val buffer = ArrayList<LogEntry>()

    /** 历史落盘专用缓存：不受显示上限影响，累计到 2MB 才丢最旧 */
    private val historyBuffer = ArrayList<LogEntry>()
    private var historyBytes = 0L

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())

    /** 按当前显示级别过滤后的实时列表 */
    val entriesFlow: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    @Volatile
    private var running = false

    /** 后台单线程：起点计算 + 轮询/流式读取全在这里跑，保证 start/stop 不阻塞主线程 */
    private var ioExecutor: ExecutorService? = null

    /** 仅显示过滤（0=DEBUG 全量） */
    @Volatile
    private var minRank = 0
    private var activeChannel = CHANNEL_APP

    @Volatile
    private var contextRef: Context? = null

    private var appFile: File? = null
    private var appOffset = 0L
    private var appLeftover = ""

    private var systemProcess: Process? = null
    private var systemUnavailableLogged = false

    private val appTimeRegex = Regex("""^\[(\d{2})-(\d{2}) (\d{2}):(\d{2}):(\d{2})\.(\d{3})]\s+\[([A-Z])]\s?(.*)$""")
    private val logcatRegex = Regex("""^(\d{2})-(\d{2})\s+(\d{2}):(\d{2}):(\d{2})\.(\d{3})\s+\d+\s+\d+\s+([VDIWEF])\s+([^:]+?)\s*:\s?(.*)$""")

    // ── 对外 API ──────────────────────────────────────────────────────────

    /** 开始收集（先清空、从「现在」开始）。`minLevel` 只影响显示 */
    @Synchronized
    fun start(context: Context, minLevel: String = "DEBUG", channel: String = CHANNEL_APP) {
        stopInternal(clearEntries = true)

        // 主线程只做「内存 + prefs」级别的轻量操作，绝不在这里碰文件内容 / logcat
        val appContext = context.applicationContext
        contextRef = appContext
        minRank = parseLevel(minLevel)?.let { LEVEL_RANK.getValue(it) } ?: 0
        activeChannel = if (channel.equals(CHANNEL_SYSTEM, ignoreCase = true)) CHANNEL_SYSTEM else CHANNEL_APP
        appFile = runCatching { ClipRepo.logFile }.getOrElse {
            runCatching { File(appContext.filesDir, "nezo/nezo.log") }.getOrNull()
        }
        appOffset = 0L
        appLeftover = ""
        systemUnavailableLogged = false

        running = true
        clear()          // 内存操作，UI 立刻看到空白列表
        clearHistory()   // 本次采集的历史从 0 开始
        persist(enabled = true)

        // 起点计算（app 文件长度 / logcat 基线与流式读取）全部放后台线程
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "NezoLogCollector").apply { isDaemon = true }
        }
        ioExecutor = executor
        executor.execute { workerLoop() }

        PlatformLog.info("日志收集开始：channel=$activeChannel minLevel=${levelOfRank(minRank)}（后台初始化，级别仅显示过滤）")
    }

    /** 停止收集、落盘历史并持久化 enabled=false */
    @Synchronized
    fun stop() {
        val snapshot = synchronized(lock) { ArrayList(historyBuffer) }
        stopInternal(clearEntries = false)
        persist(enabled = false)

        val context = contextRef
        // 同步落盘（单份最多 2MB，几十毫秒级）：保证 stop 之后 histories() 立刻能列出
        if (snapshot.isNotEmpty() && context != null) {
            runCatching { saveHistory(context, snapshot) }
        }
        PlatformLog.info("日志收集已停止（本次 ${snapshot.size} 条${if (snapshot.isNotEmpty()) "，已保存历史" else ""}）")
    }

    @Synchronized
    private fun stopInternal(clearEntries: Boolean) {
        val proc = systemProcess
        systemProcess = null
        running = false
        runCatching { ioExecutor?.shutdownNow() }   // 中断轮询/流式读取
        ioExecutor = null
        runCatching { proc?.destroy() }
        if (clearEntries) clear()
    }

    /** 仅改显示过滤级别，**不重启采集**（内部仍全量采集） */
    fun setMinLevel(level: String) {
        val rank = parseLevel(level)?.let { LEVEL_RANK.getValue(it) } ?: 0
        if (rank == minRank) return
        minRank = rank
        publishFiltered()
        persist()
        PlatformLog.info("日志显示级别切换为 ${levelOfRank(rank)}（采集未中断）")
    }

    fun isRunning(): Boolean = running

    /** App 启动时调用：上次是「采集中」就自动恢复 */
    @Synchronized
    fun loadPersisted(context: Context) {
        val appContext = context.applicationContext
        val prefs = runCatching {
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return
        if (!prefs.getBoolean(KEY_ENABLED, false)) return

        val level = prefs.getString(KEY_LEVEL, "DEBUG").orEmpty().ifBlank { "DEBUG" }
        val channel = prefs.getString(KEY_CHANNEL, CHANNEL_APP).orEmpty().ifBlank { CHANNEL_APP }
        PlatformLog.info("恢复上次的日志采集（level=$level channel=$channel）")
        start(appContext, level, channel)
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    /** 按当前过滤导出成文本行（给 UI 预览/分享用） */
    fun exportLines(): List<String> = _entries.value.map { entry ->
        "[${formatTime(entry.timeMs)}] [${entry.level}] [${entry.channel}] ${entry.message}"
    }

    /** 写到 SAF 选中的 uri（纯文本 UTF-8）；成功返回 true */
    fun exportTo(context: Context, uri: Uri): Boolean {
        val lines = exportLines()
        return runCatching {
            context.contentResolver.openOutputStream(uri, "w")?.use { stream ->
                stream.write((lines.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: return false
            true
        }.onFailure {
            PlatformLog.warn("导出日志失败：${it.message}")
        }.getOrDefault(false)
    }

    // ── 历史记录 ──────────────────────────────────────────────────────────

    fun histories(context: Context): List<LogHistory> {
        val dir = historyDir(context)
        // 宽容列出 logs 目录下所有 .txt（兼容旧命名，也不区分渠道），避免「只看到 2 条」
        val files = runCatching {
            dir.listFiles { file -> file.isFile && file.length() > 0L && file.name.endsWith(HISTORY_SUFFIX) }
        }.getOrNull() ?: return emptyList()

        return files
            .sortedByDescending { it.lastModified() }
            .map { file ->
                LogHistory(
                    id = file.name,
                    name = formatHistoryName(file.lastModified()),
                    timeMs = file.lastModified(),
                    lines = readHistoryLineCount(file),
                    file = file,
                )
            }
    }

    fun deleteHistory(context: Context, id: String): Boolean {
        val file = resolveHistory(context, id) ?: return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    fun readHistory(context: Context, id: String): List<String> {
        val file = resolveHistory(context, id) ?: return emptyList()
        return runCatching { file.readLines() }.getOrDefault(emptyList())
    }

    private fun resolveHistory(context: Context, id: String): File? {
        if (id.isBlank() || id.contains('/') || id.contains('\\') || id.contains("..")) return null
        val name = if (id.endsWith(HISTORY_SUFFIX)) id else id + HISTORY_SUFFIX
        val file = File(historyDir(context), name)
        return file.takeIf { it.isFile }
    }

    private fun readHistoryLineCount(file: File): Int {
        val count = runCatching {
            file.useLines { lines ->
                lines.take(6).firstOrNull { it.startsWith("# 条数:") }
            }
        }.getOrNull()
        return count?.removePrefix("# 条数:")?.trim()?.toIntOrNull()
            ?: runCatching { file.readLines().count { !it.startsWith("#") } }.getOrDefault(0)
    }

    private fun formatHistoryName(timeMs: Long): String = runCatching {
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(timeMs))
    }.getOrDefault("记录")

    private fun historyDir(context: Context): File {
        val dir = File(context.filesDir, "nezo/$HISTORY_DIR_NAME")
        runCatching { dir.mkdirs() }
        return dir
    }

    /** stop() 时落盘：头部写时间范围/条数/渠道，正文是日志行 */
    private fun saveHistory(context: Context, entries: List<LogEntry>) {
        runCatching {
            val dir = historyDir(context)
            val endTime = entries.lastOrNull()?.timeMs ?: System.currentTimeMillis()
            val startTime = entries.firstOrNull()?.timeMs ?: endTime
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(endTime))
            val file = File(dir, "$HISTORY_PREFIX$stamp$HISTORY_SUFFIX")

            file.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.appendLine("# Nezo 日志采集记录")
                writer.appendLine("# 渠道: $activeChannel")
                writer.appendLine("# 条数: ${entries.size}")
                writer.appendLine("# 时间范围: ${formatTime(startTime)} ~ ${formatTime(endTime)}")
                writer.appendLine()
                var written = 0L
                for (entry in entries) {
                    val line = "[${formatTime(entry.timeMs)}] [${entry.level}] [${entry.channel}] ${entry.message}"
                    written += line.length + 1
                    if (written > HISTORY_MAX_BYTES) {
                        writer.appendLine("# （已达 2MB 上限，后续行省略）")
                        break
                    }
                    writer.appendLine(line)
                }
            }

            pruneHistory(dir)
            PlatformLog.info("日志历史已保存：${file.name}（${entries.size} 条）")
        }.onFailure { PlatformLog.warn("保存日志历史失败：${it.message}") }
    }

    private fun pruneHistory(dir: File) {
        val files = runCatching { dir.listFiles { f -> f.isFile && f.name.startsWith(HISTORY_PREFIX) } }
            .getOrNull() ?: return
        if (files.size <= MAX_HISTORY) return
        files.sortedByDescending { it.lastModified() }.drop(MAX_HISTORY).forEach { runCatching { it.delete() } }
    }

    // ── 持久化 ────────────────────────────────────────────────────────────

    private fun persist(enabled: Boolean? = null) {
        val context = contextRef ?: return
        runCatching {
            val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            if (enabled != null) editor.putBoolean(KEY_ENABLED, enabled)
            editor.putString(KEY_LEVEL, levelOfRank(minRank))
            editor.putString(KEY_CHANNEL, activeChannel)
            editor.apply()
        }
    }

    // ── 后台线程 ──────────────────────────────────────────────────────────

    /** 后台入口：先算起点，再进入对应渠道的采集循环 */
    private fun workerLoop() {
        runCatching {
            val file = appFile
            if (file != null && file.isFile) {
                val length = runCatching { file.length() }.getOrDefault(0L)
                if (length > APP_MAX_TAIL_BYTES) {
                    PlatformLog.warn(
                        "日志文件约 ${length / 1024}KB，超过 ${APP_MAX_TAIL_BYTES / 1024}KB：本轮从末尾开始，不回放历史",
                    )
                }
                appOffset = length   // 只取长度当 offset，不读内容
                appLeftover = ""
            }
        }.onFailure { PlatformLog.warn("日志起点初始化失败：${it.message}") }

        if (activeChannel == CHANNEL_SYSTEM) {
            systemLogcatLoop()
            return
        }
        appPollLoop()
    }

    // ── app 渠道：增量 tail nezo.log ──────────────────────────────────────

    private fun appPollLoop() {
        while (running) {
            runCatching { pollApp() }
                .onFailure { PlatformLog.warn("日志采集异常：${it.javaClass.simpleName}: ${it.message}") }

            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun pollApp() {
        val file = appFile ?: return
        if (!file.isFile) return

        val length = runCatching { file.length() }.getOrDefault(0L)
        if (length <= 0L) return
        if (length < appOffset) {   // 日志被截断（>512KB 会清空）→ 从头再来
            appOffset = 0L
            appLeftover = ""
        }
        if (length == appOffset) return

        val toRead = (length - appOffset).coerceAtMost(LOG_READ_LIMIT_BYTES.toLong()).toInt()
        if (toRead <= 0) return

        val chunk = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(appOffset)
                val bytes = ByteArray(toRead)
                val read = raf.read(bytes)
                if (read <= 0) null else String(bytes, 0, read, Charsets.UTF_8)
            }
        }.getOrNull() ?: return

        appOffset += toRead

        val combined = appLeftover + chunk
        val parts = combined.split('\n')
        appLeftover = if (combined.endsWith('\n')) "" else parts.last()
        val completeLines = parts.dropLast(1)

        for (raw in completeLines) {
            val line = raw.trimEnd('\r')
            if (line.isBlank()) continue
            val match = appTimeRegex.find(line) ?: continue
            val (month, day, hour, minute, second, millis, levelChar, message) = match.destructured
            append(
                LogEntry(
                    timeMs = composeTime(month, day, hour, minute, second, millis),
                    level = mapLevel(levelChar.firstOrNull() ?: 'I'),
                    channel = CHANNEL_APP,
                    message = message,
                ),
            )
        }
    }

    // ── system 渠道：Shizuku 起 shell 进程流式读 logcat ───────────────────

    private fun systemLogcatLoop() {
        if (!ShizukuShell.canRun()) {
            logSystemUnavailable("需要 Shizuku / root 才能读系统日志（普通应用无 READ_LOGS 权限）")
            return
        }

        // 基线：当前 logcat 末尾行数（跳过历史，保证「从点开始之后」）
        var baseline = shizukuLogcatLineCount()

        while (running) {
            if (!ShizukuShell.canRun()) {
                logSystemUnavailable("Shizuku 未运行或未授权，无法读取系统日志")
                break
            }

            val proc = ShizukuShell.startShellCommand("logcat -v time")
            if (proc == null) {
                logSystemUnavailable("系统日志不可用：Shizuku 起 logcat 进程失败")
                break
            }
            systemProcess = proc

            var skipped = 0
            try {
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (running) {
                        val line = runCatching { reader.readLine() }.getOrNull() ?: break
                        if (skipped < baseline) {
                            skipped++
                            continue
                        }
                        if (!isRelevantSystemLine(line)) continue
                        handleSystemLine(line)
                    }
                }
            } catch (t: Throwable) {
                PlatformLog.warn("系统日志读取异常：${t.javaClass.simpleName}: ${t.message}")
            } finally {
                systemProcess = null
                runCatching { proc.destroy() }
            }

            if (!running) break
            // 进程退出（Shizuku 停止/被拒）：等一会重开，并重新算基线避免回放
            try {
                Thread.sleep(2000)
            } catch (_: InterruptedException) {
                break
            }
            baseline = shizukuLogcatLineCount()
        }
    }

    /** 通过 Shizuku 数当前 logcat 缓冲行数（基线） */
    private fun shizukuLogcatLineCount(): Int = runCatching {
        val proc = ShizukuShell.startShellCommand("logcat -v time -d | wc -l") ?: return 0
        try {
            val finished = proc.waitFor(LOGCAT_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) return 0
            proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                .trim()
                .lineSequence()
                .lastOrNull()
                ?.trim()
                ?.toIntOrNull() ?: 0
        } finally {
            runCatching { proc.destroy() }
        }
    }.getOrDefault(0)

    private fun handleSystemLine(line: String) {
        val match = logcatRegex.find(line)
        if (match == null) {
            append(LogEntry(System.currentTimeMillis(), "INFO", CHANNEL_SYSTEM, line.take(400)))
            return
        }
        val (month, day, hour, minute, second, millis, levelChar, tag, message) = match.destructured
        append(
            LogEntry(
                timeMs = composeTime(month, day, hour, minute, second, millis),
                level = mapLevel(levelChar.firstOrNull() ?: 'I'),
                channel = CHANNEL_SYSTEM,
                message = "${tag.trim()}: $message",
            ),
        )
    }

    private fun logSystemUnavailable(message: String) {
        if (systemUnavailableLogged) return
        systemUnavailableLogged = true
        append(LogEntry(System.currentTimeMillis(), "WARN", CHANNEL_SYSTEM, message))
    }

    /** 系统日志只保留与本 App / Shizuku / 下载 / 收录相关的行 */
    private fun isRelevantSystemLine(line: String): Boolean {
        if (line.isBlank()) return false
        return SYSTEM_KEYWORDS.any { line.contains(it) }
    }

    private val SYSTEM_KEYWORDS = listOf(
        "com.ZenithLiteAura.app.nezo",
        "Nezo",
        "ClipProbe",
        "Shizuku",
        "NezoShizuku",
        "NezoDownload",
        "NezoExec",
    )

    // ── 缓存 / 过滤 ───────────────────────────────────────────────────────

    /** 全量入缓存（不做级别过滤），再按当前显示级别刷新 flow */
    private fun append(entry: LogEntry) {
        synchronized(lock) {
            buffer.add(entry)
            while (buffer.size > MAX_ENTRIES) buffer.removeAt(0)

            // 历史缓存：不受显示 2000 条限制，按 2MB 估算丢弃最旧
            historyBuffer.add(entry)
            historyBytes += estimateBytes(entry)
            while (historyBytes > HISTORY_MAX_BYTES && historyBuffer.size > 1) {
                val removed = historyBuffer.removeAt(0)
                historyBytes -= estimateBytes(removed)
            }

            _entries.value = filterLocked()
        }
    }

    private fun estimateBytes(entry: LogEntry): Long = 64L + entry.message.toByteArray(Charsets.UTF_8).size

    private fun clearHistory() {
        synchronized(lock) {
            historyBuffer.clear()
            historyBytes = 0L
        }
    }

    private fun publishFiltered() {
        synchronized(lock) {
            _entries.value = filterLocked()
        }
    }

    private fun filterLocked(): List<LogEntry> {
        if (minRank <= 0) return ArrayList(buffer)
        return buffer.filter { (LEVEL_RANK[it.level] ?: 0) >= minRank }
    }

    // ── 工具 ──────────────────────────────────────────────────────────────

    private fun parseLevel(raw: String): String? = when (raw.trim().uppercase(Locale.US)) {
        "V", "VERBOSE", "D", "DEBUG" -> "DEBUG"
        "I", "INFO" -> "INFO"
        "W", "WARN", "WARNING" -> "WARN"
        "E", "ERROR", "F", "FATAL" -> "ERROR"
        else -> null
    }

    private fun mapLevel(levelChar: Char): String = when (levelChar) {
        'V', 'D' -> "DEBUG"
        'I' -> "INFO"
        'W' -> "WARN"
        'E', 'F' -> "ERROR"
        else -> "INFO"
    }

    private fun levelOfRank(rank: Int): String =
        LEVEL_RANK.entries.firstOrNull { it.value == rank }?.key ?: "DEBUG"

    /** 用「今年」补全 `MM-dd HH:mm:ss.SSS`，避免 SimpleDateFormat 默认 1970 年 */
    private fun composeTime(
        month: String,
        day: String,
        hour: String,
        minute: String,
        second: String,
        millis: String,
    ): Long = runCatching {
        val calendar = Calendar.getInstance()
        val now = calendar.timeInMillis
        val year = Calendar.getInstance().get(Calendar.YEAR)
        calendar.clear()
        calendar.set(
            year,
            (month.toIntOrNull() ?: 1) - 1,
            day.toIntOrNull() ?: 1,
            hour.toIntOrNull() ?: 0,
            minute.toIntOrNull() ?: 0,
            second.toIntOrNull() ?: 0,
        )
        calendar.set(Calendar.MILLISECOND, millis.toIntOrNull() ?: 0)
        val parsed = calendar.timeInMillis
        if (kotlin.math.abs(parsed - now) > 366L * 24 * 3600 * 1000) now else parsed
    }.getOrElse { System.currentTimeMillis() }

    private val TIME_FORMAT = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    private fun formatTime(timeMs: Long): String = runCatching {
        TIME_FORMAT.format(Date(timeMs))
    }.getOrDefault("")
}