package com.ZenithLiteAura.app.nezo.ui.oobe

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * 首次启动引导流程。
 *
 * 转场照搬 NexioSchedule 的 OnboardingFlow：
 * 点欢迎页的圆形箭头按钮后，**以该按钮为圆形起点的裁剪区扩张铺满全屏**（morph），
 * 同时欢迎页按进度缩小到 0.8、内容在 40% 处完全淡出；退出就是同一曲线反播。
 * 所以页面之间不是平移也不是淡入淡出，而是「圆形从按钮里长出来」。
 */
enum class OobeStep { Welcome, Terms, Permission, Finish }

private val NezoBlue = Color(0xFF3B7BF6)

private val OobeBackdropLight = listOf(
    Color(0xFFE3EEFF),
    Color(0xFFEFF6FF),
    Color(0xFFF8FBFF),
)
private val OobeBackdropDark = listOf(
    Color(0xFF10161F),
    Color(0xFF141B26),
    Color(0xFF1A2130),
)

/** Nexio 形变时长（翻页使用 FastOutSlowIn 520ms）。 */
private const val MORPH_MILLIS = 520

/** 形变时下层（欢迎页）缩到的比例——Nexio 的 MORPH_BACKGROUND_SHRINK。 */
private const val MORPH_BACKGROUND_SHRINK = 0.8f

/** 内容淡入在形变 40% 处结束（Nexio 的 FADE_IN_END）。 */
private const val FADE_IN_END = 0.4f

/** 与 Nexio WelcomeLayout 对齐的可见按钮直径（dp）与底边比例。 */
private val BUTTON_SIZE_DP = 93.6f
private const val BUTTON_BOTTOM_RATIO = 0.21f

/** 步骤间切换（Nexio TabletTabTransitionSpec）：旧页 1.0→0.98，新页 0.98→1.0，270ms */
private const val STEP_SCALE_MIN = 0.93f
private const val STEP_DURATION_MS = 340

/** 退场（点「开始使用」）：整体缩到 1-0.2、淡出，360ms（Nexio OOBE_FINISH_*） */
private const val FINISH_MILLIS = 360
private const val FINISH_SHRINK = 0.2f

