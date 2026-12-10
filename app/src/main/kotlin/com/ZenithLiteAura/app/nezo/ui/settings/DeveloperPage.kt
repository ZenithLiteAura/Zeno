package com.ZenithLiteAura.app.nezo.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ZenithLiteAura.app.nezo.ui.warningTagColors
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ZenithLiteAura.app.nezo.platform.PlatformBridge
import com.ZenithLiteAura.app.nezo.platform.announce.Announcement
import com.ZenithLiteAura.app.nezo.platform.announce.AnnouncementRepo
import com.ZenithLiteAura.app.nezo.platform.dev.DevTools
import com.ZenithLiteAura.app.nezo.ui.ConfirmDialog
import com.ZenithLiteAura.app.nezo.ui.ConfirmState
import com.ZenithLiteAura.app.nezo.ui.MonoStyle
import com.ZenithLiteAura.app.nezo.ui.UiActions
import com.ZenithLiteAura.app.nezo.ui.announce.AnnouncementDialog
import com.ZenithLiteAura.app.nezo.ui.pageContentPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import com.ZenithLiteAura.app.nezo.ui.common.OptionCardGap
import com.ZenithLiteAura.app.nezo.ui.common.OptionCardRow
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.width
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsNavRow

private val ANNOUNCE_LEVELS = listOf(
    "info" to "info · 通知",
    "warning" to "warning · 警告",
    "critical" to "critical · 重要",
)

/**
 * 开发者选项（MiUiX 分组卡 + 图标行）。
 * 所有动作直接走 `platform.dev.DevTools` / `PlatformBridge`；UI 只负责收集输入与展示结果。
 */
