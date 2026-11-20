# Nezo

**常驻安卓的剪贴板收藏器 + 抖音 / 小红书 / B站 / 快手 解析下载工具。**

复制分享文案，Nezo 自动收进主页；粘贴作品链接可解析并下载图片 ZIP / 视频 ZIP。
纯本地：收录内容只存手机应用私有目录，不上传；只有解析 / 下载 / 检查更新时联网。

| 项目 | 值 |
|---|---|
| 应用名 | Nezo |
| 包名 | `com.ZenithLiteAura.app.nezo` |
| 版本 | **2.9.2**（versionCode 23） |
| 要求 | Android 8.0+（minSdk 26 / targetSdk 37） |
| 界面 | Kotlin + Jetpack Compose + MiUiX |

---

## 本次更新（2.9.2）

### 新增
- **下载完成归档**：下载后自动校验产物，主页显示「已下载 / 校验未通过」，通过后自动移入回收站，可恢复或彻底删除。
- **首页长按多选**：一键「自动下载」选中项（图文 → 图片 ZIP，视频 → 视频 ZIP），另可批量收藏 / 删除。
- **日志与诊断**：实时日志（级别着色、换行 / 复制 / 导出）、采集状态持久化、历史记录保留 50 份。
- **更多清晰度**：解析结果可选择清晰度（抖音多码率、B站多档）。

### 改进
- 图标：修复四角白边，自适应图标前景放大到 67%，整体更饱满。
- 收录提示：前台不再弹「已收录」，只在列表高亮新增项；后台顶部滑入、0.8 秒自动消失，不遮挡底栏。
- Shizuku：修复「连上即被回收」与 Android 17 兼容问题；不支持时提示改用 Magisk 模块。
- 页面滚动位置保持（进出子页不回顶部）；返回首页不再出现灰色蒙层；下载页首次进入可正常滚动。
- 悬浮球重做：玻璃质感、矢量图标、贴边吸附、静止变淡、位置记忆。

### 修复
- 后台轮询线程崩溃、提示叠加遮挡 dock、下载页首次无法下滑、系统通知反复刷新导致闪烁、自家日志被误收录进主页。

### 说明
- Android 10+ 系统限制：后台读剪贴板需 Shizuku（无线调试启动）或 Magisk 模块；否则用「分享到 Nezo / 悬浮球」两条零权限通路。

---

## 后续计划

> **2.9.2 如果没有恶性 bug，近期将不再更新版本。**
> 接下来的精力会集中在下一个**大版本**上，下一次更新会是一次「大大大版本」更新。
> 期间如果发现问题，欢迎在 Issues 反馈；严重问题会以补丁形式修复。

---

## 安装

1. 下载 [Releases](https://github.com/ZenithLiteAura/Zeno/releases) 里最新的 `Nezo-<版本>.apk`
2. 允许「未知来源」后安装
3. 首次打开按需授予通知权限；悬浮球需额外授予悬浮窗权限

## 构建

JDK 21 + Android SDK 37 + Gradle wrapper（已内置）：

```bash
./gradlew :app:assembleRelease
# 或一键出包（版本校验 / 签名 / 体检）
powershell -ExecutionPolicy Bypass -File tools/build-apk.ps1
```

## 致谢

[NexioSchedule](https://github.com/HaoZai000/NexioSchedule)（dock 实现与视觉参考）·
[MiUiX](https://github.com/compose-miuix-ui/miuix)（Compose 组件库）·
[Shizuku](https://github.com/RikkaApps/Shizuku)（shell 进程后台剪贴板）

## 协议

AGPL-3.0，详见 [LICENSE](LICENSE) 与 [NOTICE.md](NOTICE.md)。
