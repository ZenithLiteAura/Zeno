package com.ZenithLiteAura.app.nezo.ui.settings

import androidx.compose.runtime.staticCompositionLocalOf
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.CloudFill
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Filter
import top.yukonga.miuix.kmp.icon.extended.Folder
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Messages
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Paste
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Rename
import top.yukonga.miuix.kmp.icon.extended.ScreenCapture
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.icon.extended.Theme
import top.yukonga.miuix.kmp.icon.extended.Tune

/**
 * 设置页三级结构：
 *
 * - **一级 [Hub]**：分类列表（收录 / 下载 / 数据 / 外观 / 关于）
 * - **二级 Category**：某个分类下的条目列表（如「收录」→ 监听、悬浮球、权限…）
 * - **三级 具体设置页**：如「悬浮球」「自动下载」「主题」
 *
 * [title] 是顶栏标题；[parent] 用于二级页返回时回到对应分类。
 */
enum class SettingsRoute(
    val title: String,
    val parent: SettingsRoute? = null,
) {
    /** 一级：分类列表 */
    Hub("设置"),

    // ── 二级：分类 ────────────────────────────────────────────────────────
    CaptureCategory("收录", Hub),
    DownloadCategory("下载", Hub),
    DataCategory("数据", Hub),
    AppearanceCategory("外观", Hub),
    AboutCategory("关于", Hub),

    // ── 三级：具体设置 ────────────────────────────────────────────────────
    Bubble("悬浮球", CaptureCategory),
    Notification("通知栏", CaptureCategory),
    Shizuku("后台自动监听", CaptureCategory),
    Permissions("权限检查", CaptureCategory),
    Dedupe("重复与普通链接", CaptureCategory),
    CaptureToast("收录提示", CaptureCategory),
    CookieManage("Cookie 管理", CaptureCategory),

    AutoDownload("自动下载", DownloadCategory),
    NamingRule("命名规则", DownloadCategory),

    Export("导出", DataCategory),
    Clear("清空收录", DataCategory),
    Trash("回收站", DataCategory),

    Theme("主题", AppearanceCategory),

    AboutInfo("版本信息", AboutCategory),
    Logs("日志与诊断", AboutCategory),
    Developer("开发者选项", AboutCategory),
}

/** 一级 → 二级 → 三级的导航入口（`SettingsPage` 签名冻结，用 CompositionLocal 传）。 */
val LocalSettingsNavigate = staticCompositionLocalOf<(SettingsRoute) -> Unit> { {} }

/** 二级分类页展示的条目：图标 + 标题 + 目标路由 + 可选右侧值。 */
data class SettingsEntry(
    val route: SettingsRoute,
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

/** 二级分类 → 条目清单。新增设置项时只改这里。 */
val settingsCategoryEntries: Map<SettingsRoute, List<SettingsEntry>> = mapOf(
    SettingsRoute.CaptureCategory to listOf(
        SettingsEntry(SettingsRoute.Bubble, "悬浮球", MiuixIcons.ScreenCapture),
        SettingsEntry(SettingsRoute.Notification, "通知栏", MiuixIcons.Messages),
        SettingsEntry(SettingsRoute.Shizuku, "后台自动监听", MiuixIcons.Lock),
        SettingsEntry(SettingsRoute.Permissions, "权限检查", MiuixIcons.Ok),
        SettingsEntry(SettingsRoute.Dedupe, "重复与普通链接", MiuixIcons.Filter),
        SettingsEntry(SettingsRoute.CaptureToast, "收录提示", MiuixIcons.Alarm),
        SettingsEntry(SettingsRoute.CookieManage, "Cookie 管理", MiuixIcons.Lock),
    ),
    SettingsRoute.DownloadCategory to listOf(
        SettingsEntry(SettingsRoute.AutoDownload, "自动下载", MiuixIcons.Download),
        SettingsEntry(SettingsRoute.NamingRule, "命名规则", MiuixIcons.Rename),
    ),
    SettingsRoute.DataCategory to listOf(
        SettingsEntry(SettingsRoute.Export, "导出", MiuixIcons.Share),
        SettingsEntry(SettingsRoute.Clear, "清空收录", MiuixIcons.Delete),
        SettingsEntry(SettingsRoute.Trash, "回收站", MiuixIcons.Folder),
    ),
    SettingsRoute.AppearanceCategory to listOf(
        SettingsEntry(SettingsRoute.Theme, "主题", MiuixIcons.Theme),
    ),
    SettingsRoute.AboutCategory to listOf(
        SettingsEntry(SettingsRoute.AboutInfo, "版本信息", MiuixIcons.Info),
        SettingsEntry(SettingsRoute.Logs, "日志与诊断", MiuixIcons.Notes),
        SettingsEntry(SettingsRoute.Developer, "开发者选项", MiuixIcons.Tune),
    ),
)

/** 一级分类卡片：图标 + 分类名 + 描述。 */
data class SettingsCategory(
    val route: SettingsRoute,
    val title: String,
    val desc: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

val settingsCategories: List<SettingsCategory> = listOf(
    SettingsCategory(SettingsRoute.CaptureCategory, "收录", "监听方式、后台权限、提示", MiuixIcons.Paste),
    SettingsCategory(SettingsRoute.DownloadCategory, "下载", "自动下载、命名规则、存储", MiuixIcons.Download),
    SettingsCategory(SettingsRoute.DataCategory, "数据", "导出、清空、回收站", MiuixIcons.CloudFill),
    SettingsCategory(SettingsRoute.AppearanceCategory, "外观", "主题与显示", MiuixIcons.Theme),
    SettingsCategory(SettingsRoute.AboutCategory, "关于", "版本、日志、开发者", MiuixIcons.Info),
)