@Composable
fun DeveloperPage(
    actions: UiActions,
    onToast: (String) -> Unit,
    onLocked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 公告测试
    var probeResults by remember { mutableStateOf<List<AnnouncementRepo.ProbeResult>?>(null) }
    var previewAnnouncement by remember { mutableStateOf<Announcement?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }

    // 发布公告表单
    var token by remember { mutableStateOf(DevTools.loadToken(context)) }
    var annId by remember { mutableStateOf("") }
    var annLevel by remember { mutableStateOf("info") }
    var titleZh by remember { mutableStateOf("") }
    var bodyZh by remember { mutableStateOf("") }
    var announceOnce by remember { mutableStateOf(true) }
    var levelPickerOpen by remember { mutableStateOf(false) }

    // 更新检查结果
    var updateResult by remember { mutableStateOf<String?>(null) }

    var confirm by remember { mutableStateOf<ConfirmState?>(null) }

    fun buildJson(): String = DevTools.buildJson(
        id = annId,
        level = annLevel,
        titleZh = titleZh,
        bodyZh = bodyZh,
        enabled = true,
        once = announceOnce,
    )

    /** 预览 / 立即弹出：拉线上公告（失败时把 4 条源明细展示出来）。 */
    fun previewOnline() {
        scope.launch {
            val result = withContext(Dispatchers.IO) { DevTools.previewOnline(context) }
            result.onSuccess { previewAnnouncement = it }
                .onFailure { previewError = it.message ?: "线上公告不可用" }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic(),
        contentPadding = pageContentPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 匿名统计：强制开启，只在这里留一个手动触发入口
        item(key = "dev-stats") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    text = "匿名统计（强制开启，仅聚合计数）",
                    style = MiuixTheme.textStyles.headline1,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "安装标识 / 应用版本 / Android 版本 / 机型 / 品牌 / 架构 / 语言。仅统计，不做画像。",
                    style = MiuixTheme.textStyles.footnote2,
                    color = cs.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        // 网络请求必须在子线程，否则主线程网络会抛异常（之前「失败」的原因）
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                com.ZenithLiteAura.app.nezo.platform.analytics.Analytics
                                    .reportNow(context)
                            }
                            onToast(r)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text("立即发送统计", style = MiuixTheme.textStyles.button)
                }
            }
        }


        // ── 公告 ──────────────────────────────────────────────
        item(key = "announce") {
            SettingsGroup("公告") {
                SettingsActionRow(
                    icon = MiuixIcons.Notes,
                    title = "测试拉取公告（逐源）",
                    value = "运行",
                    onClick = {
                        scope.launch {
                            probeResults = withContext(Dispatchers.IO) {
                                DevTools.probeAnnouncementSources()
                            }
                        }
                    },
                )
                SettingsActionRow(
                    icon = MiuixIcons.Share,
                    title = "预览公告弹窗",
                    value = "线上",
                    onClick = { previewOnline() },
                )
                SettingsActionRow(
                    icon = MiuixIcons.Refresh,
                    title = "重置公告已读",
                    value = "重置",
                    onClick = {
                        PlatformBridge.resetAnnouncementSeen(context)
                        onToast("已重置公告已读")
                    },
                )
            }
        }

        // ── 发布公告 ──────────────────────────────────────────
        item(key = "publish") {
            SettingsGroup("发布公告") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    // Token 输入框和保存按钮同一行：按钮不再孤零零占一行
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextField(
                            value = token,
                            onValueChange = { token = it },
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { focus ->
                                    // 失焦也自动保存
                                    if (!focus.isFocused) DevTools.saveToken(context, token)
                                },
                            label = "GitHub Token",
                            useLabelAsPlaceholder = true,
                            singleLine = true,
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            text = "保存",
                            onClick = {
                                DevTools.saveToken(context, token)
                                onToast("Token 已保存到本机")
                            },
                            minWidth = 0.dp,
                            minHeight = 40.dp,
                            textStyle = MiuixTheme.textStyles.footnote1,
                            colors = ButtonDefaults.textButtonColors(
                                color = cs.secondaryContainer,
                                textColor = cs.onSecondaryContainer,
                            ),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    TextField(
                        value = annId,
                        onValueChange = { annId = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = "公告 id（可留空自动生成）",
                        useLabelAsPlaceholder = true,
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    // 带右箭头，明示「点了会弹选择窗」
                    SettingsNavRow(
                        icon = MiuixIcons.Tune,
                        title = "级别",
                        value = ANNOUNCE_LEVELS.firstOrNull { it.first == annLevel }?.second ?: annLevel,
                        onClick = { levelPickerOpen = true },
                    )
                    TextField(
                        value = titleZh,
                        onValueChange = { titleZh = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = "标题",
                        useLabelAsPlaceholder = true,
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextField(
                        value = bodyZh,
                        onValueChange = { bodyZh = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = "正文",
                        useLabelAsPlaceholder = true,
                        singleLine = false,
                        minLines = 4,
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsPlainSwitch(
                        title = "仅提示一次",
                        checked = announceOnce,
                        onCheckedChange = { announceOnce = it },
                    )
                    if (!announceOnce) {
                        Text(
                            text = "每次启动都会弹",
                            style = MiuixTheme.textStyles.footnote2,
                            color = warningTagColors().content,
                            modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            if (token.isBlank()) {
                                onToast("先填 GitHub Token")
                                return@Button
                            }
                            DevTools.saveToken(context, token)
                            val json = buildJson()
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    DevTools.publish(context, json)
                                }
                                result.onSuccess {
                                    onToast("公告已发布")
                                    PlatformBridge.refreshAnnouncement(context)
                                }.onFailure {
                                    onToast("发布失败：${it.message}")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        Text("发布")
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            text = "生成 JSON",
                            onClick = {
                                actions.copyText(buildJson())
                                onToast("公告 JSON 已复制")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            minWidth = 0.dp,
                            minHeight = 44.dp,
                            colors = ButtonDefaults.textButtonColors(
                                color = cs.secondaryContainer,
                                textColor = cs.onSecondaryContainer,
                            ),
                        )
                        TextButton(
                            text = "下线公告",
                            onClick = {
                                if (token.isBlank()) {
                                    onToast("先填 GitHub Token")
                                    return@TextButton
                                }
                                DevTools.saveToken(context, token)
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        DevTools.disable(context)
                                    }
                                    result.onSuccess {
                                        onToast("公告已下线")
                                        PlatformBridge.refreshAnnouncement(context)
                                    }.onFailure {
                                        onToast("下线失败：${it.message}")
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            minWidth = 0.dp,
                            minHeight = 44.dp,
                            colors = ButtonDefaults.textButtonColors(
                                color = cs.secondaryContainer,
                                textColor = cs.error,
                            ),
                        )
                    }
                }
            }
        }

        // ── 更新检查 ──────────────────────────────────────────
        item(key = "update") {
            SettingsGroup("更新检查") {
                SettingsActionRow(
                    icon = MiuixIcons.Refresh,
                    title = "测试检查更新",
                    value = if (updateResult == null) "运行" else "查看结果",
                    onClick = {
                        scope.launch {
                            updateResult = withContext(Dispatchers.IO) {
                                DevTools.testUpdateCheck(context)
                            }
                        }
                    },
                )
                SettingsActionRow(
                    icon = MiuixIcons.Download,
                    title = "打开 Releases 页",
                    value = "打开",
                    onClick = { PlatformBridge.openReleasePage(context) },
                )
            }
        }

        // ── 诊断 ──────────────────────────────────────────────
        item(key = "diagnostics") {
            SettingsGroup("诊断") {
                SettingsActionRow(
                    icon = MiuixIcons.Share,
                    title = "生成诊断信息并复制",
                    value = "复制",
                    onClick = {
                        actions.copyText(DevTools.diagnostics(context))
                        onToast("诊断信息已复制")
                    },
                )
            }
        }

        // ── 危险操作 ──────────────────────────────────────────
        item(key = "danger") {
            SettingsGroup("危险操作") {
                SettingsActionRow(
                    icon = MiuixIcons.Refresh,
                    title = "清空所有本地设置",
                    value = "重置",
                    onClick = {
                        confirm = ConfirmState(
                            title = "清空所有本地设置？",
                            desc = "所有开关恢复默认，已收录内容保留。",
                            confirmLabel = "清空",
                            danger = true,
                            onConfirm = {
                                if (DevTools.clearAllSettings(context)) onToast("设置已重置") else onToast("重置失败")
                            },
                        )
                    },
                )
                SettingsActionRow(
                    icon = MiuixIcons.Delete,
                    title = "清空回收站",
                    value = "${TrashGateway.trashFlow.value.size} 条",
                    onClick = {
                        confirm = ConfirmState(
                            title = "清空回收站？",
                            desc = "回收站内容会被彻底删除，无法恢复。",
                            confirmLabel = "清空",
                            danger = true,
                            onConfirm = {
                                val count = DevTools.clearTrash()
                                onToast("已清空回收站 $count 条")
                            },
                        )
                    },
                )
                SettingsActionRow(
                    icon = MiuixIcons.Delete,
                    title = "清空日志历史",
                    value = "清空",
                    onClick = {
                        confirm = ConfirmState(
                            title = "清空日志历史？",
                            desc = "所有已保存的历史日志文件会被删除。",
                            confirmLabel = "清空",
                            danger = true,
                            onConfirm = {
                                val count = DevTools.clearLogHistory(context)
                                onToast("已清空 $count 个历史文件")
                            },
                        )
                    },
                )
            }
        }

        item(key = "lock") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Button(
                    onClick = {
                        DevTools.lock(context)
                        onToast("已锁定开发者选项")
                        onLocked()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColors(color = cs.error, contentColor = cs.onError),
                ) {
                    Text("锁定开发者选项")
                }
            }
        }

        item(key = "foot") { Spacer(Modifier.height(8.dp)) }
    }

    // 公告源探测结果
    val results = probeResults
    if (results != null) {
        OverlayDialog(
            show = true,
            title = "公告源探测",
            onDismissRequest = { probeResults = null },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                results.forEach { item ->
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                        Text(
                            text = item.source,
                            style = MonoStyle,
                            color = cs.onSurface,
                            maxLines = 1,
                        )
                        Text(
                            text = buildString {
                                append(if (item.ok) "HTTP ${item.httpCode}" else "失败 ${item.httpCode}")
                                append(" · ${item.ms} ms")
                                append(" · updatedAt ${if (item.hasUpdatedAt) "✓" else "✗"}")
                                if (item.error.isNotBlank()) append(" · ${item.error}")
                            },
                            style = MiuixTheme.textStyles.footnote2,
                            color = if (item.ok) cs.onSurfaceVariantSummary else cs.error,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    text = "关闭",
                    onClick = { probeResults = null },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // 更新检查结果
    val update = updateResult
    if (update != null) {
        OverlayDialog(
            show = true,
            title = "检查更新结果",
            onDismissRequest = { updateResult = null },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                Text(
                    text = update,
                    style = MonoStyle,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                TextButton(
                    text = "关闭",
                    onClick = { updateResult = null },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // 级别选择
    if (levelPickerOpen) {
        OverlayDialog(
            show = true,
            title = "公告级别",
            summary = "决定公告弹窗的样式与倒计时",
            maxWidth = 400.dp,
            onDismissRequest = { levelPickerOpen = false },
        ) {
            Column {
                ANNOUNCE_LEVELS.forEach { option ->
                    OptionCardRow(
                        title = option.second.substringAfter("·").trim(),
                        subtitle = option.first,
                        badge = option.first.take(1).uppercase(),
                        selected = annLevel == option.first,
                        onClick = {
                            annLevel = option.first
                            levelPickerOpen = false
                        },
                    )
                    Spacer(Modifier.height(OptionCardGap))
                }
            }
        }
    }

    // 预览公告
    val preview = previewAnnouncement
    if (preview != null) {
        AnnouncementDialog(
            announcement = preview,
            onDismiss = { previewAnnouncement = null },
            onOpenUrl = { url ->
                actions.openUrl(url)
                previewAnnouncement = null
            },
        )
    }

    // 预览公告失败：展示 4 条源的明细
    val previewErr = previewError
    if (previewErr != null) {
        OverlayDialog(
            show = true,
            title = "线上公告不可用",
            onDismissRequest = { previewError = null },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                Text(
                    text = previewErr,
                    style = MonoStyle,
                    color = cs.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(10.dp))
                TextButton(
                    text = "关闭",
                    onClick = { previewError = null },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    ConfirmDialog(state = confirm, onDismiss = { confirm = null })
}