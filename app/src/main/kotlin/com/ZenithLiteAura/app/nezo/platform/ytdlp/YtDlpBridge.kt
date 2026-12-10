package com.ZenithLiteAura.app.nezo.platform.ytdlp

import android.content.Context
import com.chaquo.python.Kwarg
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import java.io.File

/**
 * 内嵌 yt-dlp（Chaquopy + Python 3.12）。
 *
 * - **抖音不走这里**，由 Kotlin 原生 `DouyinPlatformResolver` 处理
 * - 其他平台默认交给 yt-dlp
 * - Python 侧脚本 `nezo_ytdlp.py` 负责调用 yt-dlp，统一返回 JSON 字符串
 * - 所有调用都在单线程串行执行：Chaquopy 的 GIL 与 yt-dlp 都不是线程安全的
 */
object YtDlpBridge {

    private const val MODULE = "nezo_ytdlp"

    private val lock = Any()
    private var module: PyObject? = null
    private var initError: String? = null

    /** Python 运行时是否可用（首次调用会初始化，约 1~2 秒）。 */
    fun ensureReady(context: Context): Result<Unit> = synchronized(lock) {
        initError?.let { return Result.failure(IllegalStateException(it)) }
        module?.let { return Result.success(Unit) }

        return runCatching {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(context.applicationContext))
            }
            module = Python.getInstance().getModule(MODULE)
            PlatformLog.info("yt-dlp 模块已加载")
            Unit
        }.onFailure { error ->
            initError = error.message ?: "Python 初始化失败"
            PlatformLog.warn("yt-dlp 初始化失败：$initError / ${error.message}")
        }
    }

    /** 内嵌 yt-dlp 版本，供设置页显示（失败返回 null）。 */
    fun version(context: Context): String? = synchronized(lock) {
        ensureReady(context).getOrNull() ?: return null
        return runCatching {
            val json = module!!.callAttr("version").toString()
            Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
        }.getOrNull()
    }

    /**
     * 解析链接，返回 [ProbeResult]。
     *
     * @param cookieFile 已归一化的 Netscape Cookie 文件；null 表示不带 Cookie
     */
    fun probe(context: Context, url: String, cookieFile: File?): ProbeResult = synchronized(lock) {
        ensureReady(context).onFailure {
            return ProbeResult(false, "python_init_failed", it.message ?: "Python 未就绪", null)
        }
        return runCatching {
            val json = module!!.callAttr(
                "probe",
                url,
                cookieFile?.absolutePath ?: "",
                "",
            ).toString()
            parseProbe(json)
        }.getOrElse {
            PlatformLog.warn("yt-dlp probe 异常：${it.message}")
            ProbeResult(false, "python_call_failed", it.message ?: "调用失败", null)
        }
    }

    /**
     * 下载到指定目录，返回文件路径列表。
     */
    fun download(
        context: Context,
        url: String,
        outDir: File,
        cookieFile: File?,
        filenameHint: String = "",
    ): DownloadResult = synchronized(lock) {
        ensureReady(context).onFailure {
            return DownloadResult(false, "python_init_failed", it.message ?: "Python 未就绪", emptyList())
        }
        return runCatching {
            val json = module!!.callAttr(
                "download",
                url,
                outDir.absolutePath,
                cookieFile?.absolutePath ?: "",
                filenameHint,
                *emptyArray<Kwarg>(),
            ).toString()
            parseDownload(json)
        }.getOrElse {
            DownloadResult(false, "python_call_failed", it.message ?: "调用失败", emptyList())
        }
    }

    /** 分别返回视频轨与音频轨直链（B站 DASH 分离流）。失败返回 null。 */
    fun videoAudioUrls(context: Context, url: String, cookieFile: File?): Pair<String, String>? =
        synchronized(lock) {
            ensureReady(context).getOrNull() ?: return null
            return runCatching {
                val json = module!!.callAttr(
                    "video_audio_urls",
                    url,
                    cookieFile?.absolutePath ?: "",
                ).toString()
                val obj = com.google.gson.JsonParser.parseString(json).asJsonObject
                if (obj.get("ok")?.asBoolean != true) return null
                val v = obj.get("videoUrl")?.asString.orEmpty()
                val a = obj.get("audioUrl")?.asString.orEmpty()
                v to a
            }.getOrNull()
        }

    /** yt-dlp 支持的全部站点名（已排序）。失败返回空列表。 */
    fun listSites(context: Context): List<String> = synchronized(lock) {
        ensureReady(context).getOrNull() ?: return emptyList()
        return runCatching {
            val json = module!!.callAttr("list_sites").toString()
            val obj = com.google.gson.JsonParser.parseString(json).asJsonObject
            if (obj.get("ok")?.asBoolean != true) return emptyList()
            obj.getAsJsonArray("sites")?.mapNotNull { it.asString }.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** 让 yt-dlp 判断该 URL 属于哪个站点；不支持返回 null。 */
    fun matchSite(context: Context, url: String): String? = synchronized(lock) {
        ensureReady(context).getOrNull() ?: return null
        return runCatching {
            val json = module!!.callAttr("match_site", url).toString()
            val obj = com.google.gson.JsonParser.parseString(json).asJsonObject
            if (obj.get("ok")?.asBoolean != true) return null
            obj.get("name")?.asString?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun parseProbe(json: String): ProbeResult {
        val obj = runCatching { com.google.gson.JsonParser.parseString(json).asJsonObject }.getOrNull()
            ?: return ProbeResult(false, "bad_json", "Python 返回了无法解析的内容", null)
        val ok = obj.get("ok")?.asBoolean ?: false
        if (!ok) {
            return ProbeResult(
                ok = false,
                code = obj.get("code")?.asString ?: "parse_failed",
                message = obj.get("message")?.asString ?: "解析失败",
                work = null,
                detail = obj.get("detail")?.asString,
            )
        }
        val formats = obj.getAsJsonArray("formats")?.mapNotNull { element ->
            val f = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val u = f.get("url")?.asString ?: return@mapNotNull null
            YtDlpFormat(
                url = u,
                ext = f.get("ext")?.asString.orEmpty(),
                width = f.get("width")?.asInt ?: 0,
                height = f.get("height")?.asInt ?: 0,
                vcodec = f.get("vcodec")?.asString.orEmpty(),
                acodec = f.get("acodec")?.asString.orEmpty(),
                filesize = f.get("filesize")?.asLong ?: 0L,
                filesizeApprox = f.get("filesizeApprox")?.asLong ?: 0L,
                tbr = f.get("tbr")?.asDouble ?: 0.0,
            )
        }.orEmpty()

        return ProbeResult(
            ok = true,
            code = "",
            message = "",
            work = YtDlpWork(
                id = obj.get("id")?.asString.orEmpty(),
                title = obj.get("title")?.asString.orEmpty(),
                uploader = obj.get("uploader")?.asString.orEmpty(),
                thumbnail = obj.get("thumbnail")?.asString.orEmpty(),
                duration = obj.get("duration")?.asDouble ?: 0.0,
                extractor = obj.get("extractor")?.asString.orEmpty(),
                webpageUrl = obj.get("webpageUrl")?.asString.orEmpty(),
                directUrl = obj.get("directUrl")?.asString.orEmpty(),
                ext = obj.get("ext")?.asString.orEmpty(),
                formats = formats,
            ),
        )
    }

    private fun parseDownload(json: String): DownloadResult {
        val obj = runCatching { com.google.gson.JsonParser.parseString(json).asJsonObject }.getOrNull()
            ?: return DownloadResult(false, "bad_json", "Python 返回了无法解析的内容", emptyList())
        val ok = obj.get("ok")?.asBoolean ?: false
        if (!ok) {
            return DownloadResult(
                ok = false,
                code = obj.get("code")?.asString ?: "download_failed",
                message = obj.get("message")?.asString ?: "下载失败",
                files = emptyList(),
            )
        }
        val files = obj.getAsJsonArray("files")?.mapNotNull { it.asString }.orEmpty()
        return DownloadResult(true, "", "", files)
    }
}

data class YtDlpFormat(
    val url: String,
    val ext: String,
    val width: Int,
    val height: Int,
    val vcodec: String,
    val acodec: String,
    val filesize: Long,
    /** yt-dlp 给的估算体积（filesize 为空时用） */
    val filesizeApprox: Long = 0,
    /** 总码率 kbps；两者都缺失时按 时长 × 码率 估算 */
    val tbr: Double = 0.0,
)

data class YtDlpWork(
    val id: String,
    val title: String,
    val uploader: String,
    val thumbnail: String,
    val duration: Double,
    val extractor: String,
    val webpageUrl: String,
    val directUrl: String,
    val ext: String,
    val formats: List<YtDlpFormat>,
)

data class ProbeResult(
    val ok: Boolean,
    val code: String,
    val message: String,
    val work: YtDlpWork?,
    val detail: String? = null,
)

data class DownloadResult(
    val ok: Boolean,
    val code: String,
    val message: String,
    val files: List<String>,
)
