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
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.ZenithLiteAura.app.nezo.R
import com.ZenithLiteAura.app.nezo.data.ClipRepo
import com.clipnest.core.AppSettings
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
 * 2. **位置在底部居中（dock 上方、偏中间）**（`TOP|CENTER_HORIZONTAL`，`y = 状态栏高度 + 16dp`），从上方滑入、绝不遮挡 dock；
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
    private var iconView: ImageView? = null
    private var params: WindowManager.LayoutParams? = null

    // 拖拽调位模式（设置页用）
    private var dragMode = false
    private var dragCallbackX: ((Int, Int) -> Unit)? = null
    private var dragFinish: ((Int, Int) -> Unit)? = null
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragStartOffX = 0
    private var dragStartOffY = 0
    private var dragStartLpX = 0
    private var dragStartLpY = 0
    private var grabOffsetX = 0f
    private var grabOffsetY = 0f
    private var currentOffsetX = 0
    private var currentOffsetY = 0

    /** 当前展示配置（来自 AppSettings，默认值与旧观感一致） */
    private var currentOpacity = 1f
    private var currentDurationMs = 800L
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
    fun show(context: Context, item: ClipItem): Result = showInternal(context, item, force = false)

    /**
     * 设置页「预览」用：立即按当前设置弹一次（跳过 2s/同文案节流）。
     */
    fun preview(context: Context) {
        val fake = ClipItem(
            id = "preview",
            platform = "douyin",
            platformName = "抖音",
            author = "预览",
            title = "这是收录提示的预览标题",
            url = "https://example.com/nezo-preview",
        )
        showInternal(context, fake, force = true)
    }

    /**
     * 全屏拖拽调位（设置页用）：按当前设置弹出一条**不自动消失**的提示，
     * 用户可在整个屏幕上直接拖动它，松手即写回 `toastOffsetXDp/toastOffsetYDp`。
     *
     * 与 [preview] 的区别：不自动消失、可拖动、拖动量直接是真实屏幕像素，无需换算。
     */
    fun startDragPicker(
        context: Context,
        onOffsetChanged: (x: Int, y: Int) -> Unit,
        onFinish: (x: Int, y: Int) -> Unit,
    ) {
        val appContext = context.applicationContext
        runOnMain {
            runCatching {
                density = appContext.resources.displayMetrics.density
                if (!PermissionHelper.hasOverlay(appContext)) return@runCatching
                // 关键：旧窗口可能是在 dragMode=false 时创建的（带 FLAG_NOT_TOUCHABLE），
                // 必须销毁重建，否则永远收不到触摸事件。
                runCatching {
                    card?.let { old -> runCatching { windowManager?.removeView(old) } }
                }
                card = null
                params = null
                titleView = null
                bodyView = null
                iconView = null

                dragMode = true
                dragCallbackX = onOffsetChanged
                dragFinish = onFinish
                val fake = ClipItem(
                    id = "drag",
                    platform = "douyin",
                    platformName = "抖音",
                    author = "拖动我调整位置",
                    title = "松手即保存",
                    url = "https://example.com/nezo-drag",
                )
                showInternal(appContext, fake, force = true)
            }
        }
    }

    /** 退出拖拽模式并移除提示（设置页离开时调用） */
    fun stopDragPicker() {
        runOnMain {
            dragMode = false
            runCatching {
                card?.let { runCatching { windowManager?.removeView(it) } }
                card = null
            }
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    private fun showInternal(context: Context, item: ClipItem, force: Boolean): Result {
        return runCatching {
            val appContext = context.applicationContext
            density = appContext.resources.displayMetrics.density
            if (!PermissionHelper.hasOverlay(appContext)) {
                PlatformLog.warn("拖动调位：没有悬浮窗权限")
                return Result.NO_PERMISSION
            }
            // 拖动模式必须无视节流，否则打开开关后立刻调用会被 THROTTLED 吞掉，
            // 表现为「提示条根本没出现 / 松手不保存」
            if (dragMode) {
                PlatformLog.info("拖动调位：开始显示可拖动提示条")
            }

            if (!isMainThread()) {
                mainHandler.post { showInternal(appContext, item, force) }
                return Result.SHOWN
            }

            val now = android.os.SystemClock.elapsedRealtime()
            val textKey = "${item.platformName}|${item.title}|${item.url}"
            if (!force) {
                if (now - lastShowAt < MIN_INTERVAL_MS) return Result.THROTTLED
                if (textKey == lastTextKey && now - lastTextAt < SAME_TEXT_MS) return Result.THROTTLED
            }

            ensureCard(appContext) ?: return Result.NO_PERMISSION

            val settings = currentSettings()
            currentOpacity = settings.toastOpacity.coerceIn(0.1f, 1f)
            currentDurationMs = settings.toastDurationMs.coerceIn(100, 10_000).toLong()
            applyCardConfig(appContext, settings)

            lastShowAt = now
            lastTextKey = textKey
            lastTextAt = now

            bind(item)
            card?.alpha = 1f
            attach()
            // 拖拽调位模式：常驻显示，直到用户关闭开关或离开页面
            if (dragMode) {
                // 记住当前偏移，作为拖动起点
                val settings2 = currentSettings()
                currentOffsetX = settings2.toastOffsetXDp
                currentOffsetY = settings2.toastOffsetYDp
            } else {
                scheduleDismiss()
            }
            if (card != null) Result.SHOWN else Result.NO_PERMISSION
        }.onFailure { PlatformLog.warn("悬浮提示显示失败：${it.message}") }.getOrDefault(Result.NO_PERMISSION)
    }

    private fun currentSettings(): AppSettings =
        runCatching { ClipRepo.settings.value }.getOrDefault(AppSettings())

    /**
     * 把设置里的宽度/偏移/不透明度/图标开关应用到窗口。
     * 支持「全屏任意位置」：宽度 80dp~屏宽、y 导航栏~屏高-卡片高-8dp、x ±屏宽/2。
     */
    private fun applyCardConfig(context: Context, settings: AppSettings) {
        val layoutParams = params ?: return
        val metrics = context.resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val screenWidthDp = (screenW / density).toInt().coerceAtLeast(80)

        // 1) 宽度：80dp ~ 屏幕宽度（不再夹死在 600dp）
        val widthDp = settings.toastWidthDp.coerceIn(80, screenWidthDp)
        layoutParams.width = dp(widthDp)
        // 高度也给定值上限，避免 NO_LIMITS + WRAP_CONTENT 触发测量异常
        layoutParams.height = dp(60)
        layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT

        // 2) 位置：**绝对窗口坐标**。拖动时保存的就是 lp.x / lp.y 本身，
        //    显示时原样套回去，不做任何 baseY 换算（之前换算不一致导致「一直在中间」）。
        //    不夹取：允许半出屏。
        val hasCustom = settings.toastRawX != Int.MIN_VALUE
        if (hasCustom) {
            // TOP|START + 绝对 px；夹在屏幕内（不越界 → 不崩溃）
            layoutParams.gravity = Gravity.TOP or Gravity.START
            val maxX = (screenW - dp(widthDp)).coerceAtLeast(0)
            val maxY = (screenH - dp(60)).coerceAtLeast(0)
            layoutParams.x = settings.toastRawX.coerceIn(0, maxX)
            layoutParams.y = settings.toastRawY.coerceIn(0, maxY)
        } else {
            // 从未拖动过：默认位置 = 水平居中、屏幕 3/4 高度处
            layoutParams.gravity = Gravity.TOP or Gravity.START
            layoutParams.x = (screenW - dp(widthDp)) / 2
            layoutParams.y = screenH * 3 / 4
        }

        iconView?.visibility = if (settings.toastShowIcon) View.VISIBLE else View.GONE

        val textMax = dp((widthDp - 70).coerceAtLeast(60))
        titleView?.maxWidth = textMax
        bodyView?.maxWidth = textMax

        card?.alpha = currentOpacity
    }

    /** 立刻收起（切换页面/关闭时用） */
    fun dismiss() {
        runCatching {
            if (!isMainThread()) {
                mainHandler.post { dismiss() }
                return
            }
            dismissToken++
            val view = card ?: return
            view.animate().cancel()
            view.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
            view.animate()
                .alpha(0f)
                .setDuration(ANIM_OUT_MS)
                .withEndAction {
                    // 等一帧再移除：立刻 remove 会与最后一帧渲染竞争，表现为「闪一下」
                    view.post {
                        runCatching { windowManager?.removeView(view) }
                        runCatching { view.setLayerType(android.view.View.LAYER_TYPE_NONE, null) }
                        if (card === view) card = null
                    }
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
                (if (dragMode) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
            PixelFormat.TRANSLUCENT,
        ).apply {
            // TOP|START：x/y 都是距屏幕左上角的绝对像素，拖动和显示用同一坐标系
            gravity = Gravity.TOP or Gravity.START
            y = screenHeight(context) * 3 / 4
            x = 0
            // 关掉系统窗口过渡：否则系统的 enter/exit 动画会和我们的 alpha 叠加，表现为闪一下
            windowAnimations = 0
        }

        // 拖拽模式：容器 + 所有子视图都转发到同一个拖动处理（子视图默认会吃掉触摸）
        val dragHandler: (android.view.View, android.view.MotionEvent) -> Boolean = handler@{ v, event ->
            if (!dragMode) return@handler false
            val lp = params ?: return@handler false
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    // 记录「手指相对卡片左上角」的偏移：抓取点
                    val target = card
                    val loc = IntArray(2)
                    target?.getLocationOnScreen(loc)
                    grabOffsetX = event.rawX - loc[0]
                    grabOffsetY = event.rawY - loc[1]
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    // 直接用「手指屏幕绝对位置 - 抓取点」算窗口位置：与任何缓存无关，绝不可能拖不动
                    // 保持 TOP|CENTER_HORIZONTAL：x 是「相对水平居中」的偏移，不会和 WRAP_CONTENT 打架
                    lp.gravity = android.view.Gravity.TOP or android.view.Gravity.START
                    val sw = screenWidth(context)
                    val sh = screenHeight(context)
                    val target = card
                    val w = target?.width?.takeIf { it > 0 } ?: (sw / 2)
                    val h = target?.height?.takeIf { it > 0 } ?: dp(60)
                    // 夹在屏幕内：不越界就不会触发系统的测量异常（NO_LIMITS 已移除）
                    lp.x = (event.rawX - grabOffsetX).toInt().coerceIn(0, (sw - w).coerceAtLeast(0))
                    lp.y = (event.rawY - grabOffsetY).toInt().coerceIn(0, (sh - h).coerceAtLeast(0))
                    runCatching { card?.let { cv -> windowManager?.updateViewLayout(cv, lp) } }
                    true
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    currentOffsetX = lp.x
                    currentOffsetY = lp.y
                    dragCallbackX?.invoke(currentOffsetX, currentOffsetY)
                    dragFinish?.invoke(currentOffsetX, currentOffsetY)
                    true
                }
                else -> false
            }
        }
        container.setOnTouchListener(dragHandler)

        card = container
        params = layoutParams
        titleView = title
        bodyView = body
        iconView = icon
        return container
    }

    private fun bind(item: ClipItem) {
        val platform = item.platformName.ifBlank { "链接" }
        titleView?.text = "已收录 · $platform"
        bodyView?.text = item.title.ifBlank { item.url }.ifBlank { "已保存到收件箱" }
    }

    /** 已 attach 就只更新内容；未 attach 才 addView（配合 token 保证不会叠第二张） */
    private fun attach() {
        PlatformLog.info("拖动调位：attach() card=${card != null} parent=${card?.parent != null} dragMode=$dragMode")
        val view = card ?: return
        val layoutParams = params ?: return
        val manager = windowManager ?: return

        view.animate().cancel()

        if (view.parent != null) {
            // 连续收录：只更新文字，不重新播放入场动画
            runCatching { manager.updateViewLayout(view, layoutParams) }
            view.alpha = currentOpacity
            view.translationY = 0f
            return
        }

        // 从上方 -40dp 滑入 + 渐显（AnimationSet 等价实现）
        view.alpha = 0f
        view.translationY = -dp(SLIDE_IN_DP).toFloat()
        runCatching {
            manager.addView(view, layoutParams)
            view.animate()
                .alpha(currentOpacity)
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
        }, currentDurationMs)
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

    private fun runOnMain(block: () -> Unit) {
        if (isMainThread()) block() else mainHandler.post(block)
    }

    private fun screenWidth(context: Context): Int =
        context.resources.displayMetrics.widthPixels

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun dp(value: Int): Int = (value * density).roundToInt().coerceAtLeast(1)

    /** 导航栏高度：底部提示的偏移基准 */
    private fun navBarHeight(context: android.content.Context): Int {
        val res = context.resources
        val id = res.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else dp(24)
    }

    /** 屏幕高度（用于把底部提示再往上抬 1/4 屏） */
    private fun screenHeight(context: android.content.Context): Int =
        context.resources.displayMetrics.heightPixels
}