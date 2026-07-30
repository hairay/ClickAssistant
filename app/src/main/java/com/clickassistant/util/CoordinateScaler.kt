package com.clickassistant.util

import kotlin.math.abs

/**
 * 跨裝置座標縮放策略（單一來源）
 *
 * 僅當錄製與當前螢幕尺寸差異顯著（>15%，跨裝置情境）時才縮放，
 * 避免同裝置因 status bar / nav bar 高度差造成 Y 軸偏移。
 * 手勢執行、顏色取樣、落點預覽一律使用此策略，確保同一點位行為一致。
 */
object CoordinateScaler {

    fun computeScale(recorded: Int, current: Int): Float =
        if (recorded > 0 && current > 0 && abs(current - recorded) > current * 0.15f)
            current.toFloat() / recorded.toFloat()
        else 1.0f
}
