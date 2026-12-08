package com.ZenithLiteAura.app.nezo.platform.cookie

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import com.ZenithLiteAura.app.nezo.ui.theme.ClipNestTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 内置浏览器登录，用于**自动提取站点 Cookie**（方式 B）。
 *
 * 流程：
 * 1. 打开站点首页（移动版），用户在 WebView 里正常登录
 * 2. 用户点底部「已登录，保存」→ 从 [CookieManager] 读出该站点所有 Cookie
 * 3. 归一化成 Netscape 写入 [CookieStore]，回传结果给设置页
 *
 * 注意：
 * - 必须等页面加载完成后再取，否则 HttpOnly 的 SESSDATA 可能还没写入
 * - WebView 的 CookieManager 会带上 `#HttpOnly_` 标记的 cookie，需正确识别
 * - **自定义 scheme（xhsdiscover:// weixin:// 等）必须拦截**，否则 WebView 会抛
 *   `net::ERR_UNKNOWN_URL_SCHEME` 并显示原生错误页
 */
class CookieLoginActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SITE = "site"
        const val EXTRA_RESULT_OK = "ok"
        const val EXTRA_RESULT_COUNT = "count"
        const val EXTRA_RESULT_MSG = "msg"

        /** 电脑版 UA：小红书等站点的登录入口只在桌面版页面出现 */
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        fun intent(activity: android.app.Activity, site: CookieStore.Site): Intent =
            Intent(activity, CookieLoginActivity::class.java).putExtra(EXTRA_SITE, site.key)
    }

    private lateinit var site: CookieStore.Site
    private var webView: WebView? = null

    // 顶栏/状态行/进度条要跟随 WebView 变化，用 state 触发重组
    private var currentHost by mutableStateOf("")
    private var loadProgress by mutableFloatStateOf(0f)
    private var loading by mutableStateOf(true)

    /** 原始（移动版）UA，切回手机版时恢复用 */
    private var mobileUa: String = ""

    /** 是否处于电脑版 UA 模式 */
    private var desktopMode by mutableStateOf(false)

    /**
     * 是否给用户 UA 切换入口。
     *
     * 小红书不提供：它的移动版页面既**没有登录入口**，又会被小红书判定为
     * 不支持的浏览器而显示「页面不见了」，切过去只会添乱，所以固定电脑版。
     */
    private val showUaToggle: Boolean
        get() = site != CookieStore.Site.Xiaohongshu

    /**
     * 切换 UA。
     *
     * 小红书等站点的**移动版页面没有登录入口**，必须用电脑版 UA 才能看到登录按钮，
     * 所以这里给用户一个手动开关。
     *
     * 切换后：如果当前停在首页/错误页就换成该模式对应的首页，否则原地刷新，
     * 这样切换 UA 不会把用户从正在看的页面踢走。
     */
    private fun toggleUserAgent() {
        val view = webView ?: return
        val previousHome = webUrl()
        desktopMode = !desktopMode
        runCatching {
            view.settings.userAgentString = if (desktopMode) DESKTOP_UA else mobileUa
            // 电脑版页面很宽，开双指缩放才能看清登录按钮（缩放控件本身不显示）
            view.settings.setSupportZoom(desktopMode)
            view.settings.builtInZoomControls = desktopMode
            view.settings.displayZoomControls = false
        }
        val current = view.url.orEmpty()
        val atHome = current.isBlank() ||
            current.contains("/404") ||
            current.trimEnd('/') == previousHome.trimEnd('/')
        if (atHome) {
            view.loadUrl(webUrl())
        } else {
            view.reload()
        }
        PlatformLog.info("CookieLogin[${site.key}] UA 切换为 ${if (desktopMode) "电脑版" else "手机版"}")
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        site = CookieStore.Site.of(intent.getStringExtra(EXTRA_SITE).orEmpty())
        // 小红书的移动版页面**没有登录入口**，只有电脑版网页才有登录按钮，
        // 所以这个站点默认就用电脑版 UA；其余站点保持移动版（排版更适合手机）。
        desktopMode = site == CookieStore.Site.Xiaohongshu
        enableEdgeToEdge()

        // 返回键：WebView 能后退就先后退，避免一下退出登录页
        onBackPressedDispatcher.addCallback(this) {
            val view = webView
            if (view != null && view.canGoBack()) view.goBack() else finish()
        }

        // 先清掉旧 Cookie，避免上次登录残留让「登录失败」难以排查。
        // 这个 WebView 只服务本次登录，清空全局 Cookie 不会影响用户其它站点。
        // 旧写法「按 probeUrl 读、往 webUrl 写」域名不一致，实际清不掉，这里改掉。
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }

        setContent {
            ClipNestTheme {
                CookieLoginScreen(
                    title = "登录 ${site.label}",
                    host = currentHost,
                    loading = loading,
                    progress = loadProgress,
                    desktopMode = desktopMode,
                    showUaToggle = showUaToggle,
                    onBack = { finishWith(false, 0, "已取消") },
                    onRefresh = { webView?.reload() },
                    onToggleUa = { toggleUserAgent() },
                    onSave = { extractAndSave() },
                    onCancel = { finishWith(false, 0, "已取消") },
                    webViewFactory = { createWebView() },
                )
            }
        }
    }

    /** 建 WebView：所有配置与回调集中在这里。 */
    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(this)
        // 先记住系统默认（移动版）UA，切回手机版时要用
        if (mobileUa.isEmpty()) mobileUa = view.settings.userAgentString.orEmpty()

        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // 让页面按移动版渲染，避免桌面版在小屏上缩成一团
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        // 初始就是电脑版时（如小红书），立刻套上桌面 UA 并开缩放
        if (desktopMode) {
            view.settings.userAgentString = DESKTOP_UA
            view.settings.setSupportZoom(true)
            view.settings.builtInZoomControls = true
            view.settings.displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)

        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                loadProgress = newProgress / 100f
                loading = newProgress in 1..99
            }
        }

        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                loading = false
                currentHost = hostOf(url.orEmpty())
            }

            /**
             * 自定义 scheme 必须拦截并返回 true：
             * 交给 WebView 处理会抛 `net::ERR_UNKNOWN_URL_SCHEME` 并显示原生错误页。
             */
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.startsWith("http://") || url.startsWith("https://")) return false
                // 非 http(s)：尝试交给外部 App 打开；没人接就静默忽略，页面停在原地
                runCatching {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                return true
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                super.onReceivedError(view, request, error)
                // 只更新状态行，不让 WebView 显示原生错误页
                if (request?.isForMainFrame == true) {
                    loading = false
                    currentHost = "加载失败，请检查网络后点右上角刷新"
                }
            }
        }

        webView = view
        view.loadUrl(webUrl())
        return view
    }

    /** 只取 host，完整 URL 太长会挤掉标题。 */
    private fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url

    /** 该站点的登录页。 */
    private fun webUrl(): String = when (site) {
        CookieStore.Site.Bilibili -> "https://m.bilibili.com/"
        // 小红书的移动版没有 `/` 首页（会 404），移动版要用 /explore
        CookieStore.Site.Xiaohongshu ->
            if (desktopMode) "https://www.xiaohongshu.com/" else "https://www.xiaohongshu.com/explore"
        CookieStore.Site.Kuaishou -> "https://m.kuaishou.com/"
        CookieStore.Site.Youtube -> "https://m.youtube.com/"
        CookieStore.Site.Twitter -> "https://x.com/"
        CookieStore.Site.Instagram -> "https://www.instagram.com/"
        CookieStore.Site.Douyin -> "https://m.douyin.com/"
        CookieStore.Site.Generic -> "https://www.bilibili.com/"
    }

    /**
     * 从 CookieManager 取出该站点的所有 cookie。
     *
     * WebView 的 CookieManager 按「站点根 URL」查询；不同站点根域不同，
     * 这里用站点域名拼一个 https URL 去查，再补齐父域。
     */
    private fun extractAndSave() {
        val cm = CookieManager.getInstance()
        cm.flush()

        val hosts = buildList {
            val base = site.domain.trimStart('.')
            if (base.isNotEmpty()) {
                add("https://$base/")
                add("https://m.$base/")
                add("https://www.$base/")
                add("https://passport.$base/")
            }
            add(webUrl())
        }.distinct()

        val collected = LinkedHashMap<String, CookieCodec.Cookie>()
        for (url in hosts) {
            val raw = runCatching { cm.getCookie(url) }.getOrNull().orEmpty()
            if (raw.isBlank()) continue
            for (pair in raw.split(";")) {
                val trimmed = pair.trim()
                if (trimmed.isEmpty()) continue
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val name = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (name.isEmpty() || value.isEmpty()) continue
                // 归属到站点主域，保证 yt-dlp 能带上
                val host = runCatching { java.net.URI(url).host }.getOrNull() ?: site.domain
                collected["${host}|$name"] = CookieCodec.Cookie(
                    domain = host,
                    name = name,
                    value = value,
                    path = "/",
                    secure = url.startsWith("https"),
                    expiresAt = 0L,
                )
            }
        }

        if (collected.isEmpty()) {
            Toast.makeText(this, "没有拿到 Cookie，请确认已登录成功", Toast.LENGTH_LONG).show()
            return
        }

        // 关键校验：至少要有会话类 Cookie，否则说明没登录成功。
        // 各站点的会话 cookie 名不同，这里按站点特征cookie 名统一识别：
        //   B站 SESSDATA / 小红书 web_session / 抖音 sessionid / YouTube SID 等
        val keys = collected.values.map { it.name }.toSet()
        val sessionMarkers = listOf(
            "SESSDATA",      // B站
            "web_session",   // 小红书
            "a1",            // 小红书设备标识（登录后才有值）
            "sessionid",     // 抖音 / 通用
            "sessionid_ss",
            "auth_token",    // X
            "c_user",        // Facebook
            "SID", "HSID", "SSID", // Google
        )
        val hasSession = sessionMarkers.any { keys.contains(it) }

        val ok = CookieStore.saveCookies(this, site, collected.values.toList())
        if (!ok) {
            finishWith(false, 0, "写入失败")
            return
        }

        val msg = if (hasSession) {
            "已保存 ${collected.size} 条"
        } else {
            "已保存 ${collected.size} 条，但没检测到登录凭证，可能还没登录成功"
        }
        PlatformLog.info("CookieLogin[${site.key}] $msg")
        finishWith(true, collected.size, msg)
    }

    private fun finishWith(ok: Boolean, count: Int, msg: String) {
        runCatching { CookieManager.getInstance().flush() }
        setResult(
            if (ok) RESULT_OK else RESULT_CANCELED,
            Intent().apply {
                putExtra(EXTRA_RESULT_OK, ok)
                putExtra(EXTRA_RESULT_COUNT, count)
                putExtra(EXTRA_RESULT_MSG, msg)
            },
        )
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onDestroy() {
        runCatching {
            webView?.let { view ->
                (view.parent as? ViewGroup)?.removeView(view)
                view.stopLoading()
                view.destroy()
            }
        }
        webView = null
        super.onDestroy()
    }
}

