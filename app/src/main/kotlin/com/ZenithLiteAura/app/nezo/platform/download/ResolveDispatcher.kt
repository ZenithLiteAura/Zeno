package com.ZenithLiteAura.app.nezo.platform.download

import android.content.Context
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import com.ZenithLiteAura.app.nezo.platform.xhs.XhsResolver
import com.ZenithLiteAura.app.nezo.platform.ytdlp.YtDlpResolver
import com.clipnest.core.douyin.DouyinWork
import com.clipnest.core.platform.PlatformResolvers

/**
 * 全 App 唯一的「作品解析入口」。
 *
 * 背景：解析曾有两套实现——手动解析走这里的分流逻辑，而自动下载（Shizuku 后台收录触发）
 * 直接调 [PlatformResolvers]，于是同一篇小红书作品在两条路上结果不同：
 * 自动下载走 core 的 `XiaohongshuResolver`，图片给的是 http 地址，被 Android 的
 * 明文流量策略拦下（`Cleartext HTTP traffic not permitted`），整批下载失败。
 *
 * 现在两条路都只走这个对象，分流规则只有一份：
 * - **抖音** → core 原生解析器（不依赖 Cookie）
 * - **小红书** → [XhsResolver]（yt-dlp 的 XiaoHongShu 解析器已失效）；失败再回退 yt-dlp
 * - **其余** → [YtDlpResolver] 内嵌 yt-dlp
 */
object ResolveDispatcher {

    private val URL_REGEX = Regex("""https?://[^\s\u4e00-\u9fff"'<>]+""")

    /** 从一段分享文案里取第一个链接；没有就原样返回输入。 */
    fun extractUrl(input: String): String =
        URL_REGEX.find(input)?.value ?: input

    /**
     * 解析作品。
     *
     * @param useCookie false 时全程不带 Cookie（用户在「是否使用 Cookie」里选了「不用」）
     */
    fun resolve(context: Context, input: String, useCookie: Boolean = true): DouyinWork {
        val app = context.applicationContext

        // 抖音：core 原生解析，跟 Cookie 无关
        val native = PlatformResolvers.pick(input)?.takeIf { it.id == "douyin" }
        if (native != null) {
            return PlatformResolvers.resolve(input).toDouyinWork()
        }

        val url = extractUrl(input)

        // 小红书：先走原生，失败再给 yt-dlp 一次机会
        if (XhsResolver.supports(url)) {
            val xhs = XhsResolver.resolve(app, url)
            if (xhs.ok) return xhs.toDouyinWork()

            val viaYtDlp = YtDlpResolver.resolve(app, url, "ytdlp", useCookie).toDouyinWork()
            // 两边都失败时保留原生给出的更准确错误
            return if (viaYtDlp.ok) viaYtDlp else xhs.toDouyinWork()
        }

        PlatformLog.info("解析分流：非抖音/小红书，交给 yt-dlp（useCookie=$useCookie）")
        return YtDlpResolver.resolve(app, url, "ytdlp", useCookie).toDouyinWork()
    }
}
