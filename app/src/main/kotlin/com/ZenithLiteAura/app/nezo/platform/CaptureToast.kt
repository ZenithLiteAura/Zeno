package com.ZenithLiteAura.app.nezo.platform

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.ZenithLiteAura.app.nezo.R
import com.clipnest.core.ClipItem
import kotlin.math.roundToInt

/**
 * 后台收录成功的**悬浮提示**（不是系统通知）。
 *
 * 场景：用户不在 Nezo 前台（分享 / 悬浮球 / 通知按钮 / Shizuku 后台监听）时，收录成功后
 * 弹一个 2 秒自动消失的玻璃小卡片，给一个明确的视觉反馈。
 *
 * 硬性规则（按用户反馈修）：
 * 1. **全局只有一张卡片**：同一 WindowManager + 同一 View 实例；连续收录只更新文字 + 重置计时，绝不叠加；
 * 2. **位置在顶部居中**（`TOP|CENTER_HORIZONTAL`，`y = 状态栏高度 + 16dp`），从上方滑入、绝不遮挡 dock；
 * 3. **宽度自适应内容**（wrap_content，最大约 280dp），标题单行省略；
 * 4. **从上方滑入**（-40dp → 0 + 渐显 180ms），只显示 0.8 秒后淡出；
 *    用 token 防止旧定时器误关新卡片。
 */
object CaptureToast {

    /** 显示 0.8 秒后自动淡出 */
    private const val DURATION_MS = 800L
    /** 滑入动画时长 */
    private const val ANIM_IN_MS = 180L
    /** 滑入起点（从上方 -40dp 滑到 0） */
    private const val SLIDE_IN_DP = 48
    /** 淡出时长 */
    private const val ANIM_OUT_MS = 150L
    /** 两次展示最短间隔（防「点哪都闪」） */
    private const val MIN_INTERVAL_MS = 2000L
    /** 同一文案在该窗口内重复请求直接忽略 */
    private const val SAME_TEXT_MS = 1500L
    /** 顶部距状态栏的间距 */
    private const val TOP_MARGIN_DP = 16
    /** 文字最大宽度：整卡最宽约 240dp（窄条，不通栏） */
    private const val TEXT_MAX_WIDTH_DP = 180
    private const val FALLBACK_STATUS_BAR_DP = 24

    // 玻璃卡片配色（与 dock / 悬浮球一致）
    private const val FILL_LIGHT_TOP = 0xF2FFFFFF.toInt()
    private const val FILL_LIGHT_BOTTOM = 0xE6FFFFFF.toInt()
    private const val FILL_DARK_TOP = 0xB3242424.toInt()
    private const val FILL_DARK_BOTTOM = 0xA81E1E1E.toInt()
    private const val STROKE_LIGHT = 0x66FFFFFF.toInt()
    private const val STROKE_DARK = 0x33FFFFFF.toInt()
    private const val TEXT_PRIMARY_LIGHT = 0xFF17181A.toInt()
    private const val TEXT_SECONDARY_LIGHT = 0xFF5F636C.toInt()
    private const val TEXT_PRIMARY_DARK = 0xFFF2F3F5.toInt()
    private const val TEXT_SECONDARY_DARK = 0xFFB4BAC5.toInt()
    private const val ICON_LIGHT = 0xFF3B7BF6.toInt()
    private const val ICON_DARK = 0xFF8AB4FF.toInt()

    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var card: FrameLayout? = null
    private var titleView: TextView? = null
    private var bodyView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var density = 2f

    /** 每次 show/隐藏都自增；旧的 postDelayed 任务 token 不匹配就作废 */
    private var dismissToken = 0

    /** 节流：上次真正展示的时间/文案（SystemClock.elapsedRealtime） */
    private var lastShowAt = 0L
    private var lastTextKey = ""
    private var lastTextAt = 0L

    /** 展示结果：调用方据此决定是否还要发系统通知（避免双闪） */
    enum class Result { SHOWN, THROTTLED, NO_PERMISSION }

    /**
 * 展示一条「已收录」提示。内部保证主线程、权限、异常兜底。
 * 节流：两次展示至少间隔 [MIN_INTERVAL_MS]，同一文案 [SAME_TEXT_MS] 内直接忽略。
 */
    fun show(context: Context, item: ClipItem): Result {
        return runCatching {
            val appContext = context.applicationContext
            density = appContext.resources.displayMetrics.density
            if (!PermissionHelper.hasOverlay(appContext)) return Result.NO_PERMISSION

            if (!isMainThread()) {
                mainHandler.post { show(appContext, item) }
                return Result.SHOWN
            }

            val now = android.os.SystemClock.elapsedRealtime()
            val textKey = "${item.platformName}|${item.title}|${item.url}"
            if (now - lastShowAt < MIN_INTERVAL_MS) return Result.THROTTLED
            if (textKey == lastTextKey && now - lastTextAt < SAME_TEXT_MS) return Result.THROTTLED

            ensureCard(appContext) ?: return Result.NO_PERMISSION
            lastShowAt = now
            lastTextKey = textKey
            lastTextAt = now

            bind(item)
            attach()
            scheduleDismiss()
            if (card != null) Result.SHOWN else Result.NO_PERMISSION
        }.onFailure { PlatformLog.warn("悬浮提示显示失败：${it.message}") }.getOrDefault(Result.NO_PERMISSION)
    }

