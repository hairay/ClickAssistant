package com.clickassistant.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * 動作執行條件 (輪次時機)
 */
enum class RunCondition {
    EVERY_RUN,       // 每一次
    FIRST_RUN_ONLY,  // 僅第1次
    LAST_RUN_ONLY    // 僅最後1次
}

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
    val remark: String = "",       // 步驟備忘
    val runCondition: RunCondition = RunCondition.EVERY_RUN, // 執行輪次時機
    val repeatCount: Int = 1       // 動作本身重複次數 (預設 1 次)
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
        put("runCondition", runCondition.name)
        put("repeatCount", repeatCount)
    }

    companion object {
        fun fromJson(json: JSONObject): ScriptAction {
            val type = ActionType.valueOf(json.getString("type"))
            val runCondStr = json.optString("runCondition", "EVERY_RUN")
            val runCond = try { RunCondition.valueOf(runCondStr) } catch (_: Exception) { RunCondition.EVERY_RUN }
            val repCount = json.optInt("repeatCount", 1).coerceAtLeast(1)

            return ScriptAction(
                type = type,
                x1 = json.getDouble("x1").toFloat(),
                y1 = json.getDouble("y1").toFloat(),
                x2 = json.getDouble("x2").toFloat(),
                y2 = json.getDouble("y2").toFloat(),
                duration = json.getLong("duration"),
                delayAfter = json.getLong("delayAfter"),
                remark = json.optString("remark", ""),
                runCondition = runCond,
                repeatCount = repCount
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
