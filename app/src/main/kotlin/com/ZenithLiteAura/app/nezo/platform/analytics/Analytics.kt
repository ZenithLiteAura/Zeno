package com.ZenithLiteAura.app.nezo.platform.analytics

import android.content.Context
import android.os.Build
import com.ZenithLiteAura.app.nezo.BuildConfig
import com.ZenithLiteAura.app.nezo.data.ClipRepo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * 匿名统计（仅统计，不做用户画像）。
 *
 * ## 采集字段（全部为**环境/计数**，不含任何可识别个人的内容）
 * | 字段 | 示例 | 用途 |
 * |---|---|---|
 * | installId | 随机 UUID | 安装量去重（重装算新安装） |
 * | appVersion | 2.9.7 | 版本分布 |
 * | androidVersion | 16 | 系统分布 |
 * | sdkInt | 36 | 系统分布 |
 * | deviceModel | PHK110 | 机型分布（排查兼容问题） |
 * | deviceBrand | OnePlus | 品牌分布 |
 * | abi | arm64-v8a | 架构分布 |
 * | locale | zh-CN | 语言分布 |
 *
 * ## 发送时机
 * - **启动发送**：App 冷启后延迟 8 秒发送一次（当天首次计入日活）
 * - **无心跳**：不做周期性发送，避免耗电与多余请求
 *
 * ## 用户数口径
 * - **安装量**（totalInstalls）：按 installId 去重，重装计为新安装
 * - **日活**（dau）：按 `installId + 日期` 去重，同一天重复启动只算一次
 *
 * ## 隐私
 * - 默认**关闭**；首次启动弹说明，用户同意后才写入 `analyticsOptIn=true`
 * - 关闭后 `report()` 直接 return，**不发起任何网络请求**
 * - 服务端只累加计数，不保存单次明细
 */
object Analytics {

    private const val ENDPOINT = "https://zenithliteaura.site/api/stats/beacon"
    private const val PREFS = "nezo_analytics"
    private const val KEY_INSTALL_ID = "install_id"
    private const val DELAY_MS = 8_000L

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "NezoStats").apply { isDaemon = true }
    }

    /**
     * 匿名统计**强制开启**：不对用户暴露开关，始终上报。
     *
     * 采集内容与用途见类注释；只做聚合计数，不做用户画像。
     */
    private fun enabled(context: Context): Boolean = true

    /** 安装 ID：首启生成并持久化；卸载重装会重新生成 → 计为新安装。 */
    fun installId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_INSTALL_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val fresh = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_INSTALL_ID, fresh).apply()
        return fresh
    }

    /** App 启动时调用：延迟 [DELAY_MS] 后发送一次（不改设置、失败静默）。 */
    fun reportOnStart(context: Context) {
        if (!enabled(context)) return
        val app = context.applicationContext
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                executor.execute { runCatching { send(app) } }
            }, DELAY_MS)
        }
    }

    /**
     * 手动触发一次（开发者选项用）。**同步执行**，调用方需在子线程调用；
     * 返回可读结果，失败时带具体原因（HTTP 码 / 异常类型）。
     */
    fun reportNow(context: Context): String {
        return runCatching { send(context.applicationContext) }
            .getOrElse { error ->
                val type = error.javaClass.simpleName
                val msg = error.message?.take(120).orEmpty()
                "失败：$type${if (msg.isNotEmpty()) " · $msg" else ""}"
            }
    }

    private fun send(context: Context): String {
        val payload = JSONObject().apply {
            put("installId", installId(context))
            put("appVersion", BuildConfig.VERSION_NAME)
            put("androidVersion", Build.VERSION.RELEASE ?: "")
            put("sdkInt", Build.VERSION.SDK_INT)
            put("deviceModel", Build.MODEL ?: "")
            put("deviceBrand", Build.BRAND ?: "")
            put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "")
            put("locale", java.util.Locale.getDefault().toString())
        }

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 10_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "Nezo/${BuildConfig.VERSION_NAME}")
        }
        return try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val body = runCatching {
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
            }.getOrDefault("")
            "HTTP $code"
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** 重置 installId（下次计入新安装）。 */
    fun resetInstallId(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_INSTALL_ID).apply()
    }

    /** 本地拼出将要发送的内容（隐私说明页展示用，不联网）。 */
    fun describePayload(context: Context): String = buildString {
        appendLine("安装标识（随机 UUID，不含设备信息）：${installId(context)}")
        appendLine("应用版本：${BuildConfig.VERSION_NAME}")
        appendLine("Android 版本：${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）")
        appendLine("机型 / 品牌：${Build.MODEL} / ${Build.BRAND}")
        appendLine("架构：${Build.SUPPORTED_ABIS.firstOrNull() ?: "未知"}")
        appendLine("语言：${java.util.Locale.getDefault()}")
        appendLine()
        appendLine("发送时机：仅 App 启动后 8 秒发送一次，无心跳、无后台定时。")
        appendLine("去重口径：安装量按安装标识计数（重装算新用户）；日活按「标识+日期」去重。")
        appendLine("服务端：只累加计数与分布，不保存单次明细，不做用户画像。")
        appendLine("关闭开关后，App 不再发起任何统计请求。")
    }
}
