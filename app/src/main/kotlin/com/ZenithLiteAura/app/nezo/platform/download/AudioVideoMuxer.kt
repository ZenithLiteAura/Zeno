package com.ZenithLiteAura.app.nezo.platform.download

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import java.io.File
import java.nio.ByteBuffer

/**
 * 音视频合并（不依赖 FFmpeg）。
 *
 * B站 1080p+ 的 DASH 流是**视频轨与音频轨分离**的两个文件，直接保存视频轨会没有声音。
 * 这里用 Android 自带的 [MediaMuxer] 把两个文件按时间戳交织成一个 mp4。
 *
 * 局限：
 * - 只能合并**编码格式兼容**的流（B站 视频 h264/hevc + 音频 aac，muxer 都支持）
 * - 不做转码，因此不会损失画质，速度也很快（只重新封装）
 */
object AudioVideoMuxer {

    /**
     * 把 [videoFile] 与 [audioFile] 合并成 [outputFile]。
     *
     * @return 成功返回 true；任一流读不出来或编码不支持时返回 false（调用方可退化为只保留视频）
     */
    fun mux(videoFile: File, audioFile: File, outputFile: File): Boolean {
        if (!videoFile.isFile || videoFile.length() == 0L) return false
        if (!audioFile.isFile || audioFile.length() == 0L) return false

        var muxer: android.media.MediaMuxer? = null
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()

        return try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrack = selectTrack(videoExtractor, "video/")
            val audioTrack = selectTrack(audioExtractor, "audio/")
            if (videoTrack < 0 || audioTrack < 0) {
                PlatformLog.warn("合并失败：找不到轨道 video=$videoTrack audio=$audioTrack")
                return false
            }

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)

            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val audioFormat = audioExtractor.getTrackFormat(audioTrack)

            outputFile.parentFile?.mkdirs()
            muxer = android.media.MediaMuxer(
                outputFile.absolutePath,
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            val outVideo = muxer.addTrack(videoFormat)
            val outAudio = muxer.addTrack(audioFormat)
            muxer.start()

            val bufferSize = 1 shl 20 // 1MB
            val buffer = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()

            // 两路分别写入；MediaMuxer 会按 buffer 的 presentationTimeUs 自动排序
            copyTrack(videoExtractor, muxer, outVideo, buffer, info)
            copyTrack(audioExtractor, muxer, outAudio, buffer, info)

            muxer.stop()
            PlatformLog.info("音视频合并完成：${outputFile.name}（${outputFile.length()} 字节）")
            true
        } catch (t: Throwable) {
            PlatformLog.warn("音视频合并异常：${t.javaClass.simpleName} ${t.message}")
            runCatching { muxer?.stop() }
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    /** 找出第一条匹配 [mimePrefix] 的轨道索引。 */
    private fun selectTrack(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    /** 把 [extractor] 当前轨道的所有采样写进 [muxer]。 */
    private fun copyTrack(
        extractor: MediaExtractor,
        muxer: android.media.MediaMuxer,
        outTrack: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
    ) {
        while (true) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(outTrack, buffer, info)
            if (!extractor.advance()) break
        }
    }

    /**
     * 便捷入口：合并后删除中间文件。
     */
    fun muxAndCleanup(
        videoFile: File,
        audioFile: File,
        outputFile: File,
    ): Boolean {
        val ok = mux(videoFile, audioFile, outputFile)
        if (ok) {
            runCatching { videoFile.delete() }
            runCatching { audioFile.delete() }
        }
        return ok
    }
}
