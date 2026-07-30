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
    TEXT_CONTAINS,    // 螢幕包含文字或圖片描述 (一般 App)
    VIEW_ID_MATCH,    // 元件 ID 匹配 (一般 App)
    COLOR_MATCH,      // 🎯 螢幕像素顏色匹配 (遊戲適用)
    COLOR_NOT_MATCH,  // 🎯 螢幕像素顏色不匹配 (遊戲適用)
    IMAGE_MATCH,      // 🖼 圖片模板匹配 (遊戲適用，ZNCC)
    IMAGE_NOT_MATCH   // 🖼 圖片模板不匹配 (遊戲適用，ZNCC)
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
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400,
    val x1: Float = 0f,
    val y1: Float = 0f,
    val x2: Float = x1,
    val y2: Float = y1,
    val x1Expr: String = x1.toInt().toString(),
    val y1Expr: String = y1.toInt().toString(),
    val x2Expr: String = x2.toInt().toString(),
    val y2Expr: String = y2.toInt().toString(),
    val duration: Long = 0L,       // 滑動用：持續時間 (ms)
    val delayAfter: Long = 0L,     // 執行後等待 (ms)
    val remark: String = "",       // 步驟備忘
    val runCondition: RunCondition = RunCondition.EVERY_RUN, // 執行輪次時機
    val repeatCount: Int = 1,      // 動作本身重複次數 (預設 1 次)

    // 條件判斷專用欄位
    val conditionMode: ConditionMatchMode = ConditionMatchMode.TEXT_CONTAINS,
    val targetText: String = "",            // 比對目標文字或描述 (如 "確定", "領取")
    val targetColor: String = "#FF0000",    // 🎯 顏色比對目標色 (Hex RGB, 如 #FF5722)
    val colorTolerance: Int = 20,           // 🎯 顏色比對容差值 (0~100, 預設 20)
    val templateImageBase64: String = "",   // 🖼 模板圖 (Base64 PNG，由螢幕截取產生)
    val imageMatchThreshold: Int = 80,      // 🖼 模板匹配相似度門檻 (0~100, 預設 80)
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

    fun getCalculatedX1(currentRun: Int = 1, screenW: Int = 1080, screenH: Int = 2400): Float =
        com.clickassistant.util.MathExpressionEvaluator.eval(x1Expr.ifBlank { x1.toString() }, currentRun, screenW, screenH).toFloat()

    fun getCalculatedY1(currentRun: Int = 1, screenW: Int = 1080, screenH: Int = 2400): Float =
        com.clickassistant.util.MathExpressionEvaluator.eval(y1Expr.ifBlank { y1.toString() }, currentRun, screenW, screenH).toFloat()

    fun getCalculatedX2(currentRun: Int = 1, screenW: Int = 1080, screenH: Int = 2400): Float =
        com.clickassistant.util.MathExpressionEvaluator.eval(x2Expr.ifBlank { x2.toString() }, currentRun, screenW, screenH).toFloat()

    fun getCalculatedY2(currentRun: Int = 1, screenW: Int = 1080, screenH: Int = 2400): Float =
        com.clickassistant.util.MathExpressionEvaluator.eval(y2Expr.ifBlank { y2.toString() }, currentRun, screenW, screenH).toFloat()

    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type.name)
        put("screenWidth", screenWidth)
        put("screenHeight", screenHeight)
        put("x1Expr", x1Expr)
        put("y1Expr", y1Expr)
        put("x2Expr", x2Expr)
        put("y2Expr", y2Expr)
        put("x1", getCalculatedX1(1, screenWidth, screenHeight).toDouble())
        put("y1", getCalculatedY1(1, screenWidth, screenHeight).toDouble())
        put("x2", getCalculatedX2(1, screenWidth, screenHeight).toDouble())
        put("y2", getCalculatedY2(1, screenWidth, screenHeight).toDouble())
        put("duration", duration)
        put("delayAfter", delayAfter)
        put("remark", remark)
        put("runCondition", runCondition.name)
        put("repeatCount", repeatCount)
        put("conditionMode", conditionMode.name)
        put("targetText", targetText)
        put("targetColor", targetColor)
        put("colorTolerance", colorTolerance)
        put("templateImageBase64", templateImageBase64)
        put("imageMatchThreshold", imageMatchThreshold)
        put("onMatchAction", onMatchAction.name)
        put("onMatchGotoStep", onMatchGotoStep)
        put("onMissAction", onMissAction.name)
        put("onMissGotoStep", onMissGotoStep)
    }

    companion object {
        fun fromJson(json: JSONObject): ScriptAction {
            val typeStr = json.optString("type", "CLICK")
            val type = try { ActionType.valueOf(typeStr) } catch (_: Exception) { ActionType.CLICK }
            val sw = json.optInt("screenWidth", 1080)
            val sh = json.optInt("screenHeight", 2400)
            val runCondStr = json.optString("runCondition", "EVERY_RUN")
            val runCond = try { RunCondition.valueOf(runCondStr) } catch (_: Exception) { RunCondition.EVERY_RUN }
            val repCount = json.optInt("repeatCount", 1).coerceAtLeast(1)

            val condModeStr = json.optString("conditionMode", "TEXT_CONTAINS")
            val condMode = try { ConditionMatchMode.valueOf(condModeStr) } catch (_: Exception) { ConditionMatchMode.TEXT_CONTAINS }

            val matchActStr = json.optString("onMatchAction", "CLICK_MATCHED_TARGET")
            val matchAct = try { MatchResultAction.valueOf(matchActStr) } catch (_: Exception) { MatchResultAction.CLICK_MATCHED_TARGET }

            val missActStr = json.optString("onMissAction", "CONTINUE")
            val missAct = try { MatchResultAction.valueOf(missActStr) } catch (_: Exception) { MatchResultAction.CONTINUE }

            val x1Val = json.optDouble("x1", 0.0).toFloat()
            val y1Val = json.optDouble("y1", 0.0).toFloat()
            val x2Val = json.optDouble("x2", x1Val.toDouble()).toFloat()
            val y2Val = json.optDouble("y2", y1Val.toDouble()).toFloat()

            // 舊版 JSON 缺少 Expr 欄位時以數值補上：整數不帶小數點、小數完整保留（避免 toInt() 截斷小數座標）
            fun numToExpr(v: Float): String =
                if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

            val x1Expr = json.optString("x1Expr", numToExpr(x1Val))
            val y1Expr = json.optString("y1Expr", numToExpr(y1Val))
            val x2Expr = json.optString("x2Expr", numToExpr(x2Val))
            val y2Expr = json.optString("y2Expr", numToExpr(y2Val))

            // remark 維持原值（錄製時已內嵌解析度標記；螢幕解析度另有 screenWidth/screenHeight 欄位，
            // 解析階段不應對使用者備忘產生副作用，避免匯入/儲存往返時備忘被重複污染）
            val finalRemark = json.optString("remark", "")

            return ScriptAction(
                type = type,
                screenWidth = sw,
                screenHeight = sh,
                x1 = x1Val,
                y1 = y1Val,
                x2 = x2Val,
                y2 = y2Val,
                x1Expr = x1Expr,
                y1Expr = y1Expr,
                x2Expr = x2Expr,
                y2Expr = y2Expr,
                duration = json.optLong("duration", 0L),
                delayAfter = json.optLong("delayAfter", 0L),
                remark = finalRemark,
                runCondition = runCond,
                repeatCount = repCount,
                conditionMode = condMode,
                targetText = json.optString("targetText", ""),
                targetColor = json.optString("targetColor", "#FF0000"),
                colorTolerance = json.optInt("colorTolerance", 20),
                templateImageBase64 = json.optString("templateImageBase64", ""),
                imageMatchThreshold = json.optInt("imageMatchThreshold", 80).coerceIn(0, 100),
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
    val description: String = "", // 腳本說明/參考資訊 (如螢幕解析度 1080x2400)
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400,
    val actions: List<ScriptAction> = emptyList(),
    val intervalMs: Long = 500L,
    val loopCount: Int = 1,       // 0 = 無限
    val loopIntervalMs: Long = 0L, // 每一輪之間的等待時間 (ms)
    val randomOffset: Int = 0,    // 隨機偏移像素
    val antiDetection: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("description", description.ifBlank { "錄製螢幕解析度: ${screenWidth}x${screenHeight}" })
        put("screenWidth", screenWidth)
        put("screenHeight", screenHeight)
        put("intervalMs", intervalMs)
        put("loopCount", loopCount)
        put("loopIntervalMs", loopIntervalMs)
        put("randomOffset", randomOffset)
        put("antiDetection", antiDetection)
        put("actions", ScriptAction.listToJson(actions))
    }

    companion object {
        /**
         * 全部改用 optXxx 容錯解析：手寫或舊版匯出的 JSON 缺少欄位時以預設值帶入，不再整份失敗
         */
        fun fromJson(json: JSONObject): ScriptConfig = ScriptConfig(
            name = json.optString("name", "imported"),
            description = json.optString("description", "").ifBlank {
                val sw = json.optInt("screenWidth", 1080)
                val sh = json.optInt("screenHeight", 2400)
                "錄製螢幕解析度: ${sw}x${sh}"
            },
            screenWidth = json.optInt("screenWidth", 1080),
            screenHeight = json.optInt("screenHeight", 2400),
            intervalMs = json.optLong("intervalMs", 500L),
            loopCount = json.optInt("loopCount", 1),
            loopIntervalMs = json.optLong("loopIntervalMs", 0L),
            randomOffset = json.optInt("randomOffset", 0),
            antiDetection = json.optBoolean("antiDetection", false),
            actions = ScriptAction.listFromJson(json.optJSONArray("actions") ?: org.json.JSONArray())
        )
    }
}
