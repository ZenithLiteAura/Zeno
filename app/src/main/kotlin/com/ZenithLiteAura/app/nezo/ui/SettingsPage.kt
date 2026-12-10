package com.ZenithLiteAura.app.nezo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import top.yukonga.miuix.kmp.basic.Card
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ZenithLiteAura.app.nezo.BuildConfig
import com.ZenithLiteAura.app.nezo.platform.dev.DevTools
import com.ZenithLiteAura.app.nezo.ui.settings.LocalSettingsNavigate
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsActionRow
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsGroup
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsNavRow
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsRoute
import com.ZenithLiteAura.app.nezo.ui.settings.SettingsSwitchRow
import com.ZenithLiteAura.app.nezo.ui.settings.TrashGateway
import com.ZenithLiteAura.app.nezo.ui.settings.UpdateGateway
import com.ZenithLiteAura.app.nezo.platform.update.UpdateState
import com.ZenithLiteAura.app.nezo.ui.settings.rememberUpdateInfo
import com.ZenithLiteAura.app.nezo.ui.settings.settingsCategories
import com.ZenithLiteAura.app.nezo.ui.settings.settingsCategoryEntries
import com.ZenithLiteAura.app.nezo.ui.settings.updateStatusText
import com.clipnest.core.AppSettings
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.CloudFill
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Paste
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 设置**一级页**：只有 5 个分类（收录 / 下载 / 数据 / 外观 / 关于）。
 *
 * 三级结构：
 * 1. 本页 = 分类列表；
 * 2. [SettingsCategoryPage] = 该分类下的条目；
 * 3. 条目点进去才是真正的设置页。
 */
@Composable
fun SettingsPage(
    settings: AppSettings,
    rules: Int,
    rulesEnabled: Int,
    itemCount: Int,
    starredCount: Int,
    actions: UiActions,
    onClearAll: () -> Unit,
    onOpenCapture: () -> Unit = {},
    onOpenRules: () -> Unit = {},
) {
    val navigate = LocalSettingsNavigate.current

    LazyColumn(
        state = rememberPageListState(),
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic(),
        contentPadding = pageContentPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 一级页只有分类：所有分类放进一张卡片，避免「分组标题 + 行标题」重复两遍
        item(key = "categories") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    // 权限放在最上面：常用操作，一行就够
                    SettingsNavRow(
                        icon = MiuixIcons.Ok,
                        title = "权限",
                        onClick = { navigate(SettingsRoute.Permissions) },
                    )
                    settingsCategories.forEach { category ->
                        SettingsNavRow(
                            icon = category.icon,
                            title = category.title,
                            // 只有主标题，不显示右侧描述（用户要求：有主标题就够）
                            onClick = { navigate(category.route) },
                        )
                    }
                }
            }
        }
        item(key = "bottom-space") { Spacer(Modifier.height(8.dp)) }
    }
}

/**
 * 设置**二级页**：某个分类下的条目列表。右侧值随当前设置实时变化。
 */
