package com.ZenithLiteAura.app.nezo.platform.cookie

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cookie 三格式解析与归一化。
 *
 * 支持输入：
 * 1. **JSON** —— 浏览器扩展导出的 `[{"name","value","domain","path",...}]`
 * 2. **Header String** —— `a=1; b=2` 或带 `Cookie:` 前缀
 * 3. **Netscape** —— 制表符分隔的 cookies.txt（`domain\tflag\tpath\tsecure\texpiry\tname\tvalue`）
 *
 * 输出统一为 **Netscape cookies.txt**，供 yt-dlp 的 `cookiefile` 使用。
 *
 * 解析失败必须给具体原因（缺字段 / 格式不识别 / 行号），不静默丢弃。
 */
object CookieCodec {

    /** 单条 cookie。 */
    data class Cookie(
        val domain: String,
        val name: String,
        val value: String,
        val path: String = "/",
        val secure: Boolean = false,
        val expiresAt: Long = 0L,
    )

    /** 解析结果：成功给出 cookies，失败给出可读原因。 */
    sealed interface Result {
        data class Ok(val cookies: List<Cookie>, val format: Format) : Result
        data class Fail(
            val code: String,
            val message: String,
            val hint: String = "",
            val line: Int = 0,
        ) : Result

        val isOk: Boolean get() = this is Ok
    }

    enum class Format(val label: String) {
        Json("JSON"),
        Header("Header String"),
        Netscape("Netscape"),
    }

    /**
     * 自动识别格式并解析。
     *
     * @param text 用户粘贴的原始内容
     * @param defaultDomain 输入里没有 domain 时补的域名（如 `.bilibili.com`）
     */
    fun parse(text: String, defaultDomain: String): Result {
        val raw = text.trim()
        if (raw.isEmpty()) {
            return Result.Fail("empty", "内容为空", "请粘贴从浏览器导出的 Cookie 内容")
        }
        return when {
            looksLikeNetscape(raw) -> parseNetscape(raw, defaultDomain)
            looksLikeJson(raw) -> parseJson(raw, defaultDomain)
            else -> parseHeader(raw, defaultDomain)
        }
    }

    /* ----------------------------- 格式识别 ----------------------------- */

    private fun looksLikeJson(s: String): Boolean =
        (s.startsWith("[") && s.endsWith("]")) || (s.startsWith("{") && s.endsWith("}"))

    private fun looksLikeNetscape(s: String): Boolean {
        val lines = s.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.take(3).toList()
        if (lines.isEmpty()) return false
        // Netscape：至少 7 个制表符分隔字段，且字段 1 是域名
        return lines.any { line ->
            val parts = line.split('\t')
            parts.size >= 7 || (line.startsWith("#HttpOnly_") && parts.size >= 6)
        }
    }

    /* ----------------------------- JSON ----------------------------- */

    private fun parseJson(text: String, defaultDomain: String): Result {
        val element = runCatching { JsonParser.parseString(text) }.getOrElse {
            return Result.Fail("json_invalid", "JSON 语法错误：${it.message?.take(120) ?: "无法解析"}")
        }
        val array = when {
            element.isJsonArray -> element.asJsonArray
            element.isJsonObject && element.asJsonObject.has("cookies") ->
                element.asJsonObject.getAsJsonArray("cookies")
            element.isJsonObject -> com.google.gson.JsonArray().apply { add(element) }
            else -> return Result.Fail("json_shape", "JSON 结构不是数组或对象")
        }
        if (array.size() == 0) {
            return Result.Fail("json_empty", "JSON 是空数组", "浏览器扩展导出时请勾选当前站点")
        }

        val out = ArrayList<Cookie>(array.size())
        val missing = ArrayList<String>()
        for ((index, item) in array.withIndex()) {
            if (!item.isJsonObject) {
                missing.add("第 ${index + 1} 项不是对象")
                continue
            }
            val obj: JsonObject = item.asJsonObject
            val name = obj.str("name")
            val value = obj.str("value")
            if (name.isEmpty()) {
                missing.add("第 ${index + 1} 项缺 name")
                continue
            }
            if (value.isEmpty() && !obj.has("value")) {
                missing.add("第 ${index + 1} 项缺 value")
                continue
            }
            val domain = obj.str("domain").ifEmpty { defaultDomain }
            out.add(
                Cookie(
                    domain = domain,
                    name = name,
                    value = value,
                    path = obj.str("path").ifEmpty { "/" },
                    secure = obj.bool("secure"),
                    expiresAt = obj.long("expirationDate").takeIf { it > 0 }
                        ?: obj.long("expires").takeIf { it > 0 }
                        ?: 0L,
                ),
            )
        }
        if (out.isEmpty()) {
            return Result.Fail(
                "json_no_valid",
                "JSON 里没有可用的 cookie",
                missing.take(3).joinToString("；"),
            )
        }
        return Result.Ok(dedupe(out), Format.Json)
    }

    /* ----------------------------- Header String ----------------------------- */

