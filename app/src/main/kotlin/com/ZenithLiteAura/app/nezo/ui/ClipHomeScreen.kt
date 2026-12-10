package com.ZenithLiteAura.app.nezo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Button
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ZenithLiteAura.app.nezo.ui.settings.DeveloperPage
import com.ZenithLiteAura.app.nezo.ui.announce.AnnouncementDialog
import com.ZenithLiteAura.app.nezo.platform.PlatformBridge
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ZenithLiteAura.app.nezo.data.DownloadController
import com.ZenithLiteAura.app.nezo.ui.dock.ClipNestDock
import com.ZenithLiteAura.app.nezo.ui.download.DownloadListPage
import com.ZenithLiteAura.app.nezo.ui.download.DownloadPage
import com.ZenithLiteAura.app.nezo.ui.settings.LocalSettingsNavigate
import com.ZenithLiteAura.app.nezo.ui.settings.LogsPage
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsDetailPage
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsRoute
import com.ZenithLiteAura.app.nezo.ui.settings.TrashGateway
import com.ZenithLiteAura.app.nezo.ui.settings.TrashPage
import com.clipnest.core.AppSettings
import com.clipnest.core.CaptureRule
import com.clipnest.core.ClipItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Paste
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer

/** 内部页面索引：0 主页、1 下载（dock 胶囊），2 设置（dock 圆钮）、3 识别规则（设置二级页）。 */
// Nexio TabletTabTransitionSpec：旧页 1.0→0.98，新页 0.98→1.0，270ms
private const val TAB_SCALE_MIN = 0.98f
private const val TAB_DURATION_MS = 270

private const val TAB_HOME = 0
private const val TAB_DOWNLOAD = 1
private const val TAB_SETTINGS = 2
private const val TAB_RULES = 3

/** 参与切换动画的页面身份：一级页（主页/下载）与二级页（下载列表/设置/识别规则）区分动画参数。 */
private enum class NezoScreen {
    Home, Download, DownloadList, Settings, SettingsSub, Rules;

    val isPrimary: Boolean get() = this == Home || this == Download
}

/**
 * Nezo 主界面（MiUiX 外壳）。
 *
 * 一级页（主页 / 下载）显示悬浮 dock；下载列表、设置（含二级页）、识别规则都隐藏 dock。
 * 一级页切换：淡入 + 轻微水平位移（240ms）；二级页进出：slide + fade（300ms）。
 */
