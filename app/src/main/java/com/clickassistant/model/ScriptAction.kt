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
 * 條件比對模式
 */
enum class ConditionMatchMode {
    TEXT_CONTAINS,    // 螢幕包含文字或圖片描述
    VIEW_ID_MATCH     // 元件 ID 匹配
}

/**
 * 條件比對結果處理方式
 */
enum class MatchResultAction {
    CLICK_MATCHED_TARGET, // 點擊找到的目標
    GOTO_STEP,           // 跳轉到指定步驟
    STOP_SCRIPT,          // 停止腳本播放
    CONTINUE              // 繼續下一步
}

/**
 * 腳本中的單一動作
 */
data class ScriptAction(
    val type: ActionType,
    val x1: Float = 0f,
    val y1: Float = 0f,
    val x2: Float = x1,
    val y2: Float = y1,
    val duration: Long = 0L,       // 滑動用：持續時間 (ms)
    val delayAfter: Long = 0L,     // 執行後等待 (ms)
    val remark: String = "",       // 步驟備忘
    val runCondition: RunCondition = RunCondition.EVERY_RUN, // 執行輪次時機
    val repeatCount: Int = 1,      // 動作本身重複次數 (預設 1 次)

    // 條件判斷專用欄位
    val conditionMode: ConditionMatchMode = ConditionMatchMode.TEXT_CONTAINS,
    val targetText: String = "",            // 比對目標文字或描述 (如 "確定", "領取")
    val onMatchAction: MatchResultAction = MatchResultAction.CLICK_MATCHED_TARGET, // 匹配成功時動作
    val onMatchGotoStep: Int = 1,           // 匹配成功跳轉至第 N 步 (1-based)
    val onMissAction: MatchResultAction = MatchResultAction.CONTINUE,              // 匹配失敗時動作
    val onMissGotoStep: Int = 1             // 匹配失敗跳轉至第 N 步 (1-based)
) {
    enum class ActionType {
        CLICK,
        SWIPE,
        WAIT,
        CONDITION // 條件分支判斷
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
        put("conditionMode", conditionMode.name)
        put("targetText", targetText)
        put("onMatchAction", onMatchAction.name)
        put("onMatchGotoStep", onMatchGotoStep)
        put("onMissAction", onMissAction.name)
        put("onMissGotoStep", onMissGotoStep)
    }

    companion object {
        fun fromJson(json: JSONObject): ScriptAction {
            val type = ActionType.valueOf(json.getString("type"))
            val runCondStr = json.optString("runCondition", "EVERY_RUN")
            val runCond = try { RunCondition.valueOf(runCondStr) } catch (_: Exception) { RunCondition.EVERY_RUN }
            val repCount = json.optInt("repeatCount", 1).coerceAtLeast(1)

            val condModeStr = json.optString("conditionMode", "TEXT_CONTAINS")
            val condMode = try { ConditionMatchMode.valueOf(condModeStr) } catch (_: Exception) { ConditionMatchMode.TEXT_CONTAINS }

            val matchActStr = json.optString("onMatchAction", "CLICK_MATCHED_TARGET")
            val matchAct = try { MatchResultAction.valueOf(matchActStr) } catch (_: Exception) { MatchResultAction.CLICK_MATCHED_TARGET }

            val missActStr = json.optString("onMissAction", "CONTINUE")
            val missAct = try { MatchResultAction.valueOf(missActStr) } catch (_: Exception) { MatchResultAction.CONTINUE }

            return ScriptAction(
                type = type,
                x1 = json.optDouble("x1", 0.0).toFloat(),
                y1 = json.optDouble("y1", 0.0).toFloat(),
                x2 = json.optDouble("x2", 0.0).toFloat(),
                y2 = json.optDouble("y2", 0.0).toFloat(),
                duration = json.optLong("duration", 0L),
                delayAfter = json.optLong("delayAfter", 0L),
                remark = json.optString("remark", ""),
                runCondition = runCond,
                repeatCount = repCount,
                conditionMode = condMode,
                targetText = json.optString("targetText", ""),
                onMatchAction = matchAct,
                onMatchGotoStep = json.optInt("onMatchGotoStep", 1),
                onMissAction = missAct,
                onMissGotoStep = json.optInt("onMissGotoStep", 1)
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