/**
 * 登录页 UI（MiUiX 风格，与设置/下载页同一套视觉语言）。
 *
 * 结构：顶栏（返回 / 标题 / 刷新）→ 状态行 + 进度条 → WebView → 底部操作。
 */
@Composable
private fun CookieLoginScreen(
    title: String,
    host: String,
    loading: Boolean,
    progress: Float,
    desktopMode: Boolean,
    showUaToggle: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleUa: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    webViewFactory: () -> WebView,
) {
    val cs = MiuixTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ── 顶栏 ──────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = MiuixIcons.Close,
                    contentDescription = "返回",
                    tint = cs.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = title,
                style = MiuixTheme.textStyles.headline1,
                color = cs.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            // UA 切换：有些站点只有电脑版页面才有登录按钮
            if (showUaToggle) {
                TextButton(
                    text = if (desktopMode) "手机版" else "电脑版",
                    onClick = onToggleUa,
                    minWidth = 0.dp,
                    minHeight = 36.dp,
                    textStyle = MiuixTheme.textStyles.footnote1,
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = MiuixIcons.Refresh,
                    contentDescription = "刷新",
                    tint = cs.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // ── 状态行 + 进度条 ────────────────────────────────────
        Text(
            text = host.ifBlank { "在下方页面完成登录，然后点底部「已登录，保存」" },
            style = MiuixTheme.textStyles.footnote2,
            color = cs.onSurfaceVariantSummary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        // 固定 3dp 高度，加载中才显示内容，避免顶栏抖动
        Box(modifier = Modifier.fillMaxWidth().height(3.dp)) {
            if (loading) {
                LinearProgressIndicator(
                    progress = progress,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // ── WebView ───────────────────────────────────────────
        AndroidView(
            factory = { webViewFactory() },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        // ── 底部操作 ──────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onSave,
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text("已登录，保存", style = MiuixTheme.textStyles.button)
            }
            TextButton(
                text = "取消",
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                colors = ButtonDefaults.textButtonColors(
                    color = cs.secondaryContainer,
                    textColor = cs.onSecondaryContainer,
                ),
            )
        }
    }
}