@Composable
fun SettingsCategoryPage(
    route: SettingsRoute,
    settings: AppSettings,
    rules: Int,
    rulesEnabled: Int,
    itemCount: Int,
    starredCount: Int,
    actions: UiActions,
    onClearAll: () -> Unit,
    onOpenCapture: () -> Unit = {},
    onOpenRules: () -> Unit = {},
) {
    val navigate = LocalSettingsNavigate.current
    val context = LocalContext.current
    val updateInfo = rememberUpdateInfo()
    val trashItems by TrashGateway.trashFlow.collectAsState()

    LazyColumn(
        state = rememberPageListState(),
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic(),
        contentPadding = pageContentPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 「收录」分类顶部：三个常开开关直接放这里（不必再进三级页）
        if (route == SettingsRoute.CaptureCategory) {
            item(key = "cap-switch") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                    SettingsSwitchRow(
                        icon = MiuixIcons.Paste,
                        title = "监听剪贴板",
                        checked = settings.monitor,
                        onCheckedChange = { on -> actions.updateSettings { it.copy(monitor = on) } },
                    )
                    SettingsSwitchRow(
                        icon = MiuixIcons.Refresh,
                        title = "开机自启",
                        checked = settings.autostart,
                        onCheckedChange = { on -> actions.updateSettings { it.copy(autostart = on) } },
                    )
                    SettingsSwitchRow(
                        icon = MiuixIcons.Alarm,
                        title = "收录时提示",
                        checked = settings.notify,
                        onCheckedChange = { on -> actions.updateSettings { it.copy(notify = on) } },
                    )
                    }
                }
            }
        }

        // 「下载」分类顶部：三个开关
        if (route == SettingsRoute.DownloadCategory) {
            item(key = "dl-switch") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                    SettingsSwitchRow(
                        icon = MiuixIcons.CloudFill,
                        title = "仅 Wi-Fi 下载",
                        checked = settings.downloadWifiOnly,
                        onCheckedChange = { on -> actions.updateSettings { it.copy(downloadWifiOnly = on) } },
                    )
                    SettingsSwitchRow(
                        icon = MiuixIcons.Delete,
                        title = "下载后自动移入回收站",
                        checked = settings.autoTrashAfterDownload,
                        onCheckedChange = { on -> actions.updateSettings { it.copy(autoTrashAfterDownload = on) } },
                    )
                    SettingsSwitchRow(
                        icon = MiuixIcons.Ok,
                        title = "校验不通过也归档",
                        summary = "文件缺失 / 大小不符时也移入回收站",
                        checked = settings.autoTrashIgnoreCheck,
                        onCheckedChange = { on -> actions.updateSettings { it.copy(autoTrashIgnoreCheck = on) } },
                    )
                    }
                }
            }
        }

        val entries = settingsCategoryEntries[route].orEmpty()
        if (entries.isNotEmpty()) {
            item(key = "entries") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                    entries.forEach { entry ->
                        if (entry.route == SettingsRoute.Developer && !DevTools.isUnlocked(context)) {
                            return@forEach
                        }
                        SettingsNavRow(
                            icon = entry.icon,
                            title = entry.title,
                            // 外层不显示状态值，保持简略（状态在具体设置页里看）
                            onClick = {
                                if (entry.route == SettingsRoute.Clear && itemCount == 0) {
                                    actions.showToast("现在是空的")
                                } else {
                                    navigate(entry.route)
                                }
                            },
                        )
                    }

                    }
                }
            }
        }

        // 「收录」分类下方单独一块：识别规则
        if (route == SettingsRoute.CaptureCategory) {
            item(key = "rules-entry") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SettingsNavRow(
                            icon = MiuixIcons.Tune,
                            title = "识别规则",
                            onClick = onOpenRules,
                        )
                    }
                }
            }
        }

        // 「关于」分类的「检查更新」是动作，不是页面
        if (route == SettingsRoute.AboutCategory) {
            item(key = "update") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                    SettingsActionRow(
                        icon = MiuixIcons.Refresh,
                        title = "检查更新",
                        value = updateStatusText(updateInfo),
                        onClick = { UpdateGateway.check(context, manual = true) },
                    )
                    }
                }
            }
        }

        item(key = "bottom-space") { Spacer(Modifier.height(8.dp)) }
    }
}

/** 二级页右侧的当前值。 */
private fun categoryValue(
    route: SettingsRoute,
    settings: AppSettings,
    itemCount: Int,
    trashCount: Int,
    updateInfo: UpdateState,
): String? = when (route) {
    SettingsRoute.Bubble -> if (settings.bubble) "已开启" else null
    SettingsRoute.Shizuku -> if (settings.shizukuMonitor) "已开启" else null
    SettingsRoute.CaptureToast -> "${settings.toastWidthDp}dp · ${(settings.toastOpacity * 100).roundToInt()}%"
    SettingsRoute.AutoDownload -> when (settings.autoDownload) {
        "off" -> "关闭"
        "images" -> "仅图片"
        else -> "图片+视频"
    }
    SettingsRoute.NamingRule -> when (settings.zipNamingRule) {
        "2" -> "标题_清晰度"
        "3" -> "仅标题"
        "4" -> "仅序号"
        else -> "序号_标题"
    }
    SettingsRoute.Theme -> when (settings.theme) {
        "light" -> "浅色"
        "dark" -> "深色"
        else -> "跟随系统"
    }
    SettingsRoute.Clear -> "$itemCount 条"
    SettingsRoute.Trash -> "$trashCount 条"
    SettingsRoute.AboutInfo -> BuildConfig.VERSION_NAME
    else -> null
}
