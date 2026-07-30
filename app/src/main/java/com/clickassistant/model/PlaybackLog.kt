package com.clickassistant.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 播放執行記錄 — 記憶體環形緩衝（僅供除錯，不持久化）
 * 記錄每個步驟的執行結果：點擊座標、條件命中/未命中、跳轉去向、錯誤原因
 */
object PlaybackLog {

    data class Entry(
        val timeMillis: Long,
        val loop: Int,      // 0 = 非輪次事件（開始/結束/錯誤）
        val step: Int,      // 0 = 非步驟事件
        val message: String
    )

    private const val MAX_ENTRIES = 200
    private val entries = ArrayDeque<Entry>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun add(loop: Int, step: Int, message: String) {
        if (entries.size >= MAX_ENTRIES) entries.removeFirst()
        entries.addLast(Entry(System.currentTimeMillis(), loop, step, message))
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size

    /** 最新在前的格式化文字，供對話框直接顯示 */
    @Synchronized
    fun format(): String {
        if (entries.isEmpty()) return "（尚無執行記錄）\n請先播放腳本，記錄會顯示在這裡。"
        return entries.reversed().joinToString("\n") { e ->
            val t = timeFormat.format(Date(e.timeMillis))
            when {
                e.loop > 0 && e.step > 0 -> "[$t] L${e.loop}·步驟${e.step}：${e.message}"
                e.loop > 0 -> "[$t] L${e.loop}：${e.message}"
                else -> "[$t] ${e.message}"
            }
        }
    }
}
