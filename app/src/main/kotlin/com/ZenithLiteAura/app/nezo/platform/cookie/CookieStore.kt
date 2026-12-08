package com.ZenithLiteAura.app.nezo.platform.cookie

import android.content.Context
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import java.io.File

/**
 * 站点 Cookie 仓库：按平台键持久化归一化后的 Netscape 文件。
 *
 * 存储位置：`filesDir/cookies/<key>.txt`
 * - 两种写入方式（手动粘贴 / 内置浏览器）都落到同一份文件，yt-dlp 只认这里
 * - 平台键与 [com.clipnest.core.platform.PlatformResolvers] 的 id 对应
 */
object CookieStore {

    /**
     * 该站点对 Cookie 的依赖程度，用于首次解析时的弹窗文案。
     *
     * - [NONE]    原生解析，不需要 Cookie（抖音）
     * - [REQUIRED] 多数作品必须登录才能下载
     * - [QUALITY] 不登录也能下，但登录后才有更高画质
     * - [UNKNOWN] 通用兜底：部分站点需要登录，登录后画质可能更好
     */
    enum class CookieNeed { NONE, REQUIRED, QUALITY, UNKNOWN }

    /** 支持的站点。`domain` 用于解析时补全缺失的 domain。 */
    enum class Site(
        val key: String,
        val label: String,
        val domain: String,
        /** 该站点是否走 yt-dlp（抖音走原生解析，不需要 Cookie 给 yt-dlp） */
        val usesYtDlp: Boolean,
        val cookieNeed: CookieNeed,
    ) {
        Douyin("douyin", "抖音", ".douyin.com", false, CookieNeed.NONE),
        Bilibili("bilibili", "哔哩哔哩", ".bilibili.com", true, CookieNeed.QUALITY),
        Xiaohongshu("xiaohongshu", "小红书", ".xiaohongshu.com", true, CookieNeed.REQUIRED),
        Kuaishou("kuaishou", "快手", ".kuaishou.com", true, CookieNeed.REQUIRED),
        Youtube("youtube", "YouTube", ".youtube.com", true, CookieNeed.QUALITY),
        Twitter("twitter", "X / Twitter", ".x.com", true, CookieNeed.QUALITY),
        Instagram("instagram", "Instagram", ".instagram.com", true, CookieNeed.REQUIRED),
        Generic("generic", "通用（其他站点）", "", true, CookieNeed.UNKNOWN);

        companion object {
            fun of(key: String): Site = entries.firstOrNull { it.key == key } ?: Generic
        }
    }

    private fun dir(context: Context): File =
        File(context.filesDir, "cookies").apply { mkdirs() }

    fun fileFor(context: Context, site: Site): File = File(dir(context), "${site.key}.txt")

    /** 保存用户粘贴的内容（自动识别三种格式）。 */
    fun savePasted(
        context: Context,
        site: Site,
        text: String,
    ): CookieCodec.Result {
        val target = fileFor(context, site)
        val (result, written) = CookieCodec.saveToFile(
            text = text,
            defaultDomain = site.domain,
            target = target,
        )
        if (result is CookieCodec.Result.Ok && written != null) {
            PlatformLog.info("Cookie[${site.key}] 已保存 ${result.cookies.size} 条（${result.format.label}）")
        }
        return result
    }

    /** 内置浏览器拿到原始 cookie 列表后直接写盘。 */
    fun saveCookies(
        context: Context,
        site: Site,
        cookies: List<CookieCodec.Cookie>,
    ): Boolean = runCatching {
        val target = fileFor(context, site)
        target.parentFile?.mkdirs()
        target.writeText(CookieCodec.toNetscape(cookies), Charsets.UTF_8)
        PlatformLog.info("Cookie[${site.key}] 浏览器登录已保存 ${cookies.size} 条")
        true
    }.getOrElse {
        PlatformLog.warn("Cookie[${site.key}] 写入失败：${it.message}")
        false
    }

    fun has(context: Context, site: Site): Boolean =
        fileFor(context, site).let { it.isFile && it.length() > 0 }

    /** 最近一次写入时间（0 = 没有）。 */
    fun savedAt(context: Context, site: Site): Long =
        fileFor(context, site).takeIf { it.isFile }?.lastModified() ?: 0L

    fun clear(context: Context, site: Site) {
        runCatching { fileFor(context, site).delete() }
        PlatformLog.info("Cookie[${site.key}] 已清除")
    }

    /** 给 yt-dlp 用的文件；没有配置时返回 null。 */
    fun ytDlpCookieFile(context: Context, site: Site): File? =
        fileFor(context, site).takeIf { it.isFile && it.length() > 0 }

    /**
     * 把已保存的 Netscape 文件转成 **HTTP Cookie 请求头**（`a=1; b=2`）。
     *
     * 原生解析器（如小红书）要自己发 HTTP 请求，需要这个格式。
     * 只保留与 [site] 主域匹配的 cookie，避免把无关域名的值也发出去。
     */
    fun cookieHeader(context: Context, site: Site): String {
        val file = fileFor(context, site).takeIf { it.isFile && it.length() > 0 } ?: return ""
        val mainDomain = site.domain.trimStart('.').lowercase()
        val parts = ArrayList<String>()
        for (line in file.readLines()) {
            val text = line.trim()
            if (text.isEmpty()) continue
            val work = if (text.startsWith("#HttpOnly_")) text.removePrefix("#HttpOnly_") else text
            if (work.startsWith("#")) continue
            val f = work.split('\t')
            if (f.size < 7) continue
            val domain = f[0].trimStart('.').lowercase()
            // 主域或子域才带上
            if (mainDomain.isNotEmpty() &&
                domain != mainDomain &&
                !domain.endsWith(".$mainDomain")
            ) {
                continue
            }
            val name = f[5]
            val value = f[6]
            if (name.isEmpty()) continue
            parts += "$name=$value"
        }
        return parts.joinToString("; ")
    }
}
