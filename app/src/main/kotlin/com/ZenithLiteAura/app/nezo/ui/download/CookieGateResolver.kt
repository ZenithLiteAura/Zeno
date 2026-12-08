package com.ZenithLiteAura.app.nezo.ui.download

import com.ZenithLiteAura.app.nezo.platform.cookie.CookieStore
import com.ZenithLiteAura.app.nezo.platform.ytdlp.YtDlpResolver
import com.clipnest.core.AppSettings

/**
 * 首次解析某平台时的 Cookie 询问（纯逻辑，不含 Compose，便于单独验证）。
 *
 * 规则：
 * - 抽不出 URL / 抖音（原生解析）/ 该平台已决策 → 直接解析
 * - 其余 → 先弹窗，用户选完再解析；选择写进 [AppSettings.cookieDecisions]，同平台不再问
 */
object CookieGateResolver {

    /** 决策值：使用 Cookie / 不使用 Cookie */
    const val DECISION_USE = "use"
    const val DECISION_SKIP = "skip"

    /** 弹窗需要的全部信息（弹窗本身不再做判断）。 */
    data class Request(
        val site: CookieStore.Site,
        val need: CookieStore.CookieNeed,
        val hasCookie: Boolean,
    )

    sealed interface Gate {
        /** 直接解析；[useCookie] 决定本次是否带 Cookie */
        data class Go(val useCookie: Boolean) : Gate

        /** 先弹窗；用户选完由调用方继续 */
        data class Ask(val request: Request) : Gate
    }

    private val URL_REGEX = Regex("""https?://[^\s\u4e00-\u9fff"'<>]+""")

    /** 从输入里取出第一个 http(s) 链接；没有返回 null。 */
    fun extractUrl(input: String): String? =
        URL_REGEX.find(input)?.value?.takeIf { it.isNotBlank() }

    /**
     * 判断这次解析要不要先问用户。
     *
     * @param input 用户粘贴的链接或分享文案
     * @param settings 当前设置（读 [AppSettings.cookieDecisions]）
     * @param hasCookie 该站点是否已配置 Cookie（供弹窗决定按钮文案）
     */
    fun decide(input: String, settings: AppSettings, hasCookie: (CookieStore.Site) -> Boolean): Gate {
        val url = extractUrl(input)
            // 抽不出链接：交给原有的错误提示，不弹窗
            ?: return Gate.Go(useCookie = true)

        val site = YtDlpResolver.siteFor(url)
        // 抖音走原生解析，跟 Cookie 无关
        if (!site.usesYtDlp) return Gate.Go(useCookie = true)

        return when (settings.cookieDecisions[site.key]) {
            DECISION_USE -> Gate.Go(useCookie = true)
            DECISION_SKIP -> Gate.Go(useCookie = false)
            // 尚未决策：先问
            else -> Gate.Ask(Request(site, site.cookieNeed, hasCookie(site)))
        }
    }

    /** 写入决策（返回新的 Map，调用方交给 updateSettings）。 */
    fun withDecision(current: Map<String, String>, site: CookieStore.Site, use: Boolean): Map<String, String> =
        current + (site.key to if (use) DECISION_USE else DECISION_SKIP)
}
