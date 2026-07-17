package com.clickassistant.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * 腳本中的單一動作
 */
data class ScriptAction(
    val type: ActionType,
    val x1: Float,
    val y1: Float,
    val x2: Float = x1,
    val y2: Float = y1,
    val duration: Long = 0L,       // 滑動用：持續時間 (ms)
    val delayAfter: Long = 0L,     // 執行後等待 (ms)
    val remark: String = ""        // 步驟備忘
) {
    enum class ActionType {
        CLICK,
        SWIPE,
        WAIT
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type.name)
        put("x1", x1.toDouble())
        put("y1", y1.toDouble())
        put("x2", x2.toDouble())
        put("y2", y2.toDouble())
        put("duration", duration)
        put("delayAfter", delayAfter)
        put("remark", remark)
    }

    companion object {
        fun fromJson(json: JSONObject): ScriptAction {
            val type = ActionType.valueOf(json.getString("type"))
            return ScriptAction(
                type = type,
                x1 = json.getDouble("x1").toFloat(),
                y1 = json.getDouble("y1").toFloat(),
                x2 = json.getDouble("x2").toFloat(),
                y2 = json.getDouble("y2").toFloat(),
                duration = json.getLong("duration"),
                delayAfter = json.getLong("delayAfter"),
                remark = json.optString("remark", "")
            )
        }

        fun listToJson(actions: List<ScriptAction>): JSONArray =
            JSONArray(actions.map { it.toJson() })

        fun listFromJson(array: JSONArray): List<ScriptAction> =
            (0 until array.length()).map { fromJson(array.getJSONObject(it)) }
    }
}

/**
 * 完整腳本設定
 */
data class ScriptConfig(
    val name: String = "default",
    val actions: List<ScriptAction> = emptyList(),
    val intervalMs: Long = 500L,
    val loopCount: Int = 1,       // 0 = 無限
    val loopIntervalMs: Long = 0L, // 每一輪之間的等待時間 (ms)
    val randomOffset: Int = 0,    // 隨機偏移像素
    val antiDetection: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("intervalMs", intervalMs)
        put("loopCount", loopCount)
        put("loopIntervalMs", loopIntervalMs)
        put("randomOffset", randomOffset)
        put("antiDetection", antiDetection)
        put("actions", ScriptAction.listToJson(actions))
    }

    companion object {
        fun fromJson(json: JSONObject): ScriptConfig = ScriptConfig(
            name = json.getString("name"),
            intervalMs = json.getLong("intervalMs"),
            loopCount = json.getInt("loopCount"),
            loopIntervalMs = json.optLong("loopIntervalMs", 0L),
            randomOffset = json.getInt("randomOffset"),
            antiDetection = json.getBoolean("antiDetection"),
            actions = ScriptAction.listFromJson(json.getJSONArray("actions"))
        )
    }
}
