package com.ZenithLiteAura.app.nezo.platform.ytdlp

import android.content.Context
import com.clipnest.core.platform.MediaQuality
import com.clipnest.core.platform.MediaWork
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import com.ZenithLiteAura.app.nezo.platform.cookie.CookieStore

/**
 * 把 yt-dlp 的解析结果适配成 [MediaWork]。
 *
 * 分流规则（与用户需求一致）：
 * - **抖音** → 仍然走 Kotlin 原生 `DouyinPlatformResolver`，本类不参与
 * - **其他平台** → 默认走这里
 */
object YtDlpResolver {

    /**
     * 已知需要单独 Cookie 的站点（按主域名匹配）。
     *
     * 其余站点一律用「通用」Cookie；yt-dlp 支持 1200+ 站点，
     * 不在这里逐个列举，站点名由 [YtDlpBridge.matchSite] 动态识别。
     */
    private val siteByHost: List<Pair<(String) -> Boolean, CookieStore.Site>> = listOf(
        // 抖音必须先匹配：它走原生解析、不该弹 Cookie 询问
        { h: String -> h == "douyin.com" || h.endsWith(".douyin.com") || h == "iesdouyin.com" || h.endsWith(".iesdouyin.com") } to CookieStore.Site.Douyin,
        { h: String -> h == "bilibili.com" || h.endsWith(".bilibili.com") || h == "b23.tv" } to CookieStore.Site.Bilibili,
        { h: String -> h.endsWith("xiaohongshu.com") || h == "xhslink.com" } to CookieStore.Site.Xiaohongshu,
        { h: String -> h.endsWith("kuaishou.com") || h == "v.kuaishou.com" } to CookieStore.Site.Kuaishou,
        { h: String -> h.endsWith("youtube.com") || h == "youtu.be" } to CookieStore.Site.Youtube,
        { h: String -> h == "x.com" || h.endsWith(".x.com") || h == "twitter.com" || h.endsWith(".twitter.com") } to CookieStore.Site.Twitter,
        { h: String -> h.endsWith("instagram.com") } to CookieStore.Site.Instagram,
    )

    /** 该 URL 该用哪份 Cookie（未知站点用通用那份）。 */
    fun siteFor(url: String): CookieStore.Site {
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().orEmpty()
        return siteByHost.firstOrNull { it.first(host) }?.second ?: CookieStore.Site.Generic
    }

    /** 展示用的平台名：已知站点给中文名，其余直接用 yt-dlp 识别出的站点名。 */
    fun platformName(site: CookieStore.Site, matched: String?): String = when (site) {
        CookieStore.Site.Bilibili -> "哔哩哔哩"
        CookieStore.Site.Xiaohongshu -> "小红书"
        CookieStore.Site.Kuaishou -> "快手"
        CookieStore.Site.Youtube -> "YouTube"
        CookieStore.Site.Twitter -> "X"
        CookieStore.Site.Instagram -> "Instagram"
        CookieStore.Site.Douyin -> "抖音"
        CookieStore.Site.Generic -> matched?.takeIf { it.isNotBlank() } ?: "链接"
    }