    /** 立刻收起（切换页面/关闭时用） */
    fun dismiss() {
        runCatching {
            if (!isMainThread()) {
                mainHandler.post { dismiss() }
                return
            }
            dismissToken++   // 作废所有旧定时器
            val view = card ?: return
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .setDuration(ANIM_OUT_MS)
                .withEndAction {
                    runCatching { windowManager?.removeView(view) }
                    view.alpha = 1f
                    view.translationY = 0f
                }
                .start()
        }
    }

    // ── 单例卡片 ──────────────────────────────────────────────────────────

    private fun ensureCard(context: Context): FrameLayout? {
        card?.let { return it }

        val manager = runCatching { context.getSystemService(WindowManager::class.java) }.getOrNull()
            ?: return null
        windowManager = manager

        val night = isNightMode(context)

        val container = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                gradientType = GradientDrawable.LINEAR_GRADIENT
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = if (night) {
                    intArrayOf(FILL_DARK_TOP, FILL_DARK_BOTTOM)
                } else {
                    intArrayOf(FILL_LIGHT_TOP, FILL_LIGHT_BOTTOM)
                }
                setStroke(dp(1), if (night) STROKE_DARK else STROKE_LIGHT)
            }
            elevation = dp(10).toFloat()
        }

        // 宽度自适应内容：row 用 WRAP_CONTENT，文字有 maxWidth 上限
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(14), dp(10))
        }

        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_stat_clipnest)
            colorFilter = PorterDuffColorFilter(if (night) ICON_DARK else ICON_LIGHT, PorterDuff.Mode.SRC_IN)
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })

        val textColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val title = TextView(context).apply {
            setTextColor(if (night) TEXT_PRIMARY_DARK else TEXT_PRIMARY_LIGHT)
            textSize = 13.5f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(TEXT_MAX_WIDTH_DP)
            setTypeface(typeface, Typeface.BOLD)
        }
        val body = TextView(context).apply {
            setTextColor(if (night) TEXT_SECONDARY_DARK else TEXT_SECONDARY_LIGHT)
            textSize = 12f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(TEXT_MAX_WIDTH_DP)
            setPadding(0, dp(2), 0, 0)
        }
        textColumn.addView(title)
        textColumn.addView(body)
        row.addView(textColumn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        container.addView(
            row,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarHeight(context) + dp(TOP_MARGIN_DP)
        }

        card = container
        params = layoutParams
        titleView = title
        bodyView = body
        return container
    }

    private fun bind(item: ClipItem) {
        val platform = item.platformName.ifBlank { "链接" }
        titleView?.text = "已收录 · $platform"
        bodyView?.text = item.title.ifBlank { item.url }.ifBlank { "已保存到收件箱" }
    }

    /** 已 attach 就只更新内容；未 attach 才 addView（配合 token 保证不会叠第二张） */
    private fun attach() {
        val view = card ?: return
        val layoutParams = params ?: return
        val manager = windowManager ?: return

        view.animate().cancel()

        if (view.parent != null) {
            // 连续收录：只更新文字，不重新播放入场动画
            runCatching { manager.updateViewLayout(view, layoutParams) }
            view.alpha = 1f
            view.translationY = 0f
            return
        }

        // 从上方 -40dp 滑入 + 渐显（AnimationSet 等价实现）
        view.alpha = 0f
        view.translationY = -dp(SLIDE_IN_DP).toFloat()
        runCatching {
            manager.addView(view, layoutParams)
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(ANIM_IN_MS)
                .start()
        }.onFailure {
            PlatformLog.warn("悬浮提示 addView 失败：${it.message}")
        }
    }

    private fun scheduleDismiss() {
        val token = ++dismissToken
        mainHandler.postDelayed({
            if (token == dismissToken) dismiss()
        }, DURATION_MS)
    }

    // ── 尺寸 / 主题 ───────────────────────────────────────────────────────

    /** 状态栏高度：优先资源 `status_bar_height`，拿不到就用 24dp 兜底 */
    private fun statusBarHeight(context: Context): Int {
        val resources = context.resources
        val id = runCatching { resources.getIdentifier("status_bar_height", "dimen", "android") }.getOrDefault(0)
        val fromRes = if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        return if (fromRes > 0) fromRes else dp(FALLBACK_STATUS_BAR_DP)
    }

    private fun isNightMode(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun dp(value: Int): Int = (value * density).roundToInt().coerceAtLeast(1)
}