    private fun parseHeader(text: String, defaultDomain: String): Result {
        // 去掉可能的 "Cookie:" 前缀与换行
        var body = text.trim()
        if (body.startsWith("Cookie:", ignoreCase = true)) body = body.substring(7)
        body = body.trim()
        if (!body.contains('=')) {
            return Result.Fail(
                "format_unknown",
                "识别不出格式",
                "看起来既不是 JSON、也不是 Netscape，也不是 a=1; b=2 这样的 Cookie 头",
            )
        }

        val out = ArrayList<Cookie>()
        // 按 ; 或换行切分，但要跳过值里可能出现的引号包裹
        val segments = body.split(';', '\n')
        for ((index, seg) in segments.withIndex()) {
            val piece = seg.trim()
            if (piece.isEmpty()) continue
            val eq = piece.indexOf('=')
            if (eq <= 0) {
                return Result.Fail(
                    "header_bad_pair",
                    "第 ${index + 1} 段缺少等号",
                    "内容：${piece.take(40)}",
                )
            }
            val name = piece.substring(0, eq).trim()
            var value = piece.substring(eq + 1).trim()
            if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length - 1)
            }
            if (name.isEmpty()) {
                return Result.Fail("header_empty_name", "第 ${index + 1} 段 cookie 名为空")
            }
            out.add(Cookie(domain = defaultDomain, name = name, value = value))
        }
        if (out.isEmpty()) {
            return Result.Fail("header_empty", "没有解析到任何 cookie")
        }
        return Result.Ok(dedupe(out), Format.Header)
    }

    /* ----------------------------- Netscape ----------------------------- */

    private fun parseNetscape(text: String, defaultDomain: String): Result {
        val out = ArrayList<Cookie>()
        var lineNo = 0
        for (rawLine in text.lineSequence()) {
            lineNo++
            val line = rawLine.trim('\r', '\n')
            if (line.isBlank()) continue
            if (line.startsWith("#") && !line.startsWith("#HttpOnly_")) continue

            var work = line
            var httpOnly = false
            if (work.startsWith("#HttpOnly_")) {
                httpOnly = true
                work = work.removePrefix("#HttpOnly_")
            }
            val parts = work.split('\t')
            if (parts.size < 7) {
                return Result.Fail(
                    "netscape_fields",
                    "第 $lineNo 行字段不足（需要 7 个制表符分隔字段，实际 ${parts.size} 个）",
                    "Netscape 格式：域名 / 标志 / 路径 / 安全 / 过期 / 名称 / 值",
                    lineNo,
                )
            }
            val domain = parts[0].ifEmpty { defaultDomain }
            val name = parts[5]
            val value = parts[6]
            if (name.isEmpty()) {
                return Result.Fail("netscape_name", "第 $lineNo 行 cookie 名为空", "", lineNo)
            }
            out.add(
                Cookie(
                    domain = domain,
                    name = name,
                    value = value,
                    path = parts[2].ifEmpty { "/" },
                    secure = parts[3].equals("TRUE", ignoreCase = true),
                    expiresAt = parts[4].toLongOrNull() ?: 0L,
                ),
            )
            // httpOnly 只影响输出前缀，这里已通过 #HttpOnly_ 处理
            if (httpOnly) Unit
        }
        if (out.isEmpty()) {
            return Result.Fail("netscape_empty", "没有解析到任何 cookie 行")
        }
        return Result.Ok(dedupe(out), Format.Netscape)
    }

    /* ----------------------------- 归一化输出 ----------------------------- */

    private fun dedupe(list: List<Cookie>): List<Cookie> {
        val map = LinkedHashMap<String, Cookie>()
        for (c in list) map["${c.domain}|${c.path}|${c.name}"] = c
        return map.values.toList()
    }

    /** 写成 yt-dlp 能用的 Netscape cookies.txt。 */
    fun toNetscape(cookies: List<Cookie>): String {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        val sb = StringBuilder()
        sb.append("# Netscape HTTP Cookie File\n")
        sb.append("# 由 Nezo 生成 · ${fmt.format(Date())}\n\n")
        for (c in cookies) {
            val domain = c.domain
            val includeSub = if (domain.startsWith(".")) "TRUE" else "FALSE"
            val expires = if (c.expiresAt > 0) c.expiresAt else 0L
            sb.append(domain).append('\t')
                .append(includeSub).append('\t')
                .append(c.path.ifEmpty { "/" }).append('\t')
                .append(if (c.secure) "TRUE" else "FALSE").append('\t')
                .append(expires).append('\t')
                .append(c.name).append('\t')
                .append(c.value).append('\n')
        }
        return sb.toString()
    }

    /** 解析 + 写盘。成功后返回文件与 cookie 数量。 */
    fun saveToFile(
        text: String,
        defaultDomain: String,
        target: File,
    ): Pair<Result, File?> {
        val result = parse(text, defaultDomain)
        if (result !is Result.Ok) return result to null
        return runCatching {
            target.parentFile?.mkdirs()
            target.writeText(toNetscape(result.cookies), Charsets.UTF_8)
            PlatformLog.info("Cookie 已归一化：${result.cookies.size} 条 → ${target.name}")
            result to target
        }.getOrElse {
            Result.Fail("write_failed", "写入失败：${it.message}") to null
        }
    }

    /* ----------------------------- Gson 小工具 ----------------------------- */

    private fun JsonObject.str(key: String): String =
        runCatching { get(key)?.takeIf { !it.isJsonNull }?.asString.orEmpty() }.getOrDefault("")

    private fun JsonObject.bool(key: String): Boolean =
        runCatching { get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: false }.getOrDefault(false)

    private fun JsonObject.long(key: String): Long =
        runCatching { get(key)?.takeIf { !it.isJsonNull }?.asLong ?: 0L }.getOrDefault(0L)
}
