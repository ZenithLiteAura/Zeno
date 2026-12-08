package com.ZenithLiteAura.app.nezo.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ZenithLiteAura.app.nezo.platform.CaptureToast
import com.ZenithLiteAura.app.nezo.ui.UiActions
import com.ZenithLiteAura.app.nezo.ui.pageContentPadding
import com.clipnest.core.AppSettings
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 收录提示自定义页。
 *
 * 位置调整用**页面内模拟屏幕**（稳定：不依赖悬浮窗权限、不会触发系统窗口测量异常）：
 * 画布按真实屏幕等比缩放，拖动时把画布坐标映射回真实像素坐标。
 */
@Composable
fun CaptureToastPage(
    settings: AppSettings,
    actions: UiActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cs = MiuixTheme.colorScheme
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.coerceAtLeast(320)
    val screenHeight = configuration.screenHeightDp.coerceAtLeast(480)

    fun stepsFor(min: Int, max: Int, step: Int): Int =
        (((max - min) / step) - 1).coerceAtLeast(0)

    val widthSteps = stepsFor(80, screenWidth, 10)
    val opacitySteps = 17
    val durationSteps = stepsFor(100, 10000, 100)

    var widthDp by remember { mutableIntStateOf(settings.toastWidthDp.coerceIn(80, screenWidth)) }
    // 真实像素坐标（TOP|START 语义）；MIN_VALUE 表示未设置
    var rawX by remember { mutableIntStateOf(settings.toastRawX) }
    var rawY by remember { mutableIntStateOf(settings.toastRawY) }
    var opacity by remember { mutableFloatStateOf(settings.toastOpacity.coerceIn(0.1f, 1f)) }
    var durationMs by remember { mutableIntStateOf(settings.toastDurationMs.coerceIn(100, 10000)) }
    var showIcon by remember { mutableStateOf(settings.toastShowIcon) }

    fun commit(block: (AppSettings) -> AppSettings) = actions.updateSettings(block)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic(),
        contentPadding = pageContentPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "toast-position") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(
                    text = "在下面的模拟屏幕里拖动提示条",
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(10.dp))
                ToastPositionCanvas(
                    rawX = rawX,
                    rawY = rawY,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    toastWidthDp = widthDp,
                    opacity = opacity,
                    showIcon = showIcon,
                    onDrag = { nx, ny ->
                        rawX = nx
                        rawY = ny
                    },
                    onDragEnd = {
                        commit { s -> s.copy(toastRawX = rawX, toastRawY = rawY) }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = if (rawX == Int.MIN_VALUE) "位置 默认" else "已自定义位置",
                        style = MiuixTheme.textStyles.footnote2,
                        color = cs.onSurfaceVariantSummary,
                    )
                    Text(
                        text = if (rawX == Int.MIN_VALUE) "" else "($rawX, $rawY) px",
                        style = MiuixTheme.textStyles.footnote2,
                        color = cs.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item(key = "toast-sliders") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    SliderRow(
                        label = "宽度",
                        valueText = "${widthDp}dp",
                        value = widthDp.toFloat(),
                        range = 80f..screenWidth.toFloat(),
                        steps = widthSteps,
                        onValueChange = { widthDp = it.roundToInt() },
                        onFinished = { commit { s -> s.copy(toastWidthDp = widthDp) } },
                    )
                    SliderRow(
                        label = "不透明度",
                        valueText = "${(opacity * 100).roundToInt()}%",
                        value = opacity,
                        range = 0.1f..1f,
                        steps = opacitySteps,
                        onValueChange = { opacity = it },
                        onFinished = { commit { s -> s.copy(toastOpacity = opacity) } },
                    )
                    SliderRow(
                        label = "显示时长",
                        valueText = "${durationMs}ms",
                        value = durationMs.toFloat(),
                        range = 100f..10000f,
                        steps = durationSteps,
                        onValueChange = { durationMs = it.roundToInt() },
                        onFinished = { commit { s -> s.copy(toastDurationMs = durationMs) } },
                    )
                    SettingsPlainSwitch(
                        title = "显示图标",
                        checked = showIcon,
                        onCheckedChange = { on ->
                            showIcon = on
                            commit { s -> s.copy(toastShowIcon = on) }
                        },
                    )
                }
            }
        }

        item(key = "toast-preview") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Button(
                    onClick = { CaptureToast.preview(context) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text("在真实位置预览")
                }
                Spacer(Modifier.height(8.dp))
                // 用带底色的次级按钮，不用纯文字 TextButton（否则容易被当成说明文字）
                Button(
                    onClick = {
                        widthDp = 240
                        rawX = Int.MIN_VALUE
                        rawY = 0
                        opacity = 1f
                        durationMs = 800
                        showIcon = true
                        commit { s ->
                            s.copy(
                                toastWidthDp = 240,
                                toastRawX = Int.MIN_VALUE,
                                toastRawY = 0,
                                toastOpacity = 1f,
                                toastDurationMs = 800,
                                toastShowIcon = true,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    colors = ButtonDefaults.buttonColors(
                        color = cs.secondaryContainer,
                        contentColor = cs.onSecondaryContainer,
                    ),
                ) {
                    Text("恢复默认", style = MiuixTheme.textStyles.button)
                }
            }
        }

        item(key = "foot") { Spacer(Modifier.height(8.dp)) }
    }
}