@Composable
fun NezoOnboardingFlow(
    isDark: Boolean,
    onRequestNotification: () -> Unit,
    onRequestOverlay: () -> Unit,
    onOpenShizuku: (() -> Unit)? = null,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var step by remember { mutableIntStateOf(0) }
    var agreed by remember { mutableStateOf(false) }
    var notificationOn by remember { mutableStateOf(false) }
    var overlayOn by remember { mutableStateOf(false) }

    // morph 进度：0 = 停在全屏页面之外（欢迎页），1 = 新页面完全展开
    val morph = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    // 退场：点「开始使用」后整体缩小 + 淡出，播完才回调 onFinished
    var finishing by remember { mutableStateOf(false) }
    val finishProgress = remember { Animatable(0f) }

    val backdrop = Brush.verticalGradient(if (isDark) OobeBackdropDark else OobeBackdropLight)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = finishProgress.value
                val s = 1f - FINISH_SHRINK * p
                scaleX = s
                scaleY = s
                alpha = 1f - p
            }
            .background(backdrop),
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val buttonPx = with(androidx.compose.ui.platform.LocalDensity.current) {
            BUTTON_SIZE_DP.dp.toPx()
        }
        val cx = w / 2f + with(androidx.compose.ui.platform.LocalDensity.current) { 2.9f.dp.toPx() }
        val cy = h - h * BUTTON_BOTTOM_RATIO - with(androidx.compose.ui.platform.LocalDensity.current) { 4.4f.dp.toPx() } - buttonPx / 2f

        // 欢迎页：随形变进度缩小 + 内容淡出
        NezoWelcomeScreen(
            isDark = isDark,
            onContinue = {
                step = 1
                scope.launch {
                    morph.snapTo(0f)
                    morph.animateTo(1f, tween(MORPH_MILLIS, easing = FastOutSlowInEasing))
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = morph.value
                    val scale = 1f + (MORPH_BACKGROUND_SHRINK - 1f) * p
                    scaleX = scale
                    scaleY = scale
                    alpha = 1f - fadeInAlpha(p)
                },
        )

        // 新页面：以上方箭头按钮为圆心扩张的圆形裁剪
        if (morph.value > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val p = morph.value
                        val maxR = kotlin.math.sqrt(
                            maxOf(cx, size.width - cx) * maxOf(cx, size.width - cx) +
                                maxOf(cy, size.height - cy) * maxOf(cy, size.height - cy),
                        )
                        val r = maxR * p
                        if (r <= 0f) return@drawWithContent
                        clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(cx - r, cy - r, cx + r, cy + r)) }) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .background(backdrop),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = fadeInAlpha(morph.value) },
                ) {
                    // 步骤之间（条款→权限→完成）用 Nexio 的 OobeStepPage 效果：
                    // 旧页 1.0→0.98 缩小 + 模糊淡出，新页 0.98→1.0 + 去模糊淡入（270ms）。
                    // 圆形展开只在「欢迎页 → 第一步」那一次。
                    AnimatedContent(
                        targetState = step,
                        transitionSpec = {
                            val forward = targetState > initialState
                            val min = STEP_SCALE_MIN
                            (
                                fadeIn(tween(STEP_DURATION_MS, easing = FastOutSlowInEasing)) +
                                    scaleIn(
                                        initialScale = min,
                                        animationSpec = tween(STEP_DURATION_MS, easing = FastOutSlowInEasing),
                                    )
                                ).togetherWith(
                                fadeOut(tween(STEP_DURATION_MS, easing = FastOutSlowInEasing)) +
                                    scaleOut(
                                        targetScale = min,
                                        animationSpec = tween(STEP_DURATION_MS, easing = FastOutSlowInEasing),
                                    ),
                            )
                        },
                        label = "oobeStep",
                    ) { current ->
                        when (OobeStep.entries[current.coerceIn(0, OobeStep.entries.lastIndex)]) {
                            OobeStep.Welcome -> Unit
                            OobeStep.Terms -> TermsPage(
                                agreed = agreed,
                                onAgree = { agreed = it },
                                onNext = { step = 2 },
                            )

                            OobeStep.Permission -> PermissionPage(
                                notificationOn = notificationOn,
                                overlayOn = overlayOn,
                                onNotification = { notificationOn = it; if (it) onRequestNotification() },
                                onOverlay = { overlayOn = it; if (it) onRequestOverlay() },
                                onShizuku = onOpenShizuku,
                                onNext = { step = 3 },
                            )

                            OobeStep.Finish -> FinishPage(
                                onFinished = {
                                    if (finishing) return@FinishPage
                                    finishing = true
                                    scope.launch {
                                        finishProgress.animateTo(
                                            1f,
                                            tween(FINISH_MILLIS, easing = FastOutSlowInEasing),
                                        )
                                        onFinished()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun fadeInAlpha(progress: Float): Float =
    (progress / FADE_IN_END).coerceIn(0f, 1f)

@Composable
private fun TermsPage(agreed: Boolean, onAgree: (Boolean) -> Unit, onNext: () -> Unit) {
    OobeCard(title = "隐私与条款", subtitle = "Nezo 的数据只保存在本机，不联网、不上传。") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = TERMS_TEXT,
                fontSize = 13.sp,
                lineHeight = 21.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onAgree(!agreed) }
                .padding(vertical = 4.dp),
        ) {
            Checkbox(
                checked = agreed,
                onCheckedChange = { onAgree(it) },
                colors = CheckboxDefaults.colors(checkedColor = NezoBlue),
            )
            Spacer(Modifier.width(8.dp))
            Text("我已阅读并同意上述条款", fontSize = 14.sp)
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onNext,
            enabled = agreed,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = NezoBlue, contentColor = Color.White),
        ) { Text("下一步") }
    }
}

@Composable
private fun PermissionPage(
    notificationOn: Boolean,
    overlayOn: Boolean,
    onNotification: (Boolean) -> Unit,
    onOverlay: (Boolean) -> Unit,
    onShizuku: (() -> Unit)?,
    onNext: () -> Unit,
) {
    OobeCard(title = "必要的权限", subtitle = "都可以稍后在设置里再打开。") {
        Spacer(Modifier.weight(1f))
        PermissionRow("通知权限", "显示收录提示与下载进度", notificationOn, onNotification)
        PermissionRow("悬浮窗权限", "在任意界面点悬浮球一键收录", overlayOn, onOverlay)
        if (onShizuku != null) {
            PermissionRow("后台自动监听（可选）", "需要 Shizuku，不开也能用", false) {
                if (it) onShizuku()
            }
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onNext,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = NezoBlue, contentColor = Color.White),
        ) { Text("继续") }
        TextButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text("跳过") }
    }
}

@Composable
private fun FinishPage(onFinished: () -> Unit) {
    OobeCard(title = "准备好了", subtitle = "复制一条分享链接试试，Nezo 会自动帮你收进来。") {
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onFinished,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = NezoBlue, contentColor = Color.White),
        ) { Text("开始使用", fontWeight = FontWeight.SemiBold) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun OobeCard(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 56.dp),
    ) {
        Text(
            text = title,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        content()
    }
}

@Composable
private fun PermissionRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = NezoBlue),
        )
    }
}

private const val TERMS_TEXT = """Nezo（以下简称"本应用"）是一款本地优先的剪贴板收藏与作品解析下载工具。

一、数据存储
本应用识别的剪贴板内容、收藏条目、设置项均保存在您手机的应用私有目录中，不上传任何服务器，卸载应用即全部删除。

二、匿名统计
本应用会收集以下信息并上报，仅用于统计使用人数与运行环境分布，不做用户画像：
- 随机生成的安装标识（不含 IMEI、设备序列号等任何硬件标识）
- 应用版本、Android 版本、机型、品牌、CPU 架构、系统语言

不会收集您的剪贴板内容、收藏条目、浏览或下载记录。

三、网络使用
仅在以下情况联网：解析作品链接、下载媒体文件、检查应用更新、拉取公告、发送上述匿名统计。除此之外不会发起任何网络请求。

四、权限说明
- 通知：用于显示收录提示与下载进度。
- 悬浮窗：用于在任意界面通过悬浮球一键收录。
- 后台监听（Shizuku，可选）：用于在应用处于后台时读取剪贴板；不开启不影响正常使用。

五、内容责任
本应用仅提供工具能力，您通过本应用下载的内容版权归原作者所有，请勿用于商业传播或二次分发。

六、免责
因系统限制、平台策略调整、网络异常等导致的功能不可用，本应用不承担由此产生的责任。
"""
