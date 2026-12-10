package com.ZenithLiteAura.app.nezo.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ZenithLiteAura.app.nezo.ui.ConfirmDialog
import com.ZenithLiteAura.app.nezo.ui.ConfirmState
import com.ZenithLiteAura.app.nezo.ui.MonoStyle
import com.ZenithLiteAura.app.nezo.ui.UiActions
import com.ZenithLiteAura.app.nezo.ui.warningTagColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.ZenithLiteAura.app.nezo.ui.common.OptionCardGap
import com.ZenithLiteAura.app.nezo.ui.common.OptionCardRow

private val LEVELS = listOf("DEBUG", "INFO", "WARN", "ERROR")
private val CHANNELS = listOf("app" to "本应用", "system" to "系统")

/** 实时日志与历史内容最大渲染行数（避免大文件卡顿）。 */
private const val VIEW_RENDER_LIMIT = 500

private val timeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

private val historyFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

/**
 * 日志与诊断页：筛选 + 开始/停止/清空 + 实时日志代码框 + 历史记录 + 导出。
 * 采集与导出都在 `LogGateway`（platform.diag.LogCollector）一侧，UI 只负责展示。
 */
@Composable
fun LogsPage(
    actions: UiActions,
    onToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val context = LocalContext.current
    val entries = rememberLogLines()
    val listState = rememberLazyListState()
    // 换行关闭时所有行共享同一个横向 ScrollState（LazyColumn 内部横向滚动同步）
    val horizontalScroll = rememberScrollState()

    // 渲染上限 500 条 + 80ms 节流：系统渠道高频日志时降低重组压力
    var visibleEntries by remember { mutableStateOf<List<LogLine>>(emptyList()) }
    LaunchedEffect(Unit) {
        var lastEmit = 0L
        LogGateway.entriesFlow.collect { list ->
            val now = System.currentTimeMillis()
            val wait = 80L - (now - lastEmit)
            if (wait > 0) delay(wait)
            lastEmit = System.currentTimeMillis()
            visibleEntries = list.takeLast(VIEW_RENDER_LIMIT)
        }
    }

    var level by remember { mutableStateOf("DEBUG") }
    var channel by remember { mutableStateOf("app") }
    // 进页面只读宿主真实状态，不调用 loadPersisted / start（否则返回再进入会清空重载）
    var collecting by remember { mutableStateOf(LogGateway.isRunning()) }
    var autoWrap by remember { mutableStateOf(true) }
    var showLevelPicker by remember { mutableStateOf(false) }
    var showChannelPicker by remember { mutableStateOf(false) }

    // 历史记录
    var histories by remember { mutableStateOf<List<LogHistoryItem>>(emptyList()) }
    var viewing by remember { mutableStateOf<LogHistoryItem?>(null) }
    var viewingLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirm by remember { mutableStateOf<ConfirmState?>(null) }
    var historyExportTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 历史内容弹层：换行开关 / 横向滚动 / 总行数（只渲染前 VIEW_RENDER_LIMIT 行）
    var historyWrap by remember { mutableStateOf(true) }
    var viewingTotal by remember { mutableStateOf(0) }
    val historyHScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    fun refreshHistories() {
        histories = LogGateway.histories(context)
    }

    LaunchedEffect(Unit) { refreshHistories() }

    // 是否贴底：用户手动上滑后不再强制滚动
    var stickToBottom by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }.collect { canForward ->
            stickToBottom = !canForward
        }
    }
    LaunchedEffect(visibleEntries.size, collecting) {
        if (!collecting || visibleEntries.isEmpty() || !stickToBottom) return@LaunchedEffect
        listState.animateScrollToItem(visibleEntries.lastIndex)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri: Uri? ->
        if (uri != null) {
            val ok = LogGateway.exportTo(context, uri)
            onToast(if (ok) "已导出" else "导出失败，日志模块可能尚未就绪")
        }
    }

    val historyExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri: Uri? ->
        val target = historyExportTarget
        historyExportTarget = null
        if (uri != null && target != null) {
            val ok = writeTextToUri(context, uri, target.second)
            onToast(if (ok) "已导出" else "导出失败")
        }
    }

    fun toggleCollect(next: Boolean) {
        if (next) {
            // 已经在采集中就不要再 start（避免清空/重置 offset）
            if (!LogGateway.isRunning()) {
                LogGateway.start(context, level, channel)
            }
            collecting = true
            onToast("开始采集")
        } else {
            LogGateway.stop()
            collecting = false
            refreshHistories()
            onToast("已停止采集")
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
    ) {
        // 1) 筛选行：左右两个等宽下拉框
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterBox(
                    label = "严重程度",
                    value = level,
                    onClick = { showLevelPicker = true },
                )
                FilterBox(
                    label = "渠道",
                    value = CHANNELS.firstOrNull { it.first == channel }?.second ?: "本应用",
                    onClick = { showChannelPicker = true },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 2) 操作行：清空在左，开始/停止在右（主色强调）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                text = "清空",
                onClick = {
                    LogGateway.clear()
                    onToast("已清空")
                },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                colors = ButtonDefaults.textButtonColors(
                    color = cs.secondaryContainer,
                    textColor = cs.onSecondaryContainer,
                ),
            )
            if (collecting) {
                Button(
                    onClick = { toggleCollect(false) },
                    modifier = Modifier
                        .weight(1.6f)
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColors(color = cs.error, contentColor = cs.onError),
                ) {
                    Text("停止")
                }
            } else {
                Button(
                    onClick = { toggleCollect(true) },
                    modifier = Modifier
                        .weight(1.6f)
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text("开始采集")
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 3) 未开始：不显示代码框，只在页面中央提示
        if (!collecting) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "点「开始采集」查看实时日志",
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                )
            }
        } else {
            Card(modifier = Modifier.weight(1f).fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 4.dp, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "实时日志",
                                style = MiuixTheme.textStyles.headline2,
                                color = cs.onSurface,
                            )
                            Text(
                                text = " · 采集中",
                                style = MiuixTheme.textStyles.footnote2,
                                color = cs.primary,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        // 自动换行：图标按钮（开启主色底 / 关闭浅底）
                        IconButton(
                            onClick = { autoWrap = !autoWrap },
                            modifier = Modifier.size(34.dp),
                            backgroundColor = if (autoWrap) cs.primaryContainer else cs.surfaceContainer,
                            cornerRadius = 12.dp,
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Notes,
                                contentDescription = "自动换行（${if (autoWrap) "开" else "关"}）",
                                modifier = Modifier.size(20.dp),
                                tint = if (autoWrap) cs.onPrimaryContainer else cs.onSurfaceVariantActions,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                val text = entries.joinToString("\n") { formatLine(it) }
                                if (text.isBlank()) {
                                    onToast("还没有日志")
                                } else {
                                    actions.copyText(text)
                                    onToast("已复制 ${entries.size} 条日志")
                                }
                            },
                            modifier = Modifier.size(34.dp),
                            backgroundColor = cs.surfaceContainer,
                            cornerRadius = 12.dp,
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Copy,
                                contentDescription = "复制日志",
                                modifier = Modifier.size(20.dp),
                                tint = cs.onSurfaceVariantActions,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        IconButton(
                            onClick = { exportLauncher.launch("nezo-log-${System.currentTimeMillis()}.txt") },
                            modifier = Modifier.size(34.dp),
                            backgroundColor = cs.surfaceContainer,
                            cornerRadius = 12.dp,
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Download,
                                contentDescription = "导出日志",
                                modifier = Modifier.size(20.dp),
                                tint = cs.onSurfaceVariantActions,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 10.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(cs.surfaceContainer)
                            .then(
                                // 整块代码框可横向拖（空白区域也能拖）
                                if (!autoWrap) {
                                    Modifier.pointerInput(Unit) {
                                        detectHorizontalDragGestures { change, dragAmount ->
                                            change.consume()
                                            horizontalScroll.dispatchRawDelta(-dragAmount)
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        if (entries.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "正在等待日志…",
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = cs.onSurfaceVariantSummary,
                                )
                            }
                        } else {
                            // 两种模式都走 LazyColumn：只渲染最近 500 条；
                            // 关闭换行时每行共享 horizontalScroll，可左右拖
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                items(
                                    count = visibleEntries.size,
                                    key = { index ->
                                        val line = visibleEntries[index]
                                        "${line.timeMs}-${line.level}-$index"
                                    },
                                ) { index ->
                                    val line = visibleEntries[index]
                                    Text(
                                        text = formatLine(line),
                                        style = MonoStyle.copy(fontSize = 10.5.sp, lineHeight = 16.sp),
                                        color = logColor(line.level, line.channel),
                                        maxLines = if (autoWrap) Int.MAX_VALUE else 1,
                                        softWrap = autoWrap,
                                        modifier = if (autoWrap) {
                                            Modifier
                                        } else {
                                            Modifier.horizontalScroll(horizontalScroll)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 4) 历史记录
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "历史记录",
                style = MiuixTheme.textStyles.subtitle.copy(
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                ),
                color = cs.onSurfaceVariantSummary,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "${histories.size} 条",
                style = MiuixTheme.textStyles.footnote2,
                color = cs.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.height(4.dp))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 210.dp),
            insideMargin = PaddingValues(0.dp),
        ) {
            if (histories.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "停止采集后会自动保存历史记录",
                        style = MiuixTheme.textStyles.footnote2,
                        color = cs.onSurfaceVariantSummary,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(histories.size, key = { histories[it].id }) { index ->
                        val item = histories[index]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val all = LogGateway.readHistory(context, item.id)
                                    viewing = item
                                    viewingTotal = all.size
                                    viewingLines = all.take(VIEW_RENDER_LIMIT)
                                }
                                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = item.name.ifBlank {
                                        historyFormatter.format(Instant.ofEpochMilli(item.timeMs)) +
                                            " · ${item.lines} 条"
                                    },
                                    style = MiuixTheme.textStyles.headline2,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${item.lines} 条日志",
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = cs.onSurfaceVariantSummary,
                                )
                            }
                            IconButton(
                                onClick = {
                                    confirm = ConfirmState(
                                        title = "删除这条历史？",
                                        desc = "「${item.name}」会被永久删除。",
                                        confirmLabel = "删除",
                                        danger = true,
                                        onConfirm = {
                                            if (LogGateway.deleteHistory(context, item.id)) {
                                                onToast("已删除")
                                                refreshHistories()
                                            } else {
                                                onToast("删除失败，历史接口可能尚未就绪")
                                            }
                                        },
                                    )
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(MiuixIcons.Delete, "删除历史", Modifier.size(18.dp), tint = cs.error)
                            }
                        }
                    }
                }
            }
        }
    }

    // 严重程度选择（只过滤显示，不重启采集）
    if (showLevelPicker) {
        OverlayDialog(
            show = true,
            title = "严重程度",
            summary = "低于该级别的日志不再显示",
            maxWidth = 400.dp,
            onDismissRequest = { showLevelPicker = false },
        ) {
            Column {
                LEVELS.forEach { value ->
                    OptionCardRow(
                        title = value,
                        subtitle = levelHint(value),
                        badge = value.take(1),
                        selected = level == value,
                        onClick = {
                            level = value
                            showLevelPicker = false
                            LogGateway.setMinLevel(value)
                        },
                    )
                    Spacer(Modifier.height(OptionCardGap))
                }
            }
        }
    }

    // 渠道选择
    if (showChannelPicker) {
        OverlayDialog(
            show = true,
            title = "渠道",
            summary = "切换渠道会重新开始采集",
            maxWidth = 400.dp,
            onDismissRequest = { showChannelPicker = false },
        ) {
            Column {
                CHANNELS.forEach { option ->
                    OptionCardRow(
                        title = option.second,
                        subtitle = option.first,
                        badge = option.first.take(1).uppercase(),
                        selected = channel == option.first,
                        onClick = {
                            channel = option.first
                            showChannelPicker = false
                            // 采集中切渠道需要重启（后端没有单独 setChannel）
                            if (collecting) LogGateway.start(context, level, option.first)
                        },
                    )
                }
            }
        }
    }

    // 历史内容弹层（只读代码框 + 换行 / 复制 / 保存）
    val viewingItem = viewing
    if (viewingItem != null) {
        OverlayBottomSheet(
            show = true,
            title = viewingItem.name.ifBlank {
                historyFormatter.format(Instant.ofEpochMilli(viewingItem.timeMs)) +
                    " · ${viewingItem.lines} 条"
            },
            onDismissRequest = { viewing = null },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 自动换行（图标）
                    IconButton(
                        onClick = { historyWrap = !historyWrap },
                        modifier = Modifier.size(34.dp),
                        backgroundColor = if (historyWrap) cs.primaryContainer else cs.surfaceContainer,
                        cornerRadius = 12.dp,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Notes,
                            contentDescription = "自动换行（${if (historyWrap) "开" else "关"}）",
                            modifier = Modifier.size(20.dp),
                            tint = if (historyWrap) cs.onPrimaryContainer else cs.onSurfaceVariantActions,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    // 复制
                    IconButton(
                        onClick = {
                            val text = LogGateway.readHistory(context, viewingItem.id).joinToString("\n")
                            if (text.isBlank()) {
                                onToast("没有内容")
                            } else {
                                actions.copyText(text)
                                onToast("已复制")
                            }
                        },
                        modifier = Modifier.size(34.dp),
                        backgroundColor = cs.surfaceContainer,
                        cornerRadius = 12.dp,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Copy,
                            contentDescription = "复制",
                            modifier = Modifier.size(20.dp),
                            tint = cs.onSurfaceVariantActions,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    // 保存（导出完整内容）
                    IconButton(
                        onClick = {
                            val full = LogGateway.readHistory(context, viewingItem.id)
                            historyExportTarget = (viewingItem.name.ifBlank { "nezo-log" }) to
                                full.joinToString("\n")
                            historyExportLauncher.launch(
                                (viewingItem.name.ifBlank { "nezo-log" }).replace("/", "-") + ".txt",
                            )
                        },
                        modifier = Modifier.size(34.dp),
                        backgroundColor = cs.surfaceContainer,
                        cornerRadius = 12.dp,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Download,
                            contentDescription = "保存",
                            modifier = Modifier.size(20.dp),
                            tint = cs.onSurfaceVariantActions,
                        )
                    }
                }

                if (viewingTotal > VIEW_RENDER_LIMIT) {
                    Text(
                        text = "仅显示前 $VIEW_RENDER_LIMIT 行，可导出完整内容（共 $viewingTotal 行）",
                        style = MiuixTheme.textStyles.footnote2,
                        color = cs.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .padding(horizontal = 20.dp),
                ) {
                    if (viewingLines.isEmpty()) {
                        item {
                            Text(
                                text = "没有内容",
                                style = MiuixTheme.textStyles.footnote1,
                                color = cs.onSurfaceVariantSummary,
                            )
                        }
                    } else {
                        items(viewingLines.size) { index ->
                            val line = viewingLines[index]
                            Text(
                                text = line,
                                style = MonoStyle.copy(fontSize = 10.5.sp, lineHeight = 16.sp),
                                color = cs.onSurface,
                                maxLines = if (historyWrap) Int.MAX_VALUE else 1,
                                softWrap = historyWrap,
                                modifier = if (historyWrap) {
                                    Modifier
                                } else {
                                    Modifier.horizontalScroll(historyHScroll)
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    ConfirmDialog(state = confirm, onDismiss = { confirm = null })
}

@Composable
private fun RowScope.FilterBox(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = cs.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                style = MiuixTheme.textStyles.headline2,
                color = cs.onSurface,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = MiuixIcons.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = cs.onSurfaceVariantSummary,
            )
        }
    }
}

private fun formatLine(line: LogLine): String =
    "${timeFormatter.format(Instant.ofEpochMilli(line.timeMs))}  ${line.level.padEnd(5)}  ${line.message}"

/** 着色：本应用渠道按级别上色；系统渠道用普通正文色。 */
@Composable
private fun logColor(level: String, channel: String): Color {
    val cs = MiuixTheme.colorScheme
    if (channel != "app") return cs.onSurface
    return when (level) {
        "DEBUG" -> cs.onSurfaceVariantSummary
        "INFO" -> cs.primary
        "WARN" -> warningTagColors().content
        "ERROR" -> cs.error
        else -> cs.onSurface
    }
}

private fun writeTextToUri(context: Context, uri: Uri, text: String): Boolean = runCatching {
    val stream = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
    stream.use { it.write(text.toByteArray()) }
    true
}.getOrDefault(false)

/** 日志级别的白话说明。 */
private fun levelHint(level: String): String = when (level) {
    "DEBUG" -> "全部输出，含调试细节"
    "INFO" -> "常规运行信息"
    "WARN" -> "只看异常苗头"
    "ERROR" -> "只看报错"
    else -> ""
}
