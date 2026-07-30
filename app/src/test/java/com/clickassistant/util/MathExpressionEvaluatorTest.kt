package com.clickassistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MathExpressionEvaluator 單元測試
 */
class MathExpressionEvaluatorTest {

    private val DELTA = 0.0001

    @Test
    fun `plain number returns its value`() {
        assertEquals(540.0, MathExpressionEvaluator.eval("540"), DELTA)
        assertEquals(960.5, MathExpressionEvaluator.eval("960.5"), DELTA)
        assertEquals(-12.0, MathExpressionEvaluator.eval("-12"), DELTA)
    }

    @Test
    fun `arithmetic precedence is respected`() {
        assertEquals(200.0, MathExpressionEvaluator.eval("100+50*2"), DELTA)
        assertEquals(300.0, MathExpressionEvaluator.eval("(100+50)*2"), DELTA)
        assertEquals(7.0, MathExpressionEvaluator.eval("10-6/2"), DELTA)
        assertEquals(1.0, MathExpressionEvaluator.eval("10%3"), DELTA)
    }

    @Test
    fun `power operator works`() {
        assertEquals(8.0, MathExpressionEvaluator.eval("2^3"), DELTA)
        assertEquals(9.0, MathExpressionEvaluator.eval("3^2"), DELTA)
    }

    @Test
    fun `division by zero returns zero`() {
        assertEquals(0.0, MathExpressionEvaluator.eval("10/0"), DELTA)
        assertEquals(0.0, MathExpressionEvaluator.eval("10%0"), DELTA)
    }

    @Test
    fun `screen variables resolve`() {
        assertEquals(540.0, MathExpressionEvaluator.eval("w/2", screenWidth = 1080), DELTA)
        assertEquals(1200.0, MathExpressionEvaluator.eval("h/2", screenHeight = 2400), DELTA)
        assertEquals(540.0, MathExpressionEvaluator.eval("width/2", screenWidth = 1080), DELTA)
        assertEquals(1200.0, MathExpressionEvaluator.eval("height/2", screenHeight = 2400), DELTA)
    }

    @Test
    fun `run variables resolve`() {
        assertEquals(30.0, MathExpressionEvaluator.eval("run*10", currentRun = 3), DELTA)
        assertEquals(30.0, MathExpressionEvaluator.eval("n*10", currentRun = 3), DELTA)
        assertEquals(30.0, MathExpressionEvaluator.eval("i*10", currentRun = 3), DELTA)
        assertEquals(30.0, MathExpressionEvaluator.eval("loop*10", currentRun = 3), DELTA)
    }

    @Test
    fun `functions work`() {
        assertEquals(20.0, MathExpressionEvaluator.eval("max(10,20)"), DELTA)
        assertEquals(10.0, MathExpressionEvaluator.eval("min(10,20)"), DELTA)
        assertEquals(5.0, MathExpressionEvaluator.eval("abs(-5)"), DELTA)
        assertEquals(3.0, MathExpressionEvaluator.eval("floor(3.7)"), DELTA)
        assertEquals(4.0, MathExpressionEvaluator.eval("ceil(3.2)"), DELTA)
        assertEquals(4.0, MathExpressionEvaluator.eval("round(3.5)"), DELTA)
    }

    @Test
    fun `complex expression combines variables and functions`() {
        // 常見腳本場景：每輪往下偏移 100 像素，但不超過螢幕高度
        assertEquals(
            500.0,
            MathExpressionEvaluator.eval("min(h-100, 200+run*100)", currentRun = 3, screenHeight = 2400),
            DELTA
        )
    }

    @Test
    fun `invalid expression falls back to zero`() {
        assertEquals(0.0, MathExpressionEvaluator.eval("w/2+"), DELTA)
        assertEquals(0.0, MathExpressionEvaluator.eval("((("), DELTA)
        assertEquals(0.0, MathExpressionEvaluator.eval(""), DELTA)
    }

    @Test
    fun `NaN and Infinity are sanitized to zero`() {
        // sqrt(-1) → NaN、10^400 → Infinity、字面值 NaN / Infinity，一律歸零避免手勢 Path 崩潰
        assertEquals(0.0, MathExpressionEvaluator.eval("sqrt(-1)"), DELTA)
        assertEquals(0.0, MathExpressionEvaluator.eval("10^400"), DELTA)
        assertEquals(0.0, MathExpressionEvaluator.eval("NaN"), DELTA)
        assertEquals(0.0, MathExpressionEvaluator.eval("Infinity"), DELTA)
    }

    @Test
    fun `min and max with single argument return that argument`() {
        // 單引數時回傳原值，不再被預設第二引數 0.0 影響
        assertEquals(5.0, MathExpressionEvaluator.eval("min(5)"), DELTA)
        assertEquals(5.0, MathExpressionEvaluator.eval("max(5)"), DELTA)
        assertEquals(-3.0, MathExpressionEvaluator.eval("min(-3)"), DELTA)
    }

    @Test
    fun `isValid detects good and bad expressions`() {
        assertTrue(MathExpressionEvaluator.isValid("540"))
        assertTrue(MathExpressionEvaluator.isValid("w/2+run*10"))
        assertTrue(MathExpressionEvaluator.isValid("max(100, h/2)"))
        assertFalse(MathExpressionEvaluator.isValid("w/2+"))
        assertFalse(MathExpressionEvaluator.isValid("((("))
        assertFalse(MathExpressionEvaluator.isValid(""))
    }
}
