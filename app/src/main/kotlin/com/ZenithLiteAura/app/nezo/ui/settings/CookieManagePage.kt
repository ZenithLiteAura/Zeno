package com.ZenithLiteAura.app.nezo.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.ZenithLiteAura.app.nezo.platform.cookie.CookieCodec
import com.ZenithLiteAura.app.nezo.platform.cookie.CookieStore
import com.ZenithLiteAura.app.nezo.ui.UiActions
import com.ZenithLiteAura.app.nezo.ui.pageContentPadding
import com.clipnest.core.AppSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * Cookie 管理页。
 *
 * 每个站点一张卡：状态（已配置 / 未配置 + 时间）+ 粘贴入口 + 清除。
 * 粘贴时自动识别 JSON / Header String / Netscape，失败给出**具体原因**（缺字段、行号）。
 */
@Composable
fun CookieManagePage(
    settings: AppSettings,
    actions: UiActions,
    onToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val cs = MiuixTheme.colorScheme

    // 每个站点展开的编辑框内容
    // 输入框内容：也改用单个 state（Map 在 LazyColumn item 内不可靠）
    var draft by remember { mutableStateOf("") }
    // 用单个可变字符串记录当前展开的站点，比 Map 更可靠（Map 在 LazyColumn item 内不易触发重组）
    var expandedKey by remember { mutableStateOf<String?>(null) }
    // 切换站点时清空输入
    androidx.compose.runtime.LaunchedEffect(expandedKey) { draft = "" }
    var refreshTick by remember { mutableStateOf(0) }
    var showSites by remember { mutableStateOf(false) }

    // 清除 Cookie 的二次确认：弹窗出现后必须等 3 秒才能点确认，避免误触
    var pendingClear by remember { mutableStateOf<CookieStore.Site?>(null) }
    var clearCountdown by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(pendingClear) {
        if (pendingClear == null) return@LaunchedEffect
        clearCountdown = CLEAR_COOLDOWN_SECONDS
        while (clearCountdown > 0) {
            kotlinx.coroutines.delay(1_000)
            clearCountdown -= 1
        }
    }
    // yt-dlp 支持的站点清单：首次展开时才加载（约 100~200ms）
    var sites by remember { mutableStateOf<List<String>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(showSites) {
        if (showSites && sites.isEmpty()) {
            sites = with(kotlinx.coroutines.Dispatchers.IO) {
                com.ZenithLiteAura.app.nezo.platform.ytdlp.YtDlpBridge.listSites(context)
            }
        }
    }

    // 内置浏览器登录返回：成功则刷新列表并收起编辑区
    val cookieLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val ok = result.data?.getBooleanExtra(
            com.ZenithLiteAura.app.nezo.platform.cookie.CookieLoginActivity.EXTRA_RESULT_OK,
            false,
        ) ?: false
        val count = result.data?.getIntExtra(
            com.ZenithLiteAura.app.nezo.platform.cookie.CookieLoginActivity.EXTRA_RESULT_COUNT,
            0,
        ) ?: 0
        val msg = result.data?.getStringExtra(
            com.ZenithLiteAura.app.nezo.platform.cookie.CookieLoginActivity.EXTRA_RESULT_MSG,
        ).orEmpty()
        if (ok) {
            refreshTick++
            expandedKey = null
            onToast(if (msg.isNotEmpty()) msg else "已保存 $count 条")
        } else if (msg.isNotEmpty() && msg != "已取消") {
            onToast(msg)
        }
    }

    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    // 触碰 refreshTick 触发重组刷新
    @Suppress("UNUSED_EXPRESSION")
    refreshTick

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic(),
        contentPadding = pageContentPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "cookie-head") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(
                    text = "需要登录的作品，先配置对应站点的 Cookie。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))
                // 动态列出 yt-dlp 支持的全部站点（1200+），不写死
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showSites = !showSites }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (sites.isEmpty()) "支持的站点" else "支持 ${sites.size} 个站点",
                                style = MiuixTheme.textStyles.headline1,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (showSites) "收起" else "展开",
                                style = MiuixTheme.textStyles.footnote1,
                                color = cs.primary,
                            )
                        }
                        if (showSites && sites.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = sites.joinToString(" · "),
                                style = MiuixTheme.textStyles.footnote2,
                                color = cs.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }

        CookieStore.Site.entries.forEach { site ->
            item(key = "site-" + site.key) {
            // 依赖 refreshTick：保存/清除后本 item 必须跟着重组，否则状态还是旧的
            val has = remember(refreshTick, site) { CookieStore.has(context, site) }
            val savedAt = remember(refreshTick, site) { CookieStore.savedAt(context, site) }
            val isOpen = expandedKey == site.key

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    // 标题行
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (site.usesYtDlp) {
                                    Modifier.clickable {
                                        expandedKey = if (isOpen) null else site.key
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = site.label,
                                style = MiuixTheme.textStyles.headline1,
                                color = cs.onSurface,
                            )
                            Text(
                                text = when {
                                    has && savedAt > 0 -> "已配置 · ${fmt.format(Date(savedAt))}"
                                    has -> "已配置"
                                    else -> if (site.usesYtDlp) "未配置" else "抖音走原生解析，无需配置"
                                },
                                style = MiuixTheme.textStyles.footnote2,
                                color = if (has) cs.primary else cs.onSurfaceVariantSummary,
                            )
                        }
                        if (site.usesYtDlp) {
                            TextButton(
                                text = if (isOpen) "收起" else "配置",
                                onClick = { expandedKey = if (isOpen) null else site.key },
                                minWidth = 0.dp,
                                minHeight = 36.dp,
                                textStyle = MiuixTheme.textStyles.footnote1,
                            )
                        }
                    }

                    // 展开：输入框 + 按钮
                    if (isOpen && site.usesYtDlp) {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            Text(
                                text = "支持 JSON / Header String / Netscape 三种格式，粘贴后自动识别",
                                style = MiuixTheme.textStyles.footnote2,
                                color = cs.onSurfaceVariantSummary,
                            )
                            Spacer(Modifier.height(6.dp))
                            TextField(
                                value = draft,
                                onValueChange = { draft = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = "粘贴 Cookie",
                                singleLine = false,
                                maxLines = 8,
                            )
                            Spacer(Modifier.height(8.dp))
                            // 方式 B：内置浏览器登录后自动提取 Cookie
                            Button(
                                onClick = {
                                    val act = context as? android.app.Activity
                                    if (act == null) {
                                        onToast("无法打开浏览器")
                                        return@Button
                                    }
                                    cookieLauncher.launch(
                                        com.ZenithLiteAura.app.nezo.platform.cookie.CookieLoginActivity
                                            .intent(act, site),
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                                colors = ButtonDefaults.buttonColors(
                                    color = cs.secondaryContainer,
                                    contentColor = cs.onSecondaryContainer,
                                ),
                            ) {
                                Text("在应用内登录并自动获取", style = MiuixTheme.textStyles.button)
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val clip = clipboard.getText()?.text.orEmpty()
                                        if (clip.isBlank()) {
                                            onToast("剪贴板是空的")
                                        } else {
                                            draft = clip
                                        }
                                    },
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        color = cs.secondaryContainer,
                                        contentColor = cs.onSecondaryContainer,
                                    ),
                                ) {
                                    Text("读剪贴板", style = MiuixTheme.textStyles.footnote1)
                                }
                                Button(
                                    onClick = {
                                        val text = draft
                                        when (val r = CookieStore.savePasted(context, site, text)) {
                                            is CookieCodec.Result.Ok -> {
                                                refreshTick++
                                                draft = ""
                                                expandedKey = null
                                                onToast("已保存 ${r.cookies.size} 条（${r.format.label}）")
                                            }
                                            is CookieCodec.Result.Fail -> {
                                                onToast(r.message + if (r.hint.isNotEmpty()) "：${r.hint}" else "")
                                            }
                                        }
                                    },
                                     modifier = Modifier.weight(1f).height(42.dp),
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) {
                                    Text("校验并保存", style = MiuixTheme.textStyles.footnote1)
                                }
                                // 清除：排在同一个按钮行里，危险色区分。
                                // 只在已配置时出现，此时整行正好填满，不会缩成一角。
                                if (has) {
                                    Button(
                                        onClick = { pendingClear = site },
                                        modifier = Modifier.weight(0.75f).height(42.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            color = cs.secondaryContainer,
                                            contentColor = cs.error,
                                        ),
                                    ) {
                                        Text("清除", style = MiuixTheme.textStyles.footnote1)
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
            }
        }

        item(key = "foot") { Spacer(Modifier.height(8.dp)) }
    }

    // ── 清除确认弹窗：倒计时结束前「确认清除」不可点 ──────────────────────
    val clearTarget = pendingClear
    if (clearTarget != null) {
        OverlayDialog(
            show = true,
            title = "清除 ${clearTarget.label} 的 Cookie？",
            // 点外部 / 返回键 = 取消（安全方向）
            onDismissRequest = { pendingClear = null },
        ) {
            Column {
                Text(
                    text = "清除后需要重新登录才能继续解析该站点的作品。",
                    style = MiuixTheme.textStyles.body1,
                    color = cs.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        CookieStore.clear(context, clearTarget)
                        refreshTick++
                        pendingClear = null
                        onToast("已清除")
                    },
                    enabled = clearCountdown == 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .heightIn(min = 44.dp),
                    colors = ButtonDefaults.buttonColors(
                        color = cs.error,
                        contentColor = cs.onError,
                    ),
                ) {
                    Text(
                        text = if (clearCountdown > 0) "确认清除（${clearCountdown}s）" else "确认清除",
                        style = MiuixTheme.textStyles.button,
                    )
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    text = "取消",
                    onClick = { pendingClear = null },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .heightIn(min = 44.dp),
                    colors = ButtonDefaults.textButtonColors(
                        color = cs.secondaryContainer,
                        textColor = cs.onSecondaryContainer,
                    ),
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** 清除 Cookie 前的强制等待秒数（防误触）。 */
private const val CLEAR_COOLDOWN_SECONDS = 3
