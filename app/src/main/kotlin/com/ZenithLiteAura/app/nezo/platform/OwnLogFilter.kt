package com.ZenithLiteAura.app.nezo.platform

/**
 * 过滤「自家日志文本」：用户复制日志（或日志被当成剪贴板内容）时，不要把日志行当成可收录的链接。
 *
 * 命中任一即忽略：
 * 1. 行首像 `[11-19 13:35:46.123] [INFO] …` 这样的日志行；
 * 2. 含 `[Nezo 日志采集记录]` / `Nezo 日志采集记录`（历史文件头）；
 * 3. 含 `nezo-log-` 文件名样式。
 */
object OwnLogFilter {

    private val LOG_LINE_REGEX = Regex(
        """^\[\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}\] \[(DEBUG|INFO|WARN|ERROR)]""",
    )

    private val MARKERS = listOf(
        "[Nezo 日志采集记录]",
        "Nezo 日志采集记录",
        "nezo-log-",
    )

    fun isOwnLogText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val trimmed = text.trimStart()
        if (LOG_LINE_REGEX.containsMatchIn(trimmed)) return true
        return MARKERS.any { text.contains(it) }
    }
}