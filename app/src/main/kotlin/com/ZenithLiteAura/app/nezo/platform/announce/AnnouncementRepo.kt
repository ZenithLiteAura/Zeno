package com.ZenithLiteAura.app.nezo.platform.announce

import android.content.Context
import androidx.core.content.edit
import com.ZenithLiteAura.app.nezo.BuildConfig
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import com.ZenithLiteAura.app.nezo.platform.update.compareVersions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 公告仓库：并发拉 3 个源，取 `updatedAt` 最新的那份。
 *
 * - 3 个源各 6s 超时，全部失败返回 null；
 * - **最新那份 `enabled=false` → 当作无公告，且不回退旧源**（避免下线公告被缓存源顶上来）；
 * - 都没有 `updatedAt` → 按源顺序取第一个可用；
 * - 再按版本区间、时间区间、`once` 已读过滤。
 */
object AnnouncementRepo {

    private const val PREFS_NAME = "nezo_announce"
    private const val SEEN_PREFIX = "seen:"

    private const val TIMEOUT_MS = 6000
    private const val MAX_BODY_CHARS = 512 * 1024

    private val USER_AGENT = "Nezo/" + BuildConfig.VERSION_NAME

    /** 源顺序 = 无 `updatedAt` 时的优先级 */
    val SOURCES: List<String> = listOf(
        "https://raw.githubusercontent.com/ZenithLiteAura/Zeno/main/docs/announcement.json",
        "https://cdn.jsdelivr.net/gh/ZenithLiteAura/Zeno@main/docs/announcement.json",
        "https://zenithliteaura.github.io/nezo/announcement.json",
        // 自建域名镜像（国内可达性更好）
        "https://zenithliteaura.site/nezo/announcement.json",
    )

    /** 探测结果（开发者选项「公告源探测」用） */
    data class ProbeResult(
        val source: String,
        val ok: Boolean,
        val httpCode: Int,
        val hasUpdatedAt: Boolean,
        val ms: Long,
        val error: String,
    )

    private data class Fetched(
        val index: Int,
        val source: String,
        val announcement: Announcement?,
        val rawBody: String,
        val ok: Boolean,
        val httpCode: Int,
        val error: String,
    )

    // ── 拉取 ──────────────────────────────────────────────────────────────

    /**
     * 拉取当前应展示的公告；没有则 null（不抛异常）。
     * @param forceShow true = 开发者预览：忽略 enabled/版本/时间/once 等展示过滤，只取最新那份
     */
    suspend fun fetch(forceShow: Boolean = false): Announcement? = withContext(Dispatchers.IO) {
        val results = coroutineScope {
            SOURCES.mapIndexed { index, url -> async { fetchOne(index, url) } }.awaitAll()
        }

        results.forEach { item ->
            PlatformLog.info(
                "公告源[${item.index}] ${if (item.ok) "OK" else "FAIL"} http=${item.httpCode} " +
                    "updatedAt=${item.announcement?.updatedAt.orEmpty()} ${item.error}",
            )
        }

        val available = results.filter { it.ok && it.announcement != null }
        if (available.isEmpty()) {
            PlatformLog.info("公告：所有源都不可用，本次不展示")
            return@withContext null
        }

        // 有 updatedAt 的取最新的；都没有则按源顺序取第一个
        val withUpdatedAt = available.filter { (it.announcement?.updatedAtMs() ?: 0L) > 0L }
        val chosen = if (withUpdatedAt.isNotEmpty()) {
            withUpdatedAt.maxByOrNull { it.announcement?.updatedAtMs() ?: 0L }!!
        } else {
            available.minByOrNull { it.index }!!
        }

        val announcement = chosen.announcement ?: return@withContext null
        if (!forceShow) {
            if (!announcement.enabled) {
                PlatformLog.info("公告：最新源已 enabled=false，不下发（不回退旧源）")
                return@withContext null
            }
            if (announcement.titleZh.isBlank() && announcement.titleEn.isBlank() && announcement.body().isBlank()) {
                PlatformLog.warn("公告：内容为空，忽略")
                return@withContext null
            }
            if (!versionAllowed(announcement)) {
                PlatformLog.info("公告：版本区间不匹配（当前 ${BuildConfig.VERSION_NAME}）")
                return@withContext null
            }
            if (!timeAllowed(announcement)) {
                PlatformLog.info("公告：不在生效时间区间")
                return@withContext null
            }
            if (announcement.once && isSeen(appContextOrNull, announcement.id)) {
                PlatformLog.info("公告：${announcement.id} 已读过（once），不再展示")
                return@withContext null
            }
        } else {
            PlatformLog.info("公告预览（forceShow）：${announcement.id} enabled=${announcement.enabled}")
        }

        PlatformLog.info("公告：下发「${announcement.title()}」候选源=${chosen.source}")
        announcement
    }

    /** 三个源逐个探测（开发者选项用；阻塞，建议在 IO 线程调用） */
    fun probe(): List<ProbeResult> = runBlocking(Dispatchers.IO) {
        coroutineScope {
            SOURCES.map { url ->
                async { probeOne(url) }
            }.awaitAll()
        }
    }

    // ── 已读 ──────────────────────────────────────────────────────────────

    fun markSeen(context: Context, id: String) {
        if (id.isBlank()) return
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { putBoolean(seenKey(id), true) }
            PlatformLog.info("公告标记已读：$id")
        }
    }

    fun resetSeen(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
            PlatformLog.info("公告已读记录已清空")
        }
    }

    private fun isSeen(context: Context?, id: String): Boolean {
        if (context == null || id.isBlank()) return false
        return runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(seenKey(id), false)
        }.getOrDefault(false)
    }

    private fun seenKey(id: String): String = SEEN_PREFIX + id

    // ── 过滤 ──────────────────────────────────────────────────────────────

    internal fun versionAllowed(announcement: Announcement): Boolean {
        val current = BuildConfig.VERSION_NAME
        if (announcement.minVersion.isNotBlank() && compareVersions(current, announcement.minVersion) < 0) return false
        if (announcement.maxVersion.isNotBlank() && compareVersions(current, announcement.maxVersion) > 0) return false
        return true
    }

    internal fun timeAllowed(announcement: Announcement, now: Long = System.currentTimeMillis()): Boolean {
        val start = parseFlexibleTime(announcement.startAt)
        val end = parseFlexibleTime(announcement.endAt)
        if (start != null && now < start) return false
        if (end != null && now > end) return false
        return true
    }

    // ── 内部 ──────────────────────────────────────────────────────────────

    private fun probeOne(source: String): ProbeResult {
        val startedAt = System.currentTimeMillis()
        return try {
            val (code, body) = httpGet(source)
            val announcement = Announcement.fromJson(body)
            ProbeResult(
                source = source,
                ok = code == HttpURLConnection.HTTP_OK && announcement != null,
                httpCode = code,
                hasUpdatedAt = !announcement?.updatedAt.isNullOrBlank(),
                ms = System.currentTimeMillis() - startedAt,
                error = if (announcement == null) "JSON 解析失败" else "",
            )
        } catch (t: Throwable) {
            ProbeResult(
                source = source,
                ok = false,
                httpCode = -1,
                hasUpdatedAt = false,
                ms = System.currentTimeMillis() - startedAt,
                error = "${t.javaClass.simpleName}: ${t.message.orEmpty()}",
            )
        }
    }

    private fun fetchOne(index: Int, url: String): Fetched {
        return try {
            val (code, body) = httpGet(url)
            if (code != HttpURLConnection.HTTP_OK) {
                return Fetched(index, url, null, "", false, code, "HTTP $code")
            }
            Fetched(index, url, Announcement.fromJson(body), body, true, code, "")
        } catch (t: Throwable) {
            Fetched(index, url, null, "", false, -1, "${t.javaClass.simpleName}: ${t.message.orEmpty()}")
        }
    }

    private fun httpGet(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Accept", "application/json")

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = runCatching {
                stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val body = reader.readText()
                    if (body.length > MAX_BODY_CHARS) body.substring(0, MAX_BODY_CHARS) else body
                }.orEmpty()
            }.getOrDefault("")
            code to text
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    /** 让 [fetch] 能读到 SharedPreferences：由 AnnouncementChecker 在启动时注入 applicationContext */
    @Volatile
    private var appContextOrNull: Context? = null

    fun attach(context: Context) {
        appContextOrNull = context.applicationContext
    }
}