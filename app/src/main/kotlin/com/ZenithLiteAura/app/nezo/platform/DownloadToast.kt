package com.ZenithLiteAura.app.nezo.platform

import android.annotation.SuppressLint
import android.content.Context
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
import kotlin.math.roundToInt

/**
 * 下载完成/失败的**顶部滑下提示条**（白色玻璃卡片）。
 *
 * 用户要求：下载完成通知改成「从最上面弹下来」的提示条，替代原来那种只闪一下的系统通知观感。
 *
 * - 从顶部滑下：`translationY -48dp → 0`，200ms；
 * - 白色玻璃卡片，显示约 2 秒后滑回上方消失；
 * - 文案：`下载完成 · <标题>` / `下载失败 · <原因>`；
 * - 单例 View，连续任务只更新文字 + 重置计时，不会叠；
 * - `FLAG_NOT_TOUCHABLE`，不拦截触摸；有悬浮窗权限才显示。
 */
object DownloadToast {

    private const val DURATION_MS = 2000L
    private const val SLIDE_MS = 200L
    private const val SLIDE_DP = 48
    private const val TOP_MARGIN_DP = 16
    private const val TEXT_MAX_WIDTH_DP = 220
    private const val FALLBACK_STATUS_BAR_DP = 24

    private const val FILL_TOP = 0xF2FFFFFF.toInt()
    private const val FILL_BOTTOM = 0xE6FFFFFF.toInt()
    private const val STROKE = 0x33000000
    private const val TEXT_PRIMARY = 0xFF17181A.toInt()
    private const val ICON_ACCENT = 0xFF3B7BF6.toInt()

    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var card: FrameLayout? = null
    private var titleView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var density = 2f
    private var dismissToken = 0

    fun showDone(context: Context, title: String): Boolean =
        show(context, "下载完成 · ${title.ifBlank { "抖音作品" }}")

    fun showFailed(context: Context, title: String, reason: String): Boolean =
        show(context, "下载失败 · ${reason.ifBlank { title.ifBlank { "请重试" } }}")

    private fun show(context: Context, text: String): Boolean {
        return runCatching {
            val appContext = context.applicationContext
            density = appContext.resources.displayMetrics.density
            if (!PermissionHelper.hasOverlay(appContext)) return false

            if (!isMainThread()) {
                mainHandler.post { show(appContext, text) }
                return true
            }

            ensureCard(appContext) ?: return false
            titleView?.text = text
            attach()
            scheduleDismiss()
            card != null
        }.onFailure { PlatformLog.warn("下载提示显示失败：${it.message}") }.getOrDefault(false)
    }

    fun dismiss() {
        runCatching {
            if (!isMainThread()) {
                mainHandler.post { dismiss() }
                return
            }
            dismissToken++
            val view = card ?: return
            view.animate().cancel()
            view.animate()
                .translationY(-dp(SLIDE_DP).toFloat())
                .alpha(0f)
                .setDuration(SLIDE_MS)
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

        val container = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                gradientType = GradientDrawable.LINEAR_GRADIENT
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(FILL_TOP, FILL_BOTTOM)
                setStroke(dp(1), STROKE)
            }
            elevation = dp(10).toFloat()
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(14), dp(10))
        }

        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_stat_clipnest)
            colorFilter = PorterDuffColorFilter(ICON_ACCENT, PorterDuff.Mode.SRC_IN)
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })

        val title = TextView(context).apply {
            setTextColor(TEXT_PRIMARY)
            textSize = 13.5f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(TEXT_MAX_WIDTH_DP)
            setTypeface(typeface, Typeface.BOLD)
        }
        row.addView(
            title,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )

        container.addView(
            row,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarHeight(context) + dp(TOP_MARGIN_DP)
        }

        card = container
        params = layoutParams
        titleView = title
        return container
    }

    private fun attach() {
        val view = card ?: return
        val layoutParams = params ?: return
        val manager = windowManager ?: return

        view.animate().cancel()

        if (view.parent != null) {
            // 连续任务：只更新文字
            runCatching { manager.updateViewLayout(view, layoutParams) }
            view.alpha = 1f
            view.translationY = 0f
            return
        }

        // 从最上面滑下来（-48dp → 0）
        view.alpha = 0f
        view.translationY = -dp(SLIDE_DP).toFloat()
        runCatching {
            manager.addView(view, layoutParams)
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(SLIDE_MS)
                .start()
        }.onFailure { PlatformLog.warn("下载提示 addView 失败：${it.message}") }
    }

    private fun scheduleDismiss() {
        val token = ++dismissToken
        mainHandler.postDelayed({
            if (token == dismissToken) dismiss()
        }, DURATION_MS)
    }

    // ── 尺寸 / 主题 ───────────────────────────────────────────────────────

    private fun statusBarHeight(context: Context): Int {
        val resources = context.resources
        val id = runCatching { resources.getIdentifier("status_bar_height", "dimen", "android") }.getOrDefault(0)
        val fromRes = if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        return if (fromRes > 0) fromRes else dp(FALLBACK_STATUS_BAR_DP)
    }

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun dp(value: Int): Int = (value * density).roundToInt().coerceAtLeast(1)
}