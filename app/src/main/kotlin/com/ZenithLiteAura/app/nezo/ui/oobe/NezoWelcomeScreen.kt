package com.ZenithLiteAura.app.nezo.ui.oobe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ZenithLiteAura.app.nezo.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * 首次启动欢迎页 —— 像素级照搬 NexioSchedule 的 OnboardingWelcomeScreen。
 *
 * 所有数值直接取自 Nexio 源码常量，不要「优化」：
 * - 图标 88dp / squircle 22dp / 1dp 描边 #1F000000，top = maxHeight * 0.27
 * - 字标 40sp Bold / lineHeight 47sp / letterSpacing -0.5sp，top = maxHeight * 0.41 + 13dp
 * - 流光 4 段渐变，周期 8000ms，跨度 1200px
 * - 入场 alpha 60ms 延迟 / 440ms sinOut；缩放 0.5 → 0.95(440ms) → 1.0(700ms cubicOut)
 * - 按钮 1340ms 后入场，450ms cubicOut，scale 0.9 → 1，播完才可点
 */
private const val WORDMARK = "Nezo"

private val WordmarkColors = listOf(
    Color(0xFF3E5A96),
    Color(0xFF1F3560),
    Color(0xFF5A78B0),
    Color(0xFF3E5A96),
)

private const val SHIMMER_PERIOD_MILLIS = 8000
private const val SHIMMER_SPAN = 1200f

private const val INTRO_ALPHA_DELAY_MILLIS = 60
private const val INTRO_ALPHA_MILLIS = 440
private const val INTRO_SCALE_IN_MILLIS = 440
private const val INTRO_SCALE_SETTLE_MILLIS = 700
private const val INTRO_SCALE_FROM = 0.5f
private const val INTRO_SCALE_MID = 0.95f
private const val INTRO_BUTTON_DELAY_MILLIS = 1340
private const val INTRO_BUTTON_MILLIS = 450
private const val INTRO_BUTTON_SCALE_FROM = 0.9f

private val IntroSinOut = Easing { fraction -> sin(fraction * PI.toFloat() / 2f) }
private val IntroCubicOut = Easing { fraction ->
    val inverse = 1f - fraction
    1f - inverse * inverse * inverse
}

/** 背景：三色垂直渐变（Nexio 用动态光效，这里等效还原配色，避免引入整套 BgEffect 依赖） */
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

@Composable
fun NezoWelcomeScreen(
    isDark: Boolean,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val emblemAlpha = remember { Animatable(0f) }
    val emblemScale = remember { Animatable(INTRO_SCALE_FROM) }
    val buttonEnter = remember { Animatable(0f) }
    var introFinished = false
    val finished = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        launch {
            delay(INTRO_ALPHA_DELAY_MILLIS.toLong())
            emblemAlpha.animateTo(1f, tween(INTRO_ALPHA_MILLIS, easing = IntroSinOut))
        }
        launch {
            emblemScale.animateTo(INTRO_SCALE_MID, tween(INTRO_SCALE_IN_MILLIS, easing = IntroSinOut))
            emblemScale.animateTo(1f, tween(INTRO_SCALE_SETTLE_MILLIS, easing = IntroCubicOut))
        }
        launch {
            delay(INTRO_BUTTON_DELAY_MILLIS.toLong())
            buttonEnter.animateTo(1f, tween(INTRO_BUTTON_MILLIS, easing = IntroCubicOut))
            introFinished = true
            finished.floatValue = 1f
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(if (isDark) OobeBackdropDark else OobeBackdropLight)),
    ) {
        val maxH = maxHeight
        val maxW = maxWidth

        // 应用图标：88dp squircle + 1dp 描边
        Image(
            painter = painterResource(R.drawable.nezo_welcome_icon),
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = maxH * 0.27f)
                .size(88.dp)
                .clip(RoundedCornerShape(22.dp))
                .graphicsLayer {
                    alpha = emblemAlpha.value
                    scaleX = emblemScale.value
                    scaleY = emblemScale.value
                },
            contentScale = ContentScale.Crop,
        )

        // 字标：40sp Bold，带横向流动渐变
        WelcomeWordmark(
            alpha = { emblemAlpha.value },
            scale = { emblemScale.value },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = maxH * 0.41f + 13.dp),
            shimmer = true,
        )

        // 底部玻璃箭头按钮：Nexio 原图 276×236dp（可见按钮只占中间约 1/3，其余是辉光）
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val interaction = remember { MutableInteractionSource() }
            Image(
                painter = painterResource(R.drawable.nezo_welcome_button),
                contentDescription = "继续",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = (maxH * 0.21f - 60.dp).coerceAtLeast(0.dp))
                    .size(width = 276.dp, height = 236.dp)
                    .graphicsLayer {
                        val p = buttonEnter.value
                        alpha = p
                        val s = INTRO_BUTTON_SCALE_FROM + (1f - INTRO_BUTTON_SCALE_FROM) * p
                        scaleX = s
                        scaleY = s
                        // 以可见按钮中心（图片高度中段）为缩放锚点
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
                    .then(
                        if (finished.floatValue > 0f) {
                            Modifier.clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = onContinue,
                            )
                        } else {
                            Modifier
                        },
                    ),
                contentScale = ContentScale.FillBounds,
            )
        }
    }
}

/** 字标：渐变随相位横向流动（周期 8000ms，跨度 1200px） */
@Composable
private fun WelcomeWordmark(
    alpha: () -> Float,
    scale: () -> Float,
    shimmer: Boolean,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val style = remember {
        TextStyle(
            fontSize = 40.sp,
            lineHeight = 47.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            textAlign = TextAlign.Center,
        )
    }
    val layout = remember(measurer, style) { measurer.measure(AnnotatedString(WORDMARK), style) }

    val phase: State<Float> = if (shimmer) {
        val transition = rememberInfiniteTransition(label = "wordmarkShimmer")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SHIMMER_PERIOD_MILLIS, easing = LinearEasing)),
            label = "wordmarkPhase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    androidx.compose.foundation.Canvas(
        modifier = modifier
            .size(
                width = with(androidx.compose.ui.platform.LocalDensity.current) {
                    layout.size.width.toDp()
                },
                height = with(androidx.compose.ui.platform.LocalDensity.current) {
                    layout.size.height.toDp()
                },
            )
            .graphicsLayer {
                this.alpha = alpha()
                val s = scale()
                scaleX = s
                scaleY = s
            },
    ) {
        val shift = phase.value * SHIMMER_SPAN - SHIMMER_SPAN / 2f
        drawText(
            textLayoutResult = layout,
            brush = Brush.linearGradient(
                colors = WordmarkColors,
                start = Offset(shift, 0f),
                end = Offset(shift + SHIMMER_SPAN, 0f),
            ),
        )
    }
}

/** 供调试用的纯文字占位（未使用，保留以防预览需要） */
@Composable
internal fun WelcomeTitlePreview() {
    Text(
        text = WORDMARK,
        color = WordmarkColors.first(),
        fontSize = 40.sp,
        fontWeight = FontWeight.Bold,
    )
}
