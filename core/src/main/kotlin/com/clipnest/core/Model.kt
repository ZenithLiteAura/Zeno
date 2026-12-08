package com.clipnest.core

/**
 * ClipNest 剪巢 · 数据模型（冻结契约）
 * 与 Windows 原型 src/ClipNest.Core/Contract.cs 字段一一对应，方便迁移与对照。
 */
data class ClipItem(
    val id: String = "",
    val platform: String = "",
    val platformName: String = "",
    val ruleId: String = "",
    val author: String = "",
    val workType: String = "",
    val title: String = "",
    val url: String = "",
    val rate: String = "",
    val extra: String = "",
    val raw: String = "",
    val capturedAt: Long = System.currentTimeMillis(),
    val source: String = "clipboard",
    val starred: Boolean = false,
    val note: String = "",
    val coverUrl: String? = null,
    val meta: String? = null,
    /** 下载完成时间（0 = 未下载）；>0 时卡片显示「已下载」标识 */
    val downloadedAt: Long = 0,
    /** 下载校验结果："ok" | "size_mismatch" | "missing"（"ok" 才允许自动进回收站） */
    val downloadCheck: String = "",
    /** 移入回收站时间（0 = 正常）；>0 时不出现在主页，只在回收站可见 */
    val trashAt: Long = 0,
)

data class AppSettings(
    /** 匿名统计开关：默认关闭，首次启动由用户显式同意后才会上报 */
    val analyticsOptIn: Boolean = true,
    /** 是否已经问过用户（只弹一次说明） */
    val analyticsAsked: Boolean = false,
    val monitor: Boolean = true,
    val autostart: Boolean = true,
    val notify: Boolean = true,
    val dedupeByUrl: Boolean = true,
    val autostartService: Boolean = true,
    val bubble: Boolean = false,
    val theme: String = "auto",
    val pollIntervalMs: Int = 400,
    val maxItems: Int = 5000,
    val capturePlainLinks: Boolean = false,
    /** 自动下载：off | images | all */
    val autoDownload: String = "off",
    /** ZIP 命名规则：1=序号_标题 2=标题_HD 3=仅标题 4=仅序号 */
    val zipNamingRule: String = "1",
    /** 自动下载仅在 Wi-Fi 下进行 */
    val downloadWifiOnly: Boolean = true,
    /** 下载完成且校验通过后，自动把来源条目移入回收站 */
    val autoTrashAfterDownload: Boolean = true,
    /** 校验不通过（大小不符/文件缺失）时是否也归档；false = 保留在主页并标「校验未通过」 */
    val autoTrashIgnoreCheck: Boolean = false,
    /** 后台收录提示：宽度(dp) */
    val toastWidthDp: Int = 240,
    /** 后台收录提示：水平偏移(dp，正=右) */
    /** 旧字段（dp 偏移），仅用于读取老配置迁移，新代码不要再用 */
    val toastOffsetXDp: Int = 0,
    /** 后台收录提示：垂直额外偏移(dp，负=更靠上) */
    /** 旧字段（dp 偏移），仅用于读取老配置迁移 */
    val toastOffsetYDp: Int = 0,
    /** 提示条窗口**绝对 X（像素）**；Int.MIN_VALUE = 从未拖动过（用默认位置） */
    val toastRawX: Int = Int.MIN_VALUE,
    /** 提示条窗口**绝对 Y（像素）** */
    val toastRawY: Int = 0,
    /** 后台收录提示：不透明度 0.3~1.0 */
    val toastOpacity: Float = 1f,
    /** 后台收录提示：是否显示左侧图标 */
    val toastShowIcon: Boolean = true,
    /** 后台收录提示：显示时长(ms) */
    val toastDurationMs: Int = 800,
    /** Shizuku 真·后台剪贴板监听（需用户安装并授权 Shizuku） */
    val shizukuMonitor: Boolean = false,
    /** 各平台 Cookie 使用决策：site.key -> "use" | "skip"；缺失 = 尚未决策（首次解析时弹窗询问） */
    val cookieDecisions: Map<String, String> = emptyMap(),
)

data class CaptureRule(
    val id: String,
    val name: String,
    val platform: String,
    val platformName: String,
    val pattern: String,
    val description: String = "",
    val sample: String = "",
    val builtin: Boolean = true,
    val enabled: Boolean = true,
)

data class CaptureResult(
    val matched: Boolean,
    val normalText: String = "",
    val item: ClipItem? = null,
    val rule: CaptureRule? = null,
)

enum class ItemsChangeKind { Added, Updated, Removed, Cleared, Reloaded }