    /**
     * 解析：调用内嵌 yt-dlp，映射成 [MediaWork]。
     *
     * @param useCookie false 时**全程不带 Cookie**（即使本地已配置），
     *   用于用户明确选择「不用 Cookie 直接解析」的场景。
     *
     * 失败时 [MediaWork.code] 会是：
     * `cookie_required` / `unavailable` / `unsupported` / `timeout` / `geo_blocked` /
     * `signature_failed` / `parse_failed` / `python_init_failed` / `python_call_failed`
     */
    fun resolve(
        context: Context,
        url: String,
        platform: String,
        useCookie: Boolean = true,
    ): MediaWork {
        val site = siteFor(url)
        // 用户选了「不用」就真的不读 Cookie 文件，避免配置了也照样带上
        val cookieFile = if (useCookie) CookieStore.ytDlpCookieFile(context, site) else null
        // 让 yt-dlp 自己说这是哪个站（支持 1200+ 站点，不写死）
        val matched = YtDlpBridge.matchSite(context, url)
        val displayName = platformName(site, matched)

        PlatformLog.info("yt-dlp 解析：$url（站点=$displayName，Cookie=${if (cookieFile != null) "有" else "无"}）")
        val result = YtDlpBridge.probe(context, url, cookieFile)

        if (!result.ok) {
            return MediaWork(
                ok = false,
                platform = platform,
                platformName = displayName,
                code = result.code,
                message = buildErrorMessage(result.code, result.message, displayName),
                source = url,
            )
        }

        val work = result.work ?: return MediaWork(
            ok = false,
            platform = platform,
            platformName = displayName,
            code = "no_media",
            message = "解析不到作品内容",
            source = url,
        )

        // 把 formats 转成清晰度列表：优先带视频轨且分辨率已知的
        val qualities = work.formats
            .asSequence()
            .filter { it.vcodec.isNotEmpty() && it.vcodec != "none" }
            .filter { it.height > 0 }
            .distinctBy { it.height }
            .sortedByDescending { it.height }
            .map { f ->
                MediaQuality(
                    label = "${f.height}p",
                    url = f.url,
                    // 体积：精确值 → yt-dlp 估算值 → 按码率×时长估算
                    size = estimateSize(f, work.duration),
                )
            }
            .toList()

        // 诊断：formats 总量 vs 过滤后档数，排查「只有一档」时能直接看出被哪步筛掉
        PlatformLog.info(
            "yt-dlp 格式：原始 ${work.formats.size} 条 → 清晰度 ${qualities.size} 档" +
                qualities.joinToString(prefix = " [", postfix = "]") { it.label }
        )

        // 直链优先：取最高清的那条，拿不到就用 directUrl
        // 优先用 Python 侧合并出的「带音轨」直链；它由 bestvideo+bestaudio 得到，
        // 避免 B站 1080p 分离流下载后没有声音。
        val best = qualities.firstOrNull()
        val videoUrl = work.directUrl.ifEmpty { best?.url.orEmpty() }

        // DASH 分离流：单独取音频轨，供下载时用 MediaMuxer 合并
        val audioUrl = if (videoUrl.isNotEmpty()) {
            runCatching {
                com.ZenithLiteAura.app.nezo.platform.ytdlp.YtDlpBridge
                    .videoAudioUrls(context, url, cookieFile)
                    ?.second.orEmpty()
            }.getOrDefault("")
        } else ""

        return MediaWork(
            ok = true,
            platform = platform,
            platformName = displayName,
            workId = work.id,
            type = if (videoUrl.isNotEmpty()) "video" else "image",
            title = work.title,
            author = work.uploader,
            videoUrl = videoUrl,
            videoQuality = best?.label.orEmpty(),
            videoSize = best?.size ?: 0L,
            videoAudioUrl = audioUrl,
            qualities = qualities,
            selectedQuality = best?.label.orEmpty(),
            coverUrl = work.thumbnail,
            source = work.webpageUrl.ifEmpty { url },
        )
    }

    private fun buildErrorMessage(code: String, raw: String, label: String): String = when (code) {        "cookie_required" ->
            "$label 需要登录才能解析。请到 设置 → 收录 → Cookie 管理 配置该站点的 Cookie。"
        "unavailable" -> "作品不可用（可能已删除或仅特定地区可见）"
        "unsupported" -> "暂不支持该链接"
        "timeout" -> "解析超时，请检查网络后重试"
        "geo_blocked" -> "该作品有地区限制"
        "signature_failed" -> "签名解析失败，可能需要更新解析组件或配置 Cookie"
        "python_init_failed" -> "解析组件初始化失败：$raw"
        else -> raw.ifEmpty { "解析失败" }
    }
}

/**
 * 估算某一档的体积。
 *
 * 优先级：yt-dlp 的精确值 → 它的估算值 → 用码率和时长算。
 * B站 这类站点的 `filesize` 常年为空，只有 `tbr`，所以最后一档兜底很重要；
 * 估算结果四舍五入到 0.1MB 量级，界面上标"约"。
 */
private fun estimateSize(f: YtDlpFormat, durationSec: Double): Long {
    if (f.filesize > 0) return f.filesize
    if (f.filesizeApprox > 0) return f.filesizeApprox
    if (f.tbr > 0 && durationSec > 1) {
        // tbr 单位是 kbit/s；÷8 得 KB/s，×1000 转字节，再乘时长
        return ((f.tbr * 1000.0 / 8.0) * durationSec).toLong()
    }
    return 0L
}
