package com.ZenithLiteAura.app.nezo.platform.xhs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 只测纯解析部分（[XhsResolver.parseHtml]），不碰网络与 Context。
 *
 * 覆盖视频 / 图文 / 各种失败形态，确保字段名与真实页面结构对得上。
 */
class XhsResolverTest {

    private val noteId = "6b114cf60000000012038771"

    private fun htmlWith(state: String): String =
        "<html><head></head><body><script>window.__INITIAL_STATE__=$state</script></body></html>"

    @Test
    fun `视频作品能取到 h264 直链`() {
        val state = """
            {"note":{"noteDetailMap":{"$noteId":{"note":{
              "title":"纯棉白袜就是最舒服的",
              "desc":"测试描述",
              "user":{"nickname":"某用户"},
              "video":{
                "image":{"firstFrame":"https://img.example/cover.jpg"},
                "media":{"stream":{"h264":[
                  {"masterUrl":"https://sns-video.example/720.mp4?sign=abc","width":720,"height":1280}
                ]}}
              },
              "imageList":[{"urlDefault":"https://img.example/1.jpg"}]
            }}}}}
        """.trimIndent()

        val work = XhsResolver.parseHtml(htmlWith(state), noteId, "https://www.xiaohongshu.com/explore/$noteId")
        assertTrue("应解析成功", work != null && work.ok)
        assertEquals("video", work!!.type)
        assertEquals("https://sns-video.example/720.mp4?sign=abc", work.videoUrl)
        assertEquals("1280p", work.videoQuality)
        assertEquals("纯棉白袜就是最舒服的", work.title)
        assertEquals("某用户", work.author)
        assertEquals("https://img.example/cover.jpg", work.coverUrl)
    }

    @Test
    fun `snake_case 字段名也兼容`() {
        val state = """
            {"note":{"noteDetailMap":{"$noteId":{"note":{
              "title":"snake",
              "video":{"media":{"stream":{"h264":[
                {"master_url":"https://v.example/a.mp4","width":1080,"height":1920}
              ]}}}
            }}}}}
        """.trimIndent()

        val work = XhsResolver.parseHtml(htmlWith(state), noteId, "u")
        assertTrue(work != null && work.ok)
        assertEquals("https://v.example/a.mp4", work!!.videoUrl)
        assertEquals("1920p", work.videoQuality)
    }

    @Test
    fun `多档视频取分辨率最高的`() {
        val state = """
            {"note":{"noteDetailMap":{"$noteId":{"note":{
              "title":"多档",
              "video":{"media":{"stream":{"h264":[
                {"masterUrl":"https://v/480.mp4","width":480,"height":854},
                {"masterUrl":"https://v/1080.mp4","width":1080,"height":1920}
              ]}}}
            }}}}}
        """.trimIndent()

        val work = XhsResolver.parseHtml(htmlWith(state), noteId, "u")
        assertEquals("https://v/1080.mp4", work!!.videoUrl)
    }

    @Test
    fun `图文作品取全部图片`() {
        val state = """
            {"note":{"noteDetailMap":{"$noteId":{"note":{
              "title":"图文标题",
              "user":{"nickname":"作者"},
              "imageList":[
                {"urlDefault":"https://img/1.jpg"},
                {"urlDefault":"https://img/2.jpg"},
                {"infoList":[{"url":"https://img/3.jpg"}]}
              ]
            }}}}}
        """.trimIndent()

        val work = XhsResolver.parseHtml(htmlWith(state), noteId, "u")
        assertTrue(work != null && work.ok)
        assertEquals("image", work!!.type)
        assertEquals(3, work.pics.size)
        assertEquals("https://img/1.jpg", work.pics[0])
        assertEquals("https://img/3.jpg", work.pics[2])
    }

    @Test
    fun `noteDetailMap 为空返回 null（未登录场景）`() {
        val state = """{"note":{"noteDetailMap":{}}}"""
        assertNull(XhsResolver.parseHtml(htmlWith(state), noteId, "u"))
    }

    @Test
    fun `没有 INITIAL_STATE 返回 null`() {
        assertNull(XhsResolver.parseHtml("<html><body>登录</body></html>", noteId, "u"))
    }

    @Test
    fun `内嵌状态里的裸 undefined 不会让解析崩掉`() {
        val state = """
            {"note":{"noteDetailMap":{"$noteId":{"note":{
              "title":"含undefined",
              "video":undefined,
              "imageList":[{"urlDefault":"https://img/1.jpg"}]
            }}}}}
        """.trimIndent()

        val work = XhsResolver.parseHtml(htmlWith(state), noteId, "u")
        assertTrue("应能正常解析", work != null && work.ok)
        assertEquals("image", work!!.type)
    }

    @Test
    fun `既无视频也无图片时返回失败`() {
        val state = """
            {"note":{"noteDetailMap":{"$noteId":{"note":{"title":"空作品"}}}}}
        """.trimIndent()

        val work = XhsResolver.parseHtml(htmlWith(state), noteId, "u")
        assertTrue(work != null && !work.ok)
        assertEquals("no_media", work!!.code)
    }

    @Test
    fun `内嵌状态里的 new Map 空构造不会让解析崩掉`() {
        // 真实页面里有 "AiNoteDetailStore":{"noteDetailMap":new Map([])}
        val state = """
            {"note":{"noteDetailMap":{"$noteId":{"note":{"title":"带Map","imageList":[{"urlDefault":"http://img/1.jpg"}]}}}},
             "AiNoteDetailStore":{"noteDetailMap":new Map([])}}
        """.trimIndent()

        val work = XhsResolver.parseHtml(htmlWith(state), noteId, "u")
        assertTrue("应能正常解析", work != null && work.ok)
        assertEquals("image", work!!.type)
        // 图片地址应被归一化为 https
        assertEquals("https://img/1.jpg", work.pics[0])
    }

    @Test
    fun `supports 只认小红书域名`() {
        assertTrue(XhsResolver.supports("https://xhslink.com/o/71BF3n0mHmx"))
        assertTrue(XhsResolver.supports("https://www.xiaohongshu.com/explore/abc"))
        assertTrue(!XhsResolver.supports("https://www.bilibili.com/video/BV1xx"))
        assertTrue(!XhsResolver.supports("https://v.douyin.com/abc"))
    }
}
