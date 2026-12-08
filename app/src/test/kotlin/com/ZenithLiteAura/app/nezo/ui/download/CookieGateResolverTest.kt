package com.ZenithLiteAura.app.nezo.ui.download

import com.ZenithLiteAura.app.nezo.platform.cookie.CookieStore
import com.clipnest.core.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieGateResolverTest {

    private val noCookie: (CookieStore.Site) -> Boolean = { false }
    private val hasCookie: (CookieStore.Site) -> Boolean = { true }

    @Test
    fun `抽不出链接时不弹窗`() {
        val gate = CookieGateResolver.decide("随便一段没有链接的文字", AppSettings(), noCookie)
        assertTrue(gate is CookieGateResolver.Gate.Go)
        assertEquals(true, (gate as CookieGateResolver.Gate.Go).useCookie)
    }

    @Test
    fun `抖音不弹窗`() {
        val gate = CookieGateResolver.decide(
            "https://v.douyin.com/abc123/",
            AppSettings(),
            noCookie,
        )
        assertTrue(gate is CookieGateResolver.Gate.Go)
    }

    @Test
    fun `B站未决策时弹窗且需求为画质`() {
        val gate = CookieGateResolver.decide(
            "https://www.bilibili.com/video/BV1xx411c7mD",
            AppSettings(),
            noCookie,
        )
        assertTrue(gate is CookieGateResolver.Gate.Ask)
        val req = (gate as CookieGateResolver.Gate.Ask).request
        assertEquals(CookieStore.Site.Bilibili, req.site)
        assertEquals(CookieStore.CookieNeed.QUALITY, req.need)
        assertEquals(false, req.hasCookie)
    }

    @Test
    fun `小红书未决策时弹窗且需求为必须登录`() {
        val gate = CookieGateResolver.decide(
            "https://www.xiaohongshu.com/explore/abc",
            AppSettings(),
            hasCookie,
        )
        assertTrue(gate is CookieGateResolver.Gate.Ask)
        val req = (gate as CookieGateResolver.Gate.Ask).request
        assertEquals(CookieStore.CookieNeed.REQUIRED, req.need)
        assertEquals(true, req.hasCookie)
    }

    @Test
    fun `已决策使用则直接带 Cookie 解析`() {
        val settings = AppSettings(cookieDecisions = mapOf("bilibili" to CookieGateResolver.DECISION_USE))
        val gate = CookieGateResolver.decide(
            "https://www.bilibili.com/video/BV1xx411c7mD",
            settings,
            noCookie,
        )
        assertTrue(gate is CookieGateResolver.Gate.Go)
        assertEquals(true, (gate as CookieGateResolver.Gate.Go).useCookie)
    }

    @Test
    fun `已决策不用则解析不带 Cookie`() {
        val settings = AppSettings(cookieDecisions = mapOf("bilibili" to CookieGateResolver.DECISION_SKIP))
        val gate = CookieGateResolver.decide(
            "https://www.bilibili.com/video/BV1xx411c7mD",
            settings,
            hasCookie,
        )
        assertTrue(gate is CookieGateResolver.Gate.Go)
        assertEquals(false, (gate as CookieGateResolver.Gate.Go).useCookie)
    }

    @Test
    fun `分享文案里带链接也能识别`() {
        val gate = CookieGateResolver.decide(
            "7.43 复制打开抖音，看看【作品】https://www.bilibili.com/video/BV1xx411c7mD 快来",
            AppSettings(),
            noCookie,
        )
        assertTrue(gate is CookieGateResolver.Gate.Ask)
        assertEquals(CookieStore.Site.Bilibili, (gate as CookieGateResolver.Gate.Ask).request.site)
    }

    @Test
    fun `withDecision 不影响其它平台`() {
        val base = mapOf("youtube" to CookieGateResolver.DECISION_SKIP)
        val next = CookieGateResolver.withDecision(base, CookieStore.Site.Bilibili, use = true)
        assertEquals(CookieGateResolver.DECISION_USE, next["bilibili"])
        assertEquals(CookieGateResolver.DECISION_SKIP, next["youtube"])
        assertEquals(2, next.size)
    }
}
