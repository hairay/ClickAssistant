package com.clickassistant.util

import kotlin.math.sqrt

/**
 * 圖片模板匹配器 — 以零均值正規化互相關 (ZNCC) 在螢幕截圖中搜尋模板圖
 *
 * 效能策略（兩階段搜尋）：
 * 1. 粗掃：螢幕與模板皆縮至 1/4 解析度，配合積分圖 (Summed Area Table) 全圖掃描
 * 2. 微調：於粗掃最佳位置附近，以全解析度做 ±10px 範圍細掃
 * 1080x2400 全圖 + 96x96 模板約 0.1~0.5 秒完成
 *
 * findTemplateGray 為純 JVM 實作（不依賴 Android），可單元測試。
 */
object ImageMatcher {

    data class Result(
        val found: Boolean,
        val centerX: Float = 0f,
        val centerY: Float = 0f,
        val score: Float = 0f   // ZNCC 相似度 -1.0 ~ 1.0，越接近 1 越相似
    )

    private const val COARSE_SCALE = 4     // 粗掃縮放倍率
    private const val COARSE_MIN_TPL = 6   // 粗掃階段模板最小邊長（小於此則直接全解析度掃描）
    private const val FINE_RADIUS = 10     // 微調搜尋半徑 (px)

    /** Android Bitmap 入口 */
    fun findTemplate(
        screen: android.graphics.Bitmap,
        template: android.graphics.Bitmap,
        threshold: Float
    ): Result {
        if (template.width < 8 || template.height < 8) return Result(found = false)
        if (template.width > screen.width || template.height > screen.height) return Result(found = false)

        // 螢幕灰階陣列走可重用 Buffer：1080x2400 單次配置約 20MB，頻繁比對會造成 GC 壓力
        val size = screen.width * screen.height
        val buffers = obtainScreenBuffers(size)
        try {
            fillGray(screen, buffers.first, buffers.second)
            val tGray = toGrayArray(template)
            return findTemplateGray(buffers.second, screen.width, screen.height, tGray, template.width, template.height, threshold)
        } finally {
            releaseScreenBuffers(buffers)
        }
    }

    // ---- 螢幕像素/灰階 Buffer 重用池（單組借出/歸還；並發呼叫時各自配置，不共用同一組） ----

    private val screenBufferLock = Any()
    private var pooledPixels: IntArray? = null
    private var pooledGray: IntArray? = null

    private fun obtainScreenBuffers(size: Int): Pair<IntArray, IntArray> {
        synchronized(screenBufferLock) {
            val p = pooledPixels
            val g = pooledGray
            if (p != null && g != null && p.size >= size && g.size >= size) {
                // 借出期間清空池內引用，確保同時間只有一個呼叫端使用該組 Buffer
                pooledPixels = null
                pooledGray = null
                return Pair(p, g)
            }
        }
        return Pair(IntArray(size), IntArray(size))
    }

    private fun releaseScreenBuffers(buffers: Pair<IntArray, IntArray>) {
        synchronized(screenBufferLock) {
            // 僅保留容量更大的 Buffer 組，供下次比對重用
            if ((pooledPixels?.size ?: 0) < buffers.first.size) {
                pooledPixels = buffers.first
                pooledGray = buffers.second
            }
        }
    }