@Composable
fun ClipHomeScreen(
    items: List<ClipItem>,
    settings: AppSettings,
    rules: List<CaptureRule>,
    lastCaptured: ClipItem?,
    actions: UiActions,
    downloads: DownloadController,
) {
    var tab by remember { mutableIntStateOf(TAB_HOME) }
    var pillTab by remember { mutableIntStateOf(TAB_HOME) }
    var search by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf("all") }
    var detailId by remember { mutableStateOf<String?>(null) }
    var showCapture by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<ConfirmState?>(null) }
    var newIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastSeenCaptured by remember { mutableStateOf<String?>(null) }
    // 设置页内部路由：Hub = 一级页，其它 = 二级页
    var settingsRoute by remember { mutableStateOf(SettingsRoute.Hub) }
    // 下载列表：独立二级页
    var showDownloadList by remember { mutableStateOf(false) }

    // 主页长按多选
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    // 顶部提示条：自己维护文本，位置和尺寸完全可控
    var toastText by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val announcement by PlatformBridge.announcementFlow.collectAsState()

    fun showToast(message: String) {
        if (message.isBlank()) return
        toastText = message
        toastSeq++
    }

    // 2 秒后自动收起；toastSeq 变化就重置计时
    LaunchedEffect(toastSeq) {
        if (toastText != null) {
            kotlinx.coroutines.delay(2000)
            toastText = null
        }
    }

    LaunchedEffect(lastCaptured?.id) {
        val captured = lastCaptured ?: return@LaunchedEffect
        if (captured.id == lastSeenCaptured) return@LaunchedEffect
        // 前台不弹任何提示（用户要求）：只在列表里高亮新增项
        lastSeenCaptured = captured.id
        newIds = newIds + captured.id
        delay(2400)
        newIds = newIds - captured.id
    }

    val detail = remember(detailId, items) { items.firstOrNull { it.id == detailId } }
    val starredCount = items.count { it.starred }
    val enabledRules = rules.count { it.enabled }

    // dock 角标：进行中的下载数（queued + running）
    val downloadTasks by downloads.tasks.collectAsState()
    val activeDownloads = downloadTasks.count { it.state == "queued" || it.state == "running" }

    // 回收站条数（清空确认文案用）
    val trashItems by TrashGateway.trashFlow.collectAsState()

    val screen = when {
        tab == TAB_HOME -> NezoScreen.Home
        tab == TAB_DOWNLOAD -> if (showDownloadList) NezoScreen.DownloadList else NezoScreen.Download
        tab == TAB_RULES -> NezoScreen.Rules
        settingsRoute != SettingsRoute.Hub -> NezoScreen.SettingsSub
        else -> NezoScreen.Settings
    }

    // doll 显隐：只有主页 / 下载两个一级页显示；多选时隐藏
    val dockVisible = screen.isPrimary && !selectionMode

    // 左上角返回箭头：只给「设置 / 设置二级 / 下载列表 / 识别规则」这些非一级 tab 的页面
    val showBack = screen == NezoScreen.DownloadList ||
        screen == NezoScreen.Settings ||
        screen == NezoScreen.Rules ||
        screen == NezoScreen.SettingsSub

    // 系统返回键：上面这些页面 + 下载页（下载页回主页，而不是直接退到桌面）
    val handleBack = showBack || screen == NezoScreen.Download

    fun goBack() {
        when {
            screen == NezoScreen.Settings -> {
                settingsRoute = SettingsRoute.Hub
                tab = pillTab
            }
            screen == NezoScreen.Download -> {
                tab = TAB_HOME
                pillTab = TAB_HOME
            }
            screen == NezoScreen.DownloadList -> showDownloadList = false
            screen == NezoScreen.Rules -> tab = TAB_SETTINGS
            screen == NezoScreen.SettingsSub ->
                // 三级结构：三级页返回二级分类页，二级页返回一级 Hub
                settingsRoute = settingsRoute.parent ?: SettingsRoute.Hub
        }
    }

    BackHandler(enabled = selectionMode || handleBack) {
        if (selectionMode) {
            selectionMode = false
            selectedIds = emptySet()
        } else {
            goBack()
        }
    }

    // 页面滚动位置 hoist：切页保留；进程被杀后 remember 失效自然回顶部
    val homeListState = remember { LazyListState() }
    val downloadListState = remember { LazyListState() }
    val settingsHubListState = remember { LazyListState() }
    val settingsSubStates = remember { mutableMapOf<SettingsRoute, LazyListState>() }

    /**
     * 按「目标页面」取列表状态。
     *
     * 必须按 AnimatedContent 的 target 取，而不是当前 screen：过渡期间旧页 + 新页会同时在场，
     * 如果两者共用同一个 LazyListState，会出现测量/滚动异常（首次进下载页滚不动就是这个）。
     */
    fun listStateFor(target: NezoScreen): LazyListState? = when (target) {
        NezoScreen.Home -> homeListState
        NezoScreen.Download -> downloadListState
        NezoScreen.Settings -> settingsHubListState
        NezoScreen.SettingsSub -> settingsSubStates.getOrPut(settingsRoute) { LazyListState() }
        else -> null
    }

    val screenTitle = when (screen) {
        NezoScreen.Home -> "主页"
        NezoScreen.Download -> "下载"
        NezoScreen.DownloadList -> "下载列表"
        NezoScreen.Settings, NezoScreen.SettingsSub -> settingsRoute.title
        NezoScreen.Rules -> "识别规则"
    }

    val requestClearAll: () -> Unit = {
        if (items.isEmpty()) {
            showToast("现在是空的，没什么可清")
        } else {
            confirm = ConfirmState(
                title = "确定清空主页的 ${items.size} 条记录？",
                desc = "清空后无法恢复。已下载并归档的条目在「回收站」里，不会被删。",
                confirmLabel = "清空主页",
                danger = true,
                onConfirm = {
                    actions.clearAll()
                    showToast("已清空 ${items.size} 条记录")
                },
            )
        }
    }

    val onStar: (ClipItem) -> Unit = { item -> actions.setStar(item.id, !item.starred) }
    val onCopy: (ClipItem) -> Unit = { item ->
        if (item.url.isNotBlank()) {
            actions.copyText(item.url)
            showToast("已复制链接")
        }
    }
    val onOpenUrl: (ClipItem) -> Unit = { item ->
        if (item.url.isNotBlank()) actions.openUrl(item.url) else showToast("这条没有链接")
    }
    val onDownload: (ClipItem) -> Unit = { item ->
        if (item.url.isBlank()) {
            showToast("这条没有可下载的链接")
        } else {
            showDownloadList = false
            tab = TAB_DOWNLOAD
            pillTab = TAB_DOWNLOAD
            downloads.resolve(item.url)
        }
    }

    // ── 多选批量操作 ────────────────────────────────────────────
    val selectedItems = items.filter { selectedIds.contains(it.id) }

    fun exitSelection() {
        selectionMode = false
        selectedIds = emptySet()
    }

    fun toggleSelect(id: String) {
        selectedIds = if (selectedIds.contains(id)) selectedIds - id else selectedIds + id
    }

    // 选中项被删除/清空后自动收缩
    LaunchedEffect(items) {
        val existing = items.map { it.id }.toSet()
        if (selectedIds.any { it !in existing }) selectedIds = selectedIds.intersect(existing)
    }

    fun batchStar() {
        val ids = selectedItems.map { it.id }
        if (ids.isEmpty()) return
        ids.forEach { actions.setStar(it, true) }
        showToast("已收藏 ${ids.size} 条")
        exitSelection()
    }

    fun batchDelete() {
        val ids = selectedItems.map { it.id }
        if (ids.isEmpty()) return
        confirm = ConfirmState(
            title = "删除选中的 ${ids.size} 条？",
            desc = "会被永久删除，不可撤销。",
            confirmLabel = "删除",
            danger = true,
            onConfirm = {
                ids.forEach { actions.delete(it) }
                showToast("已删除 ${ids.size} 条")
                exitSelection()
            },
        )
    }

    /** 对选中项逐个解析并下载：图文 → 图片 ZIP，视频 → 视频 ZIP；不支持的跳过。 */
    fun batchDownload() {
        val targets = selectedItems.filter { canDownload(it) }
        val skipped = selectedItems.size - targets.size
        if (targets.isEmpty()) {
            showToast("选中的条目暂不支持下载")
            exitSelection()
            return
        }
        val rule = settings.zipNamingRule.toIntOrNull() ?: 1
        exitSelection()
        scope.launch {
            for (item in targets) {
                downloads.clearWork()
                downloads.resolve(item.url)
                val work = withTimeoutOrNull(60_000L) {
                    downloads.work.first { it != null && it.ok }
                } ?: continue
                if (work.type == "image") {
                    downloads.downloadImagesZip(rule)
                } else {
                    downloads.downloadVideoZip(rule)
                }
                delay(400)
            }
            // 入队提示由平台层统一弹「已加入队列」，这里不再重复弹 Snackbar
        }
    }

    // 离开主页自动退出多选（兜底），并在页面切换时强制收起所有浮层，避免 scrim 残留
    LaunchedEffect(screen) {
        if (screen != NezoScreen.Home && selectionMode) {
            selectionMode = false
            selectedIds = emptySet()
        }
        confirm = null
        detailId = null
        showCapture = false
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.background,
        topBar = {
            SmallTopAppBar(
                title = if (selectionMode) "已选 ${selectedIds.size} 条" else screenTitle,
                color = MiuixTheme.colorScheme.background,
                navigationIcon = {
                    if (selectionMode) {
                        IconButton(onClick = { exitSelection() }) {
                            Icon(
                                imageVector = MiuixIcons.Close,
                                contentDescription = "退出多选",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else if (showBack) {
                        IconButton(onClick = { goBack() }) {
                            Icon(
                                imageVector = MiuixIcons.ChevronBackward,
                                contentDescription = "返回",
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                },
                actions = {
                    if (selectionMode) {
                        val allSelected = items.isNotEmpty() && selectedItems.size == items.size
                        TextButton(
                            text = if (allSelected) "取消全选" else "全选",
                            onClick = {
                                selectedIds = if (allSelected) emptySet() else items.map { it.id }.toSet()
                            },
                            minWidth = 0.dp,
                            minHeight = 32.dp,
                            textStyle = MiuixTheme.textStyles.footnote1,
                        )
                        TextButton(
                            text = "取消",
                            onClick = { exitSelection() },
                            minWidth = 0.dp,
                            minHeight = 32.dp,
                            textStyle = MiuixTheme.textStyles.footnote1,
                        )
                    } else {
                        // 主页右上角不放「手动收录」：解析入口在下载页已经有了
                        if (screen == NezoScreen.Download) {
                            DownloadListEntry(
                                activeCount = activeDownloads,
                                onClick = { showDownloadList = true },
                            )
                        }
                    }
                },
            )
        },
        // 自己叠一层放在顶部，见下方 BoxWithConstraints
        snackbarHost = {},
    ) { padding ->
        CompositionLocalProvider(
            LocalDockVisible provides dockVisible,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MiuixTheme.colorScheme.background)
                    .padding(padding),
            ) {
                AnimatedContent(
                    targetState = screen,
                    transitionSpec = {
                        if (initialState.isPrimary && targetState.isPrimary) {
                            // 一级页（主页 ↔ 下载）：照搬 Nexio 的 TabletTabTransitionSpec
                            // 旧页 1.0→0.98 缩小 + 8dp 模糊 + 淡出；新页 0.98→1.0 放大 + 去模糊 + 淡入；270ms
                            (
                                fadeIn(tween(TAB_DURATION_MS, easing = FastOutSlowInEasing)) +
                                    scaleIn(
                                        initialScale = TAB_SCALE_MIN,
                                        animationSpec = tween(TAB_DURATION_MS, easing = FastOutSlowInEasing),
                                    )
                                ).togetherWith(
                                fadeOut(tween(TAB_DURATION_MS, easing = FastOutSlowInEasing)) +
                                    scaleOut(
                                        targetScale = TAB_SCALE_MIN,
                                        animationSpec = tween(TAB_DURATION_MS, easing = FastOutSlowInEasing),
                                    ),
                            )
                        } else {
                            // 二级页进出：slide + fade 300ms
                            (fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                                slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 8 }) togetherWith
                                (fadeOut(tween(200)) +
                                    slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 12 })
                        }
                    },
                    label = "screen",
                ) { target ->
                    // 每个页面拿自己的 LazyListState（过渡期间新旧页面同时在组合里，不能共用）
                    CompositionLocalProvider(LocalPageListState provides listStateFor(target)) {
                        when (target) {
                        NezoScreen.Home -> InboxPage(
                            items = items,
                            starredOnly = false,
                            search = search,
                            onSearchChange = { search = it },
                            platform = platform,
                            onPlatformChange = { platform = it },
                            newIds = newIds,
                            onOpen = { detailId = it.id },
                            onStar = onStar,
                            onCopy = onCopy,
                            onOpenUrl = onOpenUrl,
                            onDownload = onDownload,
                    onOpenDownload = {
                                showDownloadList = false
                                pillTab = TAB_DOWNLOAD
                                tab = TAB_DOWNLOAD
                            },
                            selectionMode = selectionMode,
                            selectedIds = selectedIds,
                            onLongPressItem = { item ->
                                if (!selectionMode) {
                                    selectionMode = true
                                    selectedIds = setOf(item.id)
                                }
                            },
                            onToggleSelect = { item -> toggleSelect(item.id) },
                        )

                        NezoScreen.Download -> DownloadPage(
                            controller = downloads,
                            settings = settings,
                            actions = actions,
                            onToast = { message -> showToast(message) },
                        )

                        NezoScreen.DownloadList -> DownloadListPage(
                            controller = downloads,
                            onToast = { message -> showToast(message) },
                        )

                        NezoScreen.Rules -> RulesPage(
                            rules = rules,
                            actions = actions,
                            onToast = { message -> showToast(message) },
                        )

                        NezoScreen.Settings -> CompositionLocalProvider(
                            LocalSettingsNavigate provides { route -> settingsRoute = route },
                        ) {
                            SettingsPage(
                                settings = settings,
                                rules = rules.size,
                                rulesEnabled = enabledRules,
                                itemCount = items.size,
                                starredCount = starredCount,
                                actions = actions,
                                onClearAll = requestClearAll,
                                onOpenCapture = { showCapture = true },
                                onOpenRules = { showDownloadList = false; tab = TAB_RULES },
                            )
                        }

                        NezoScreen.SettingsSub -> CompositionLocalProvider(
                            LocalSettingsNavigate provides { route -> settingsRoute = route },
                        ) {
                            // 二级分类页 <-> 三级设置页 都属于 SettingsSub，
                            // 外层 AnimatedContent 的 key 没变化就不会播动画，
                            // 这里按 settingsRoute 再套一层，才有进退场过渡。
                            AnimatedContent(
                                targetState = settingsRoute,
                                transitionSpec = {
                                    // targetState.parent == initialState 说明在往更深的页面走
                                    val deeper = targetState.parent == initialState
                                    if (deeper) {
                                        (
                                            slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 8 } +
                                                fadeIn(tween(300, easing = FastOutSlowInEasing))
                                            ).togetherWith(
                                            slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 12 } +
                                                fadeOut(tween(200))
                                        )
                                    } else {
                                        (
                                            slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 12 } +
                                                fadeIn(tween(300, easing = FastOutSlowInEasing))
                                            ).togetherWith(
                                            slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 8 } +
                                                fadeOut(tween(200))
                                        )
                                    }
                                },
                                label = "settingsRoute",
                            ) { route ->
                            when (route) {
                                // 二级分类页（不是叶子设置页）
                                SettingsRoute.CaptureCategory,
                                SettingsRoute.DownloadCategory,
                                SettingsRoute.DataCategory,
                                SettingsRoute.AppearanceCategory,
                                SettingsRoute.AboutCategory -> SettingsCategoryPage(
                                    route = route,
                                    settings = settings,
                                    rules = rules.size,
                                    rulesEnabled = enabledRules,
                                    itemCount = items.size,
                                    starredCount = starredCount,
                                    actions = actions,
                                    onClearAll = requestClearAll,
                                    onOpenCapture = { showCapture = true },
                                    onOpenRules = { showDownloadList = false; tab = TAB_RULES },
                                )

                                SettingsRoute.Trash -> TrashPage(
                                    actions = actions,
                                    onToast = { message -> showToast(message) },
                                    onRequestPurgeAll = {
                                        confirm = ConfirmState(
                                            title = "清空回收站？",
                                            desc = "回收站里的 ${trashItems.size} 条记录将被彻底删除，无法恢复。",
                                            confirmLabel = "清空",
                                            danger = true,
                                            onConfirm = {
                                                if (TrashGateway.purgeAll()) {
                                                    showToast("回收站已清空")
                                                } else {
                                                    showToast("清空失败，稍后再试")
                                                }
                                            },
                                        )
                                    },
                                )

                                SettingsRoute.Logs -> LogsPage(
                                    actions = actions,
                                    onToast = { message -> showToast(message) },
                                )

                                SettingsRoute.Developer -> DeveloperPage(
                                    actions = actions,
                                    onToast = { message -> showToast(message) },
                                    onLocked = { settingsRoute = SettingsRoute.Hub },
                                )

                                else -> SettingsDetailPage(
                                    route = route,
                                    settings = settings,
                                    itemCount = items.size,
                                    actions = actions,
                                    onClearAll = requestClearAll,
                                    onToast = { message -> showToast(message) },
                                )
                            }
                            }
                        }
                        }
                    }
                }

                // 多选底部操作条（56dp 玻璃条）
                AnimatedVisibility(
                    visible = selectionMode,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { batchDownload() },
                                modifier = Modifier
                                    .weight(1.6f)
                                    .height(44.dp),
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) {
                                Text("自动下载", fontSize = 13.sp)
                            }
                            TextButton(
                                text = "收藏",
                                onClick = { batchStar() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                minWidth = 0.dp,
                                minHeight = 44.dp,
                                textStyle = MiuixTheme.textStyles.footnote1,
                                colors = ButtonDefaults.textButtonColors(
                                    color = MiuixTheme.colorScheme.secondaryContainer,
                                    textColor = MiuixTheme.colorScheme.onSecondaryContainer,
                                ),
                            )
                            TextButton(
                                text = "删除",
                                onClick = { batchDelete() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                minWidth = 0.dp,
                                minHeight = 44.dp,
                                textStyle = MiuixTheme.textStyles.footnote1,
                                colors = ButtonDefaults.textButtonColors(
                                    color = MiuixTheme.colorScheme.secondaryContainer,
                                    textColor = MiuixTheme.colorScheme.error,
                                ),
                            )
                            TextButton(
                                text = "取消",
                                onClick = { exitSelection() },
                                modifier = Modifier.height(44.dp),
                                minWidth = 0.dp,
                                minHeight = 44.dp,
                                textStyle = MiuixTheme.textStyles.footnote1,
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = dockVisible,
                    enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                        slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 2 },
                    exit = fadeOut(tween(200)) +
                        slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it / 2 },
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    ClipNestDock(
                        selectedTab = pillTab,
                        activeDownloads = activeDownloads,
                        onTabSelected = { index ->
                            settingsRoute = SettingsRoute.Hub
                            showDownloadList = false
                            pillTab = index
                            tab = index
                        },
                        onOpenSettings = {
                            settingsRoute = SettingsRoute.Hub
                            showDownloadList = false
                            tab = TAB_SETTINGS
                        },
                    )
                }

            }
        }

        // 顶部提示条：用 Popup 相对窗口定位，才能真正贴到状态栏下方
        val toastNow = toastText
        val toastShown = remember { mutableStateOf("") }
        if (toastNow != null) toastShown.value = toastNow
        if (toastNow != null) {
            androidx.compose.ui.window.Popup(
                alignment = Alignment.TopCenter,
                offset = androidx.compose.ui.unit.IntOffset(0, 150),
                properties = androidx.compose.ui.window.PopupProperties(
                    focusable = false,
                    dismissOnClickOutside = false,
                    dismissOnBackPress = false,
                ),
            ) {
                // 进场动画：Popup 本身是硬弹出的，这里补淡入 + 轻微下滑
                val appear = remember { androidx.compose.animation.core.Animatable(0f) }
                LaunchedEffect(Unit) {
                    appear.animateTo(
                        1f,
                        androidx.compose.animation.core.tween(
                            180,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing,
                        ),
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .graphicsLayer {
                            alpha = appear.value
                            translationY = (1f - appear.value) * -32f
                        }
                        .clip(RoundedCornerShape(20.dp))
                        // 反色：深色主题白底黑字，浅色主题黑底白字
                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.94f))
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = toastShown.value,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.surface,
                        maxLines = 3,
                    )
                }
            }
        }

        DetailSheet(
            item = detail,
            onDismiss = { detailId = null },
            onToggleStar = onStar,
            onDelete = { item ->
                detailId = null
                confirm = ConfirmState(
                    title = "删除这一条？",
                    desc = "「" + item.title.ifBlank { item.raw }.take(34) + "」会从本机记录里移除，不可撤销。",
                    confirmLabel = "删除",
                    danger = true,
                    onConfirm = {
                        actions.delete(item.id)
                        showToast("已删除这一条")
                    },
                )
            },
            onCopyLink = onCopy,
            onCopyRaw = { item ->
                actions.copyText(item.raw.ifBlank { item.title })
                showToast("已复制全文")
            },
            onOpenUrl = onOpenUrl,
            onDownload = { item ->
                detailId = null
                showDownloadList = false
                pillTab = TAB_DOWNLOAD
                tab = TAB_DOWNLOAD
                downloads.resolve(item.url)
            },
        )

        CaptureSheet(
            visible = showCapture,
            actions = actions,
            onDismiss = { showCapture = false },
            onToast = { message -> showToast(message) },
        )

        ConfirmDialog(state = confirm, onDismiss = { confirm = null })

        // 应用内公告：宿主拉到公告后弹一次，关闭即 markSeen
        announcement?.let { ann ->
            AnnouncementDialog(
                announcement = ann,
                onDismiss = {
                    PlatformBridge.dismissAnnouncement(context, ann.id)
                },
                onOpenUrl = { url ->
                    actions.openUrl(url)
                    PlatformBridge.dismissAnnouncement(context, ann.id)
                },
            )
        }

    }
}

/** 顶栏「下载列表」入口：图标 + 进行中任务角标。 */
@Composable
private fun DownloadListEntry(activeCount: Int, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Box {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = MiuixIcons.ListView,
                contentDescription = "下载列表",
                modifier = Modifier.size(21.dp),
            )
        }
        if (activeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 2.dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(cs.error),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (activeCount > 9) "9+" else activeCount.toString(),
                    fontSize = 9.sp,
                    color = cs.onError,
                    maxLines = 1,
                )
            }
        }
    }
}