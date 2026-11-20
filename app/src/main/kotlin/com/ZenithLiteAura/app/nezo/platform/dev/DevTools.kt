package com.ZenithLiteAura.app.nezo.platform.dev

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.ZenithLiteAura.app.nezo.BuildConfig
import com.ZenithLiteAura.app.nezo.data.ClipRepo
import com.ZenithLiteAura.app.nezo.platform.PermissionHelper
import com.ZenithLiteAura.app.nezo.platform.PlatformBridge
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import com.ZenithLiteAura.app.nezo.platform.announce.Announcement
import com.ZenithLiteAura.app.nezo.platform.announce.AnnouncementRepo
import com.ZenithLiteAura.app.nezo.platform.update.UpdateChecker
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * 开发者选项后端。
 *
 * - 解锁：本地密码 `nezo`（prefs `nezo_dev`），仅防误触，不涉及服务器校验；
 * - 公告发布：GitHub Contents API（GET 取 sha → PUT base64 提交）；
 * - 诊断：版本/机型/Android/权限/Shizuku 状态/最近 50 行日志；
 * - 危险操作：重置设置、清空回收站、清空日志历史；
 * - 系统源探测：复用 [UpdateChecker]。
 */
object DevTools {

    const val DEV_PASSWORD = "nezo"

    const val REPO_OWNER = "ZenithLiteAura"
    const val REPO_NAME = "Zeno"
    const val ANNOUNCEMENT_PATH = "docs/announcement.json"

    private const val PREFS_NAME = "nezo_dev"
    private const val KEY_UNLOCKED = "unlocked"
    private const val KEY_GH_TOKEN = "gh_token"
    private const val API_BASE = "https://api.github.com"
    private const val TIMEOUT_MS = 15_000
    private const val COMMIT_MESSAGE = "chore: update announcement"

    // ── 解锁 ──────────────────────────────────────────────────────────────

    fun isUnlocked(context: Context): Boolean = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_UNLOCKED, false)
    }.getOrDefault(false)

    fun unlock(context: Context, password: String): Boolean {
        val ok = password.trim() == DEV_PASSWORD
        if (ok) {
            runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { putBoolean(KEY_UNLOCKED, true) }
            }
            PlatformLog.info("开发者选项已解锁")
        } else {
            PlatformLog.warn("开发者选项解锁失败：密码错误")
        }
        return ok
    }

    fun lock(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { putBoolean(KEY_UNLOCKED, false) }
            PlatformLog.info("开发者选项已锁定")
        }
    }

    // ── GitHub Token（明文存本机 SharedPreferences `nezo_dev`） ────────────

    /** 保存 GitHub Token 到本机（明文；UI 需提示「只存本机」） */
    fun saveToken(context: Context, token: String) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit { putString(KEY_GH_TOKEN, token.trim()) }
            PlatformLog.info("GitHub Token 已保存（本机）")
        }.onFailure { PlatformLog.warn("保存 GitHub Token 失败：${it.message}") }
    }

    fun loadToken(context: Context): String = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GH_TOKEN, "").orEmpty()
    }.getOrDefault("")

    fun clearToken(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { remove(KEY_GH_TOKEN) }
            PlatformLog.info("GitHub Token 已清除")
        }.onFailure { PlatformLog.warn("清除 GitHub Token 失败：${it.message}") }
    }
    // ── 公告发布 ──────────────────────────────────────────────────────────

    /**
     * 发布公告 JSON 到 GitHub。
     * @param token GitHub PAT（repo 权限；只在内存里用，不落盘）
     * @return Result.success(Unit) 或 Result.failure(带中文原因)
     */
    fun publish(context: Context, token: String, json: String): Result<Unit> = runCatching {
        require(token.isNotBlank()) { "GitHub Token 为空" }
        require(json.isNotBlank()) { "公告 JSON 为空" }
        val parsed = Announcement.fromJson(json) ?: error("公告 JSON 解析失败，请检查格式")
        require(parsed.titleZh.isNotBlank() || parsed.titleEn.isNotBlank()) { "标题不能为空（titleZh）" }

        val existing = fetchContent(token)
        val sha = existing.sha
        putContent(token, json, sha)
        PlatformLog.info("公告已发布：id=${parsed.id} enabled=${parsed.enabled} sha=${sha.take(8)}")
        Unit
    }.recoverCatching { throw it }   // 保留原始异常类型/信息

    /** 把线上公告 `enabled` 置 false 后提交（下线公告） */
    fun disable(context: Context, token: String): Result<Unit> = runCatching {
        require(token.isNotBlank()) { "GitHub Token 为空" }
        val existing = fetchContent(token)
        val currentJson = existing.content
        val parsed = runCatching { JsonParser.parseString(currentJson) }.getOrNull()
        if (parsed == null || !parsed.isJsonObject) error("线上公告不是合法 JSON 对象")
        val obj = parsed.asJsonObject
        obj.addProperty("enabled", false)
        obj.addProperty("updatedAt", Instant.now().toString())
        putContent(token, obj.toString(), existing.sha)
        PlatformLog.info("公告已下线（enabled=false）")
        Unit
    }

    /** 用本机保存的 Token 发布公告 */
    fun publish(context: Context, json: String): Result<Unit> = publish(context, loadToken(context), json)

    /** 用本机保存的 Token 下线公告 */
    fun disable(context: Context): Result<Unit> = disable(context, loadToken(context))

    /**
     * 预览/立即弹出：拉**线上**最新公告（忽略 once/seen、enabled/版本/时间等展示过滤）。
     * 失败时 Result 的 message 里带 4 条源的 ProbeResult 明细，UI 直接展示即可。
     */
    fun previewOnline(context: Context): Result<Announcement> = runCatching {
        val announcement = runBlocking { AnnouncementRepo.fetch(forceShow = true) }
        if (announcement == null) {
            val probes = AnnouncementRepo.probe()
            val detail = probes.joinToString("\n") { probe ->
                val flag = if (probe.ok) "✓" else "✗"
                "$flag ${probe.source}\n    HTTP ${probe.httpCode} · ${probe.ms}ms · hasUpdatedAt=${probe.hasUpdatedAt}" +
                    if (probe.error.isNotBlank()) " · ${probe.error}" else ""
            }
            error("线上公告不可用（4 条源均未返回有效公告）：\n$detail")
        }
        PlatformLog.info("公告预览（线上）：${announcement.id}「${announcement.title()}」")
        announcement
    }
    /** 生成公告 JSON（与仓库契约一致） */
    fun buildJson(
        id: String,
        level: String,
        titleZh: String,
        bodyZh: String,
        enabled: Boolean,
        once: Boolean = true,
    ): String {
        val obj = JsonObject().apply {
            addProperty("enabled", enabled)
            addProperty("id", id.trim().ifBlank { "ann-" + System.currentTimeMillis() })
            addProperty("updatedAt", Instant.now().toString())
            addProperty("level", level.trim().ifBlank { "info" })
            addProperty("titleZh", titleZh)
            addProperty("titleEn", titleZh)
            addProperty("bodyZh", bodyZh)
            addProperty("bodyEn", bodyZh)
            addProperty("url", "")
            addProperty("startAt", "")
            addProperty("endAt", "")
            addProperty("minVersion", "")
            addProperty("maxVersion", "")
            addProperty("once", once)
        }
        return obj.toString()
    }

    /** 公告源探测（开发者选项按钮用） */
    fun probeAnnouncementSources(): List<AnnouncementRepo.ProbeResult> =
        runCatching { AnnouncementRepo.probe() }.getOrDefault(emptyList())

    // ── 诊断 ──────────────────────────────────────────────────────────────

    fun diagnostics(context: Context): String {
        return runCatching {
            val logFile = runCatching { ClipRepo.logFile }
                .getOrElse { File(context.filesDir, "nezo/nezo.log") }
            val logTail = runCatching {
                if (!logFile.isFile) emptyList()
                else logFile.readLines().takeLast(50)
            }.getOrDefault(emptyList())

            buildString {
                appendLine("===== Nezo 诊断 =====")
                appendLine("版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("机型: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
                appendLine()
                appendLine("— 权限 —")
                appendLine("通知: ${PermissionHelper.hasNotification(context)}")
                appendLine("悬浮窗: ${PermissionHelper.hasOverlay(context)}")
                appendLine("忽略电池优化: ${PermissionHelper.batteryOptimizationIgnored(context)}")
                appendLine()
                appendLine("— Shizuku —")
                appendLine("状态: ${runCatching { PlatformBridge.shizukuStatusFlow.value }.getOrDefault("")}")
                appendLine("已连接: ${runCatching { PlatformBridge.shizukuConnected() }.getOrDefault(false)}")
                appendLine("Exec 模式: ${runCatching { PlatformBridge.shizukuExecRunning() }.getOrDefault(false)}")
                appendLine("UserService 回收次数: ${runCatching { PlatformBridge.shizukuUserServiceRecycled() }.getOrDefault(0)}")
                appendLine()
                appendLine("— 数据 —")
                appendLine("收件箱条数: ${runCatching { ClipRepo.items.value.size }.getOrDefault(0)}")
                appendLine("回收站条数: ${runCatching { ClipRepo.trash.value.size }.getOrDefault(0)}")
                appendLine("日志文件: ${logFile.absolutePath} (${if (logFile.isFile) "${logFile.length()} B" else "不存在"})")
                appendLine()
                appendLine("— 最近 50 行 nezo.log —")
                if (logTail.isEmpty()) appendLine("(无日志)") else logTail.forEach { appendLine(it) }
            }
        }.getOrElse { "诊断生成失败：${it.message}" }
    }

    // ── 危险操作 ──────────────────────────────────────────────────────────

    /** 重置所有设置（不删已收录条目） */
    fun clearAllSettings(context: Context): Boolean = runCatching {
        ClipRepo.updateSettings { com.clipnest.core.AppSettings() }
        runCatching { PlatformBridge.syncServices(context) }
        PlatformLog.warn("开发者操作：已重置所有设置")
        true
    }.getOrDefault(false)

    /** 清空回收站（彻底删除） */
    fun clearTrash(): Int = runCatching {
        val count = ClipRepo.purgeTrash()
        PlatformLog.warn("开发者操作：清空回收站 $count 条")
        count
    }.getOrDefault(0)

    /** 清空日志历史（files/nezo/logs 下的 .txt 文件） */
    fun clearLogHistory(context: Context): Int = runCatching {
        val dir = File(context.filesDir, "nezo/logs")
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".txt") } ?: emptyArray()
        files.forEach { runCatching { it.delete() } }
        PlatformLog.warn("开发者操作：清空日志历史 ${files.size} 个文件")
        files.size
    }.getOrDefault(0)

    // ── 系统源探测 ────────────────────────────────────────────────────────

    /** 复用 [UpdateChecker] 做一次真实请求，返回可读文案（阻塞，建议 IO 线程调用） */
    fun testUpdateCheck(context: Context): String {
        UpdateChecker.check(context, manual = true)

        val deadline = System.currentTimeMillis() + 12_000
        var sawChecking = false
        while (System.currentTimeMillis() < deadline) {
            val state = UpdateChecker.state.value
            if (state.checking) sawChecking = true
            if (!state.checking && (sawChecking || state.error.isNotBlank() || state.latestVersion.isNotBlank())) break
            runCatching { Thread.sleep(150) }
        }

        val state = UpdateChecker.state.value
        return buildString {
            appendLine("当前版本: ${UpdateChecker.currentVersion()}")
            when {
                state.error.isNotBlank() -> appendLine("检查失败: ${state.error}")
                state.latestVersion.isBlank() -> appendLine("未拿到结果（网络不可用或请求超时）")
                state.hasUpdate -> {
                    appendLine("最新版本: ${state.latestVersion}")
                    appendLine("发现更新: ${state.releaseUrl}")
                }

                else -> {
                    appendLine("最新版本: ${state.latestVersion}")
                    appendLine("已是最新版本")
                }
            }
        }
    }

    // ── GitHub Contents API ───────────────────────────────────────────────

    private data class RemoteContent(val sha: String, val content: String)

    private fun fetchContent(token: String): RemoteContent {
        val url = "$API_BASE/repos/$REPO_OWNER/$REPO_NAME/contents/$ANNOUNCEMENT_PATH"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "Nezo/" + BuildConfig.VERSION_NAME)
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("Authorization", "Bearer $token")

            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                // 文件还没创建：直接新建（sha 留空）
                return RemoteContent(sha = "", content = "")
            }
            if (code != HttpURLConnection.HTTP_OK) {
                val errorBody = runCatching {
                    connection.errorStream?.bufferedReader()?.use { it.readText().take(300) }
                }.getOrDefault("")
                error("读取公告失败：HTTP $code ${errorBody.orEmpty()}")
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = runCatching { JsonParser.parseString(body) }.getOrNull()
            if (root == null || !root.isJsonObject) error("GitHub 返回不是 JSON 对象")
            val obj = root.asJsonObject
            val sha = runCatching { obj.get("sha")?.asString }.getOrNull().orEmpty()
            val encoded = runCatching { obj.get("content")?.asString }.getOrNull().orEmpty()
            val decoded = runCatching {
                String(Base64.getMimeDecoder().decode(encoded), Charsets.UTF_8)
            }.getOrDefault("")
            return RemoteContent(sha = sha, content = decoded)
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun putContent(token: String, json: String, sha: String) {
        val url = "$API_BASE/repos/$REPO_OWNER/$REPO_NAME/contents/$ANNOUNCEMENT_PATH"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "PUT"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("User-Agent", "Nezo/" + BuildConfig.VERSION_NAME)
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")

            val payload = JsonObject().apply {
                addProperty("message", COMMIT_MESSAGE)
                addProperty("content", Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8)))
                if (sha.isNotBlank()) addProperty("sha", sha)
                addProperty("branch", "main")
            }.toString()

            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = runCatching {
                    connection.errorStream?.bufferedReader()?.use { it.readText().take(400) }
                }.getOrDefault("")
                error("提交公告失败：HTTP $code ${errorBody.orEmpty()}")
            }
            runCatching { connection.inputStream?.use { it.readBytes() } }
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    /** 公告更新时间（调试展示用） */
    fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(Date())
}