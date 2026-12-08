package com.ZenithLiteAura.app.nezo.platform.xhs

import android.content.Context
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import com.ZenithLiteAura.app.nezo.platform.cookie.CookieStore
import com.clipnest.core.platform.MediaWork
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL

/**
 * 小红书原生解析器（yt-dlp 的 XiaoHongShu extractor 对当前前端改版已失效，
 * 会报 `No video formats found!`，这里自己做兜底）。
 *
 * 流程：
 * 1. 展开 `xhslink.com` 短链 → 真实笔记 URL（顺带取出 `xsec_token`）
 * 2. 带 Cookie 请求笔记页
 * 3. 从 HTML 的 `window.__INITIAL_STATE__` 里取 `note.noteDetailMap[noteId].note`
 * 4. 映射成 [MediaWork]（视频取 stream 直链，图文取图片列表）
 *
 * 注意：**必须带 Cookie**，未登录时 `noteDetailMap` 是空对象。
 */
object XhsResolver {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val NOTE_ID_REGEX = Regex("""/(?:explore|discovery/item)/([0-9a-fA-F]{24})""")
    private val SHORT_HOST_REGEX = Regex("""^https?://(?:www\.)?xhslink\.com/""", RegexOption.IGNORE_CASE)

    /** 内嵌状态里出现的 JS 字面量：裸 `undefined` */
    private val JS_UNDEFINED = Regex("""(?<![\w"])undefined(?![\w"])""")

    /** `new Map([])` → `{}` */
    private val JS_EMPTY_MAP = Regex("""new\s+Map\s*\(\s*\[\s*\]\s*\)""")

    /** `new Set([])` → `[]` */
    private val JS_EMPTY_SET = Regex("""new\s+Set\s*\(\s*\[\s*\]\s*\)""")

    /** 判断是否该由本解析器处理。 */
    fun supports(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().orEmpty()
        return host.endsWith("xiaohongshu.com") || host == "xhslink.com"
    }

    fun resolve(context: Context, url: String, budgetMs: Long = 30_000): MediaWork {
        val cookie = CookieStore.cookieHeader(context, CookieStore.Site.Xiaohongshu)
        if (cookie.isBlank()) {
            return fail(
                "cookie_required",
                "小红书需要登录才能解析。请到 设置 → 收录 → Cookie 管理 登录一次。",
            )
        }

        // 1) 展开短链
        val real = expandShortLink(url, cookie) ?: url
        // 用展开后的**完整地址**（保留 xsec_token 等参数）。
        // 小红书现在必须带 xsec_token，裸的 explore/{id} 会返回空的 noteDetailMap。
        val target = real.replaceFirst("http://", "https://")
        val noteId = NOTE_ID_REGEX.find(target)?.groupValues?.get(1)
            ?: NOTE_ID_REGEX.find(url)?.groupValues?.get(1)
            ?: return fail("not_found", "认不出这条小红书的笔记 ID")

        if (!target.contains("xsec_token=")) {
            PlatformLog.warn("小红书链接缺少 xsec_token：${target.take(100)}")
        }

        // 2) 抓页面
        val html = fetch(target, cookie, budgetMs)
            ?: return fail("network", "抓取小红书页面失败，请检查网络后重试")

        // 3) 解析 __INITIAL_STATE__
        val parsed = parseHtml(html, noteId, target)
        if (parsed != null) return parsed

        // 页面里没有笔记数据：Cookie 失效 / 缺 xsec_token / 被要求登录
        return if (html.contains("__INITIAL_STATE__")) {
            fail(
                "cookie_required",
                "小红书没有返回作品数据（可能 Cookie 已失效，或这个链接缺少 xsec_token）。" +
                    "请先在应用内登录，再重新复制分享链接。",
            )
        } else {
            fail("parse_failed", "小红书页面结构变化，暂时拿不到作品数据")
        }
    }

    /* ----------------------------- 网络 ----------------------------- */

    /**
     * 跟随 `xhslink.com` 短链重定向，返回**带 xsec_token 的真实 URL**。
     *
     * 两个必须点：
     * - 短链可能多跳（xhslink → xiaohongshu → 404 / login?redirectPath=…），交给
     *   HttpURLConnection 自动跟随，再从最终 URL 里抠 `redirectPath`
     * - **必须带 Cookie**：未登录展开会被导向 404（errorCode=-510001）
     */
    private fun expandShortLink(url: String, cookie: String): String? {
        if (!SHORT_HOST_REGEX.containsMatchIn(url)) return url
        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 12_000
                readTimeout = 12_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", DESKTOP_UA)
                setRequestProperty("Referer", "https://www.xiaohongshu.com/")
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
            }
            try {
                conn.responseCode   // 触发请求，让重定向跑完
                val finalUrl = conn.url?.toString().orEmpty()
                // 跳到登录页时，真实地址在 redirectPath 参数里
                val redirect = Regex("""[?&]redirectPath=([^&]+)""").find(finalUrl)
                val result = if (redirect != null) {
                    runCatching {
                        java.net.URLDecoder.decode(redirect.groupValues[1], "UTF-8")
                    }.getOrDefault(finalUrl)
                } else {
                    finalUrl
                }
                PlatformLog.info("小红书短链展开 → ${result.take(110)}")
                result.ifBlank { null }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun fetch(url: String, cookie: String, budgetMs: Long): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = budgetMs.toInt().coerceAtMost(15_000)
            readTimeout = budgetMs.toInt().coerceAtMost(20_000)
            requestMethod = "GET"
            setRequestProperty("User-Agent", DESKTOP_UA)
            setRequestProperty("Referer", "https://www.xiaohongshu.com/")
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
            setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            setRequestProperty("Cookie", cookie)
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /* ----------------------------- 解析 ----------------------------- */

    /**
     * 从整页 HTML 里解析出作品（供网络层与单元测试共用）。
     *
     * @return null 表示页面里没有可用的笔记数据（通常是未登录或 Cookie 失效）
     */
    internal fun parseHtml(html: String, noteId: String, pageUrl: String): MediaWork? {
        val state = extractInitialState(html) ?: return null
        val note = findNote(state, noteId) ?: return null
        return mapNote(note, noteId, pageUrl)
    }

    /** 从 HTML 里抠出 `window.__INITIAL_STATE__` 的 JSON 对象。 */
    private fun extractInitialState(html: String): JsonObject? {
        val marker = html.indexOf("__INITIAL_STATE__")
        if (marker < 0) return null
        val start = html.indexOf('{', marker)
        if (start < 0) return null

        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (i in start until html.length) {
            val c = html[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            end = i + 1
                            break
                        }
                    }
                }
            }
        }
        if (end < 0) return null

        // 小红书内嵌状态不是合法 JSON，要修两处才能喂给 Gson：
        // 1) 裸 `undefined`（Gson 不认）
        // 2) JS 的 `new Map([])` / `new Set([])`（如 AiNoteDetailStore），换成空对象/数组
        val raw = html.substring(start, end)
            .replace(JS_UNDEFINED, "null")
            .replace(JS_EMPTY_MAP, "{}")
            .replace(JS_EMPTY_SET, "[]")
        return runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
    }

    /** 在 noteDetailMap 里找到这篇笔记的 detail 对象。 */
    private fun findNote(state: JsonObject, noteId: String): JsonObject? {
        val map = state.obj("note")?.obj("noteDetailMap") ?: return null
        // 优先按 noteId 取；取不到就退化为第一个有 note 字段的条目
        map.get(noteId)?.takeIf { it.isJsonObject }?.asJsonObject
            ?.obj("note")
            ?.let { return it }
        for ((_, value) in map.entrySet()) {
            val note = (value as? JsonObject)?.obj("note")
            if (note != null) return note
        }
        return null
    }

    private fun mapNote(note: JsonObject, noteId: String, pageUrl: String): MediaWork {
        val title = note.str("title").ifBlank { note.str("desc") }
        val author = note.obj("user")?.str("nickname").orEmpty()

        // ── 视频 ──
        val video = note.obj("video")
        if (video != null) {
            val (url, width, height) = pickVideoStream(video)
            if (url.isNotBlank()) {
                val label = if (height > 0) "${height}p" else ""
                val cover = video.obj("image")?.str("firstFrame")
                    ?: note.obj("imageList")?.let { list -> firstImageUrl(list) }.orEmpty()
                PlatformLog.info("小红书原生解析成功（视频）：$noteId ${width}x$height")
                return MediaWork(
                    ok = true,
                    platform = "xiaohongshu",
                    platformName = "小红书",
                    workId = noteId,
                    type = "video",
                    title = title,
                    author = author,
                    videoUrl = httpsOf(url),
                    videoQuality = label,
                    qualities = if (label.isNotEmpty()) {
                        listOf(
                            com.clipnest.core.platform.MediaQuality(label = label, url = httpsOf(url)),
                        )
                    } else {
                        emptyList()
                    },
                    selectedQuality = label,
                    coverUrl = httpsOf(cover),
                    source = pageUrl,
                )
            }
        }

        // ── 图文 ──
        val pics = ArrayList<String>()
        note.get("imageList")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
            val obj = (item as? JsonObject) ?: return@forEach
            pickImageUrl(obj)?.let { if (it.isNotBlank()) pics += httpsOf(it) }
        }
        if (pics.isNotEmpty()) {
            PlatformLog.info("小红书原生解析成功（图文）：$noteId ${pics.size} 张")
            return MediaWork(
                ok = true,
                platform = "xiaohongshu",
                platformName = "小红书",
                workId = noteId,
                type = "image",
                title = title,
                author = author,
                pics = pics,
                coverUrl = pics.firstOrNull().orEmpty(),
                source = pageUrl,
            )
        }

        return fail("no_media", "这篇小红书没有可下载的图片或视频")
    }

    /** 从 video.media.stream 里挑一条最好的直链（优先 h264，其次 h265）。 */
    private fun pickVideoStream(video: JsonObject): Triple<String, Int, Int> {
        val stream = video.obj("media")?.obj("stream")
        for (codec in listOf("h264", "h265", "av1")) {
            val arr = stream?.get(codec)?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            var best: Triple<String, Int, Int>? = null
            arr.forEach { item ->
                val obj = (item as? JsonObject) ?: return@forEach
                // 页面内嵌状态用 camelCase，API 用 snake_case，两种都试
                val u = obj.str("masterUrl").ifBlank { obj.str("master_url") }
                if (u.isBlank()) return@forEach
                val w = obj.int("width")
                val h = obj.int("height")
                val cur = best
                if (cur == null || h > cur.third) best = Triple(u, w, h)
            }
            best?.let { return it }
        }
        // 兜底：video.consumer.originVideoKey 之类的单一直链
        val single = video.str("url")
            .ifBlank { video.obj("consumer")?.str("originVideoKey").orEmpty() }
        return Triple(single, 0, 0)
    }

    /** 取一张图片的直链。 */
    private fun pickImageUrl(item: JsonObject): String? {
        item.str("urlDefault").takeIf { it.isNotBlank() }?.let { return it }
        item.str("url").takeIf { it.isNotBlank() }?.let { return it }
        // infoList: [{ imageScene, url }]
        item.get("infoList")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
            val obj = (el as? JsonObject) ?: return@forEach
            obj.str("url").takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun firstImageUrl(list: JsonElement): String {
        list.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
            val obj = (item as? JsonObject) ?: return@forEach
            pickImageUrl(obj)?.let { return it }
        }
        return ""
    }

    /** 小红书 CDN 常给 http 地址，统一转 https（避免明文下载被拦） */
    private fun httpsOf(url: String): String =
        if (url.startsWith("http://", ignoreCase = true)) "https://" + url.substring(7) else url

    private fun fail(code: String, message: String): MediaWork = MediaWork(
        ok = false,
        platform = "xiaohongshu",
        platformName = "小红书",
        code = code,
        message = message,
    )

    /* ----------------------------- Gson 小工具 ----------------------------- */

    private fun JsonObject.obj(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.str(name: String): String =
        runCatching { get(name)?.takeIf { !it.isJsonNull }?.asString.orEmpty() }.getOrDefault("")

    private fun JsonObject.int(name: String): Int =
        runCatching { get(name)?.takeIf { !it.isJsonNull }?.asInt ?: 0 }.getOrDefault(0)
}
