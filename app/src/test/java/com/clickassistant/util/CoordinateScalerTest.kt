package com.clickassistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * CoordinateScaler 單元測試（15% 差異門檻策略）
 */
class CoordinateScalerTest {

    private val DELTA = 0.0001f

    @Test
    fun `same size returns 1 (no scaling)`() {
        assertEquals(1.0f, CoordinateScaler.computeScale(1080, 1080), DELTA)
    }

    @Test
    fun `small difference within 15 percent returns 1 (same device, nav bar diff)`() {
        // 錄製 2400、當前 2340：差 60px = 2.5% → 不縮放
        assertEquals(1.0f, CoordinateScaler.computeScale(2400, 2340), DELTA)
    }

    @Test
    fun `large difference over 15 percent scales (cross device)`() {
        // 錄製 1080、當前 1440：差 360px = 25% → 縮放 1440/1080
        assertEquals(1440f / 1080f, CoordinateScaler.computeScale(1080, 1440), DELTA)
    }

    @Test
    fun `shrink direction also scales`() {
        // 錄製 1440、當前 1080：差 360px = 33% → 縮放 1080/1440
        assertEquals(1080f / 1440f, CoordinateScaler.computeScale(1440, 1080), DELTA)
    }

    @Test
    fun `invalid sizes return 1`() {
        assertEquals(1.0f, CoordinateScaler.computeScale(0, 1080), DELTA)
        assertEquals(1.0f, CoordinateScaler.computeScale(1080, 0), DELTA)
        assertEquals(1.0f, CoordinateScaler.computeScale(-100, 1080), DELTA)
    }

    @Test
    fun `threshold boundary behaves consistently`() {
        // 門檻以「當前尺寸」為基準：recorded=1150, current=1000 → 差 150 = 1000*15%，不大於 15% → 不縮放
        assertEquals(1.0f, CoordinateScaler.computeScale(1150, 1000), DELTA)
        // 超過 15%：recorded=1160, current=1000 → 差 160 > 150 → 縮放
        assertNotEquals(1.0f, CoordinateScaler.computeScale(1160, 1000))
    }
}
