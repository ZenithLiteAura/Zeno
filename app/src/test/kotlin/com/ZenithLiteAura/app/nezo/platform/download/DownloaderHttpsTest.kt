package com.ZenithLiteAura.app.nezo.platform.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 下载器的 https 兜底：小红书等 CDN 下发 http 地址时，Android 9+ 会拦成
 * `Cleartext HTTP traffic not permitted`，需要能改写成 https 再试一轮。
 */
class DownloaderHttpsTest {

    @Test
    fun `http 地址会升成 https`() {
        assertEquals(
            "https://sns-webpic-qc.xhscdn.com/a.jpg",
            Downloader().httpsOf("http://sns-webpic-qc.xhscdn.com/a.jpg"),
        )
    }

    @Test
    fun `https 地址不需要重试`() {
        assertNull(Downloader().httpsOf("https://sns-webpic-qc.xhscdn.com/a.jpg"))
    }

    @Test
    fun `非 http 协议不需要重试`() {
        assertNull(Downloader().httpsOf("ftp://example.com/a.jpg"))
        assertNull(Downloader().httpsOf(""))
    }

    @Test
    fun `大写 HTTP 也能识别`() {
        assertEquals(
            "https://example.com/a.jpg",
            Downloader().httpsOf("HTTP://example.com/a.jpg"),
        )
    }

    @Test
    fun `带端口和查询参数时只换协议`() {
        assertEquals(
            "https://cdn.example.com:8080/a.jpg?sign=abc&t=1",
            Downloader().httpsOf("http://cdn.example.com:8080/a.jpg?sign=abc&t=1"),
        )
    }
}