/**
 * 模拟屏幕：按真实屏幕等比缩放，拖动映射回真实像素坐标。
 *
 * 画布固定 300dp 高、宽度铺满；`scale` 是「画布 1px 对应多少真实 px」。
 */
@Composable
private fun ToastPositionCanvas(
    rawX: Int,
    rawY: Int,
    screenWidth: Int,
    screenHeight: Int,
    toastWidthDp: Int,
    opacity: Float,
    showIcon: Boolean,
    onDrag: (Int, Int) -> Unit,
    onDragEnd: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(cs.surfaceContainer)
            .border(1.dp, cs.outline.copy(alpha = 0.3f), RoundedCornerShape(18.dp)),
    ) {
        val canvasW = constraints.maxWidth.toFloat()
        val canvasH = constraints.maxHeight.toFloat()
        val realWpx = with(density) { screenWidth.dp.toPx() }
        val realHpx = with(density) { screenHeight.dp.toPx() }
        val scale = minOf(canvasW / realWpx, canvasH / realHpx).coerceAtLeast(0.0001f)

        val toastW = with(density) { toastWidthDp.dp.toPx() } * scale
        val toastH = with(density) { 52.dp.toPx() } * scale

        val maxX = (canvasW - toastW).coerceAtLeast(0f)
        val maxY = (canvasH - toastH).coerceAtLeast(0f)

        // 画布内的当前位置用**本地状态**维护：拖动期间只改它，不回读父状态，
        // 避免「按下瞬间用旧值重算」造成的跳位。松手后父状态变化时才重新同步。
        fun canvasXOf(raw: Int): Float =
            if (raw == Int.MIN_VALUE) maxX / 2f else (raw * scale).coerceIn(0f, maxX)

        fun canvasYOf(raw: Int): Float =
            if (rawX == Int.MIN_VALUE && raw == 0) (realHpx * 0.75f * scale).coerceIn(0f, maxY)
            else (raw * scale).coerceIn(0f, maxY)

        var posX by remember { mutableFloatStateOf(canvasXOf(rawX)) }
        var posY by remember { mutableFloatStateOf(canvasYOf(rawY)) }
        var draggingNow by remember { mutableStateOf(false) }

        // 不拖动时才跟随外部设置（松手保存后、恢复默认后）
        androidx.compose.runtime.LaunchedEffect(rawX, rawY, draggingNow, scale, maxX, maxY) {
            if (!draggingNow) {
                posX = canvasXOf(rawX)
                posY = canvasYOf(rawY)
            }
        }

        Spacer(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(cs.outline.copy(alpha = 0.25f)),
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(posX.roundToInt(), posY.roundToInt()) }
                .width(with(density) { toastW.toDp() })
                .height(with(density) { toastH.toDp() })
                .clip(RoundedCornerShape(14.dp))
                .background(cs.primary.copy(alpha = (0.18f * opacity + 0.06f).coerceIn(0f, 1f)))
                .border(1.5.dp, cs.primary.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                .pointerInput(toastWidthDp, screenWidth, screenHeight, scale) {
                    detectDragGestures(
                        onDragStart = { draggingNow = true },
                        onDragEnd = {
                            draggingNow = false
                            onDragEnd()
                        },
                        onDragCancel = {
                            draggingNow = false
                            onDragEnd()
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        // 纯增量：以当前画布位置为基准累加，绝不重算
                        posX = (posX + dragAmount.x).coerceIn(0f, maxX)
                        posY = (posY + dragAmount.y).coerceIn(0f, maxY)
                        // 画布 px → 真实 px
                        onDrag(
                            (posX / scale).roundToInt(),
                            (posY / scale).roundToInt(),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showIcon) {
                    Icon(
                        imageVector = MiuixIcons.Alarm,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = "已收录 · 示例作者",
                    style = MiuixTheme.textStyles.footnote2,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.headline1,
                color = cs.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = valueText,
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            valueRange = range,
            steps = steps,
            onValueChangeFinished = onFinished,
        )
    }
}