    /** Bitmap 像素讀入 pixels，並轉為灰階亮度 (Rec.601) 寫入 gray（兩陣列長度皆須 ≥ w*h） */
    private fun fillGray(bitmap: android.graphics.Bitmap, pixels: IntArray, gray: IntArray) {
        val w = bitmap.width
        val h = bitmap.height
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val size = w * h
        for (i in 0 until size) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = (r * 299 + g * 587 + b * 114) / 1000
        }
    }

    /** 純 JVM 核心：灰階陣列模板匹配（0~255 亮度值） */
    fun findTemplateGray(
        sGray: IntArray, sw: Int, sh: Int,
        tGray: IntArray, tw: Int, th: Int,
        threshold: Float
    ): Result {
        if (tw > sw || th > sh || tw < 4 || th < 4) return Result(found = false)

        val ctw = tw / COARSE_SCALE
        val cth = th / COARSE_SCALE

        // 模板夠大時走兩階段（粗掃 → 微調）；太小則直接全解析度掃描
        if (ctw >= COARSE_MIN_TPL && cth >= COARSE_MIN_TPL) {
            val cw = sw / COARSE_SCALE
            val ch = sh / COARSE_SCALE
            val cScreen = downscaleNearest(sGray, sw, sh, COARSE_SCALE)
            val cTpl = downscaleNearest(tGray, tw, th, COARSE_SCALE)
            val coarse = scanAll(cScreen, cw, ch, cTpl, ctw, cth)
            if (coarse.score <= -1.5f) return Result(found = false, score = coarse.score) // 模板全同色

            val approxX = coarse.x * COARSE_SCALE
            val approxY = coarse.y * COARSE_SCALE
            val fine = scanRegion(
                sGray, sw, tGray, tw, th,
                minX = (approxX - FINE_RADIUS).coerceIn(0, sw - tw),
                maxX = (approxX + FINE_RADIUS).coerceIn(0, sw - tw),
                minY = (approxY - FINE_RADIUS).coerceIn(0, sh - th),
                maxY = (approxY + FINE_RADIUS).coerceIn(0, sh - th)
            )
            return Result(
                found = fine.score >= threshold,
                centerX = fine.x + tw / 2f,
                centerY = fine.y + th / 2f,
                score = fine.score
            )
        }

        val direct = scanRegion(sGray, sw, tGray, tw, th, 0, sw - tw, 0, sh - th)
        return Result(
            found = direct.score >= threshold,
            centerX = direct.x + tw / 2f,
            centerY = direct.y + th / 2f,
            score = direct.score
        )
    }

    internal data class Pos(val x: Int, val y: Int, val score: Float)

    /** 模板統計量；模板全同色時回傳 null（無法匹配） */
    private class TemplateStats(t: IntArray) {
        val sum: Double
        val mean: Double
        val energy: Double

        init {
            val n = t.size.toDouble()
            var s = 0.0
            for (v in t) s += v
            sum = s
            mean = s / n
            var sq = 0.0
            for (v in t) { val d = v - mean; sq += d * d }
            energy = sqrt(sq)
        }

        val isFlat: Boolean get() = energy < 1e-6
    }

    /** 以積分圖 (SAT) 加速的全圖掃描（粗掃用） */
    internal fun scanAll(s: IntArray, sw: Int, sh: Int, t: IntArray, tw: Int, th: Int): Pos {
        val ts = TemplateStats(t)
        if (ts.isFlat) return Pos(0, 0, -2f)

        val n = (tw * th).toDouble()

        // 建立積分圖（I 與 I²）
        val integ = LongArray(sw * sh)
        val integSq = LongArray(sw * sh)
        for (y in 0 until sh) {
            var rowSum = 0L
            var rowSumSq = 0L
            val rowOff = y * sw
            val prevOff = (y - 1) * sw
            for (x in 0 until sw) {
                val v = s[rowOff + x].toLong()
                rowSum += v
                rowSumSq += v * v
                integ[rowOff + x] = rowSum + (if (y > 0) integ[prevOff + x] else 0L)
                integSq[rowOff + x] = rowSumSq + (if (y > 0) integSq[prevOff + x] else 0L)
            }
        }

        fun rectSum(intg: LongArray, x: Int, y: Int, w: Int, h: Int): Long {
            // SAT 容斥公式：S = I(x2,y2) − I(x−1,y2) − I(x2,y−1) + I(x−1,y−1)
            val x2 = x + w - 1
            val y2 = y + h - 1
            var sum = intg[y2 * sw + x2]
            if (x > 0) sum -= intg[y2 * sw + (x - 1)]
            if (y > 0) sum -= intg[(y - 1) * sw + x2]
            if (x > 0 && y > 0) sum += intg[(y - 1) * sw + (x - 1)]
            return sum
        }

        var bestX = 0
        var bestY = 0
        var bestScore = -2f
        val maxY = sh - th
        val maxX = sw - tw

        for (y in 0..maxY) {
            for (x in 0..maxX) {
                val wSum = rectSum(integ, x, y, tw, th).toDouble()
                val wSumSq = rectSum(integSq, x, y, tw, th).toDouble()
                val wMean = wSum / n
                val wVar = wSumSq / n - wMean * wMean
                if (wVar < 1e-6) continue

                // Σ(I·T)，之後以 dot - wMean·tSum 取得零均值分子
                var dot = 0.0
                var sIdx = y * sw + x
                var tIdx = 0
                for (ty in 0 until th) {
                    var i = sIdx
                    val end = sIdx + tw
                    while (i < end) {
                        dot += s[i].toDouble() * t[tIdx]
                        i++
                        tIdx++
                    }
                    sIdx += sw
                }
                val ncc = (dot - wMean * ts.sum) / (sqrt(wVar * n) * ts.energy)
                if (ncc > bestScore) {
                    bestScore = ncc.toFloat()
                    bestX = x
                    bestY = y
                }
            }
        }
        return Pos(bestX, bestY, bestScore)
    }

    /** 直接逐像素掃描指定範圍（微調或小模板用，範圍小不需積分圖；邊界由 min/max 決定，不需 sh） */
    internal fun scanRegion(
        s: IntArray, sw: Int,
        t: IntArray, tw: Int, th: Int,
        minX: Int, maxX: Int, minY: Int, maxY: Int
    ): Pos {
        val ts = TemplateStats(t)
        if (ts.isFlat) return Pos(minX, minY, -2f)

        val n = (tw * th).toDouble()
        var bestX = minX
        var bestY = minY
        var bestScore = -2f

        for (y in minY..maxY) {
            for (x in minX..maxX) {
                var wSum = 0.0
                var wSumSq = 0.0
                var dot = 0.0
                var sIdx = y * sw + x
                var tIdx = 0
                for (ty in 0 until th) {
                    var i = sIdx
                    val end = sIdx + tw
                    while (i < end) {
                        val sv = s[i].toDouble()
                        wSum += sv
                        wSumSq += sv * sv
                        dot += sv * t[tIdx]
                        i++
                        tIdx++
                    }
                    sIdx += sw
                }
                val wMean = wSum / n
                val wVar = wSumSq / n - wMean * wMean
                if (wVar < 1e-6) continue
                val ncc = (dot - wMean * ts.sum) / (sqrt(wVar * n) * ts.energy)
                if (ncc > bestScore) {
                    bestScore = ncc.toFloat()
                    bestX = x
                    bestY = y
                }
            }
        }
        return Pos(bestX, bestY, bestScore)
    }

    /** 最近鄰降採樣（粗掃用，犧牲少量精度換速度） */
    private fun downscaleNearest(src: IntArray, w: Int, h: Int, factor: Int): IntArray {
        val nw = w / factor
        val nh = h / factor
        val out = IntArray(nw * nh)
        for (y in 0 until nh) {
            val srcRow = (y * factor) * w
            val dstRow = y * nw
            for (x in 0 until nw) {
                out[dstRow + x] = src[srcRow + x * factor]
            }
        }
        return out
    }

    /** Bitmap → 灰階亮度陣列 (Rec.601) */
    private fun toGrayArray(bitmap: android.graphics.Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = (r * 299 + g * 587 + b * 114) / 1000
        }
        return gray
    }
}
