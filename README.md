# Nezo

**常驻安卓的剪贴板收藏器 + 抖音 / 小红书 / B站 / 快手 解析下载工具。**

复制分享文案，Nezo 自动收进主页；粘贴作品链接可解析并下载图片 ZIP / 视频 ZIP。
纯本地：收录内容只存手机应用私有目录，不上传；只有解析 / 下载 / 检查更新时联网。

| 项目 | 值 |
|---|---|
| 应用名 | Nezo |
| 包名 | `com.ZenithLiteAura.app.nezo` |
| 版本 | **3.0**（versionCode 29） |
| 要求 | Android 8.0+（minSdk 26 / targetSdk 37） |
| 界面 | Kotlin + Jetpack Compose + MiUiX |

---

## 本次更新（3.0）

这是 Nezo 发布以来最大的一次更新：解析能力从「写死 4 个平台」变成「yt-dlp 支持的 1294 个站点」。

### 新增
- **内嵌 yt-dlp**：APK 内置 Python 3.12 运行时与 yt-dlp，可解析 **1294 个站点**（B站 / 小红书 / 快手 / YouTube / X / Instagram 等），不再写死平台列表
- **小红书原生解析**：yt-dlp 的小红书解析器对当前前端改版已失效，改用自研解析（短链展开 → `xsec_token` → `__INITIAL_STATE__`），图文与视频都支持
- **Cookie 管理**：支持 JSON / Header String / Netscape 三种格式自动识别，可手动粘贴，也可在内置浏览器登录后自动提取
- **首次解析询问 Cookie**：按平台区分「必须登录才能下载」与「登录后可获更高画质」，选择会被记住，不再反复打扰
- **B站 1080p+ 音视频合并**：DASH 分离流下载后用系统 `MediaMuxer` 无损封装，不再出现「有画面没声音」
- **引导流程**：欢迎页 → 隐私与条款 → 必要权限 → 开始使用
- **匿名统计**：仅上报安装标识 / 版本 / 机型 / 语言等聚合信息，可在开发者选项手动触发

### 改进
- 设置页改为三级结构：一级只列分类，点进去才看具体条目
- 内置浏览器重写为 Compose + MiUiX，支持电脑版 / 手机版 UA 切换；小红书默认电脑版（它的移动版没有登录入口）
- 详情面板重排：标题在最上、UP 主名在标题下、「原文」改为手动展开
- 首页精简：去掉空状态的两个按钮与右上角收录按钮（解析入口已在下载页）
- 清除 Cookie 增加二次确认与 3 秒倒计时，避免误触

### 修复
- **后台自动下载走旧解析链路**：同一篇小红书作品，手动解析成功、后台自动下载却因图片是 `http://` 被系统明文流量策略拦下（`Cleartext HTTP traffic not permitted`）。现在两条路统一走同一个解析入口，并在解析层与下载器各加一层 https 兜底
- 小红书 `No video formats found`（yt-dlp 解析器已失效）
- 小红书缺 `xsec_token` 时拿到空数据
- 页面内嵌状态含 `new Map([])` 导致 JSON 解析失败
- 清除 Cookie 后界面不刷新，需重启才更新
- 小红书登录凭证检测漏判 `web_session`
- 内置浏览器点击页面内「打开 App」时报 `net::ERR_UNKNOWN_URL_SCHEME`

---

## 后续计划

> **3.0 是一次「大大大版本」更新**，核心是把解析能力交给内嵌的 yt-dlp，从此不必为每个新平台单独写解析器。
> 接下来会围绕稳定性迭代：解析失败的真实链接样本、更多站点的 Cookie 适配、以及下载队列的断点续传。
> 遇到解析不了的链接，欢迎带上链接和日志到 Issues 反馈。

---

## 安装

1. 下载 [Releases](https://github.com/ZenithLiteAura/Zeno/releases) 里最新的 `Nezo-<版本>.apk`
2. 允许「未知来源」后安装
3. 首次打开按引导授予通知 / 悬浮窗权限

> **3.0 起 APK 约 36MB**：内置了 Python 3.12 运行时与 yt-dlp（约 10MB），所以体积比 2.x 的 11MB 大不少。
> 也因为是内嵌 Python，**只提供 arm64-v8a（64 位设备）**，32 位机型装不上。

## 构建

JDK 21 + Android SDK 37 + Gradle wrapper（已内置）：

```bash
./gradlew :app:assembleRelease
# 或一键出包（版本校验 / 签名 / 体检）
powershell -ExecutionPolicy Bypass -File tools/build-apk.ps1
```

## 致谢

[NexioSchedule](https://github.com/HaoZai000/NexioSchedule)（dock 实现、引导流程与视觉参考）·
[MiUiX](https://github.com/compose-miuix-ui/miuix)（Compose 组件库）·
[Shizuku](https://github.com/RikkaApps/Shizuku)（shell 进程后台剪贴板）

## 协议

AGPL-3.0，详见 [LICENSE](LICENSE) 与 [NOTICE.md](NOTICE.md)。
