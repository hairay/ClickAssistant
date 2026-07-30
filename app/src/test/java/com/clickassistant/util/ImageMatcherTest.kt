package com.clickassistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * ImageMatcher 單元測試（純 JVM 灰階陣列核心）
 */
class ImageMatcherTest {

    /** 把模板嵌入畫面指定位置 */
    private fun embed(screen: IntArray, sw: Int, tpl: IntArray, tw: Int, th: Int, px: Int, py: Int) {
        for (y in 0 until th) {
            for (x in 0 until tw) {
                screen[(py + y) * sw + (px + x)] = tpl[y * tw + x]
            }
        }
    }

    @Test
    fun `finds embedded template at exact position`() {
        val sw = 64; val sh = 48
        val rnd = Random(42)
        val screen = IntArray(sw * sh) { rnd.nextInt(256) }
        val tw = 16; val th = 12
        val tpl = IntArray(tw * th) { rnd.nextInt(256) }
        embed(screen, sw, tpl, tw, th, px = 20, py = 10)

        val r = ImageMatcher.findTemplateGray(screen, sw, sh, tpl, tw, th, 0.8f)

        assertTrue("score=${r.score}", r.found)
        assertEquals(20 + tw / 2f, r.centerX, 1.5f)
        assertEquals(10 + th / 2f, r.centerY, 1.5f)
        assertTrue("score=${r.score}", r.score > 0.95f)
    }

    @Test
    fun `two-stage path works for large template and screen`() {
        // 320x240 畫面 + 48x48 模板 → 觸發 1/4 粗掃 + 微調路徑
        val sw = 320; val sh = 240
        val rnd = Random(7)
        val screen = IntArray(sw * sh) { rnd.nextInt(256) }
        val tw = 48; val th = 48
        val tpl = IntArray(tw * th) { rnd.nextInt(256) }
        embed(screen, sw, tpl, tw, th, px = 100, py = 80)

        val r = ImageMatcher.findTemplateGray(screen, sw, sh, tpl, tw, th, 0.8f)

        assertTrue("score=${r.score}", r.found)
        assertEquals(100 + tw / 2f, r.centerX, 2.5f)
        assertEquals(80 + th / 2f, r.centerY, 2.5f)
        assertTrue("score=${r.score}", r.score > 0.9f)
    }

    @Test
    fun `no match returns low score and not found`() {
        val sw = 64; val sh = 48
        val rnd = Random(1)
        val screen = IntArray(sw * sh) { rnd.nextInt(256) }
        val tpl = IntArray(16 * 12) { rnd.nextInt(256) } // 獨立隨機，未嵌入

        val r = ImageMatcher.findTemplateGray(screen, sw, sh, tpl, 16, 12, 0.8f)

        assertFalse("score=${r.score}", r.found)
        assertTrue("score=${r.score}", r.score < 0.8f)
    }

    @Test
    fun `flat template is rejected`() {
        val sw = 64; val sh = 48
        val screen = IntArray(sw * sh) { it % 256 }
        val tpl = IntArray(16 * 12) { 128 } // 全同色模板

        val r = ImageMatcher.findTemplateGray(screen, sw, sh, tpl, 16, 12, 0.8f)

        assertFalse(r.found)
    }

    @Test
    fun `template larger than screen returns not found`() {
        val screen = IntArray(32 * 32) { 100 }
        val tpl = IntArray(64 * 64) { 200 }

        val r = ImageMatcher.findTemplateGray(screen, 32, 32, tpl, 64, 64, 0.8f)

        assertFalse(r.found)
    }

    @Test
    fun `noisy variant of template still matches above threshold`() {
        val sw = 64; val sh = 48
        val rnd = Random(99)
        val screen = IntArray(sw * sh) { rnd.nextInt(256) }
        val tw = 16; val th = 12
        val tpl = IntArray(tw * th) { rnd.nextInt(256) }
        // 嵌入加 ±8 雜訊的模板
        val noisy = IntArray(tw * th) { (tpl[it] + rnd.nextInt(17) - 8).coerceIn(0, 255) }
        embed(screen, sw, noisy, tw, th, px = 30, py = 20)

        val r = ImageMatcher.findTemplateGray(screen, sw, sh, tpl, tw, th, 0.8f)

        assertTrue("score=${r.score}", r.found)
        assertEquals(30 + tw / 2f, r.centerX, 1.5f)
        assertEquals(20 + th / 2f, r.centerY, 1.5f)
        assertTrue("score=${r.score}", r.score > 0.9f)
    }

    @Test
    fun `brightness shift still matches (ZNCC is brightness invariant)`() {
        val sw = 64; val sh = 48
        val rnd = Random(5)
        val screen = IntArray(sw * sh) { rnd.nextInt(256) }
        val tw = 16; val th = 12
        val tpl = IntArray(tw * th) { rnd.nextInt(200) } // 模板偏暗
        // 嵌入整體調亮 +50 的版本
        val brighter = IntArray(tw * th) { (tpl[it] + 50).coerceIn(0, 255) }
        embed(screen, sw, brighter, tw, th, px = 8, py = 18)

        val r = ImageMatcher.findTemplateGray(screen, sw, sh, tpl, tw, th, 0.8f)

        assertTrue("score=${r.score}", r.found)
        assertTrue("score=${r.score}", r.score > 0.95f)
    }
}
