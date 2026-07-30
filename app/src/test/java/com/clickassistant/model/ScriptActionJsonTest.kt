package com.clickassistant.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ScriptAction / ScriptConfig JSON 序列化 round-trip 與容錯解析測試
 */
class ScriptActionJsonTest {

    @Test
    fun `ScriptAction round-trip preserves all fields`() {
        val original = ScriptAction(
            type = ScriptAction.ActionType.SWIPE,
            screenWidth = 1080,
            screenHeight = 2400,
            x1 = 100f, y1 = 200f, x2 = 300f, y2 = 400f,
            x1Expr = "w/4", y1Expr = "200", x2Expr = "300", y2Expr = "h/6",
            duration = 350L,
            delayAfter = 800L,
            remark = "測試滑動",
            runCondition = RunCondition.LAST_RUN_ONLY,
            repeatCount = 3,
            conditionMode = ConditionMatchMode.COLOR_NOT_MATCH,
            targetText = "確定",
            targetColor = "#FF5722",
            colorTolerance = 35,
            onMatchAction = MatchResultAction.GOTO_STEP,
            onMatchGotoStep = 5,
            onMissAction = MatchResultAction.STOP_SCRIPT,
            onMissGotoStep = 2
        )

        val restored = ScriptAction.fromJson(original.toJson())

        assertEquals(original.type, restored.type)
        assertEquals(original.screenWidth, restored.screenWidth)
        assertEquals(original.screenHeight, restored.screenHeight)
        assertEquals(original.x1Expr, restored.x1Expr)
        assertEquals(original.y1Expr, restored.y1Expr)
        assertEquals(original.x2Expr, restored.x2Expr)
        assertEquals(original.y2Expr, restored.y2Expr)
        assertEquals(original.duration, restored.duration)
        assertEquals(original.delayAfter, restored.delayAfter)
        assertEquals(original.runCondition, restored.runCondition)
        assertEquals(original.repeatCount, restored.repeatCount)
        assertEquals(original.conditionMode, restored.conditionMode)
        assertEquals(original.targetText, restored.targetText)
        assertEquals(original.targetColor, restored.targetColor)
        assertEquals(original.colorTolerance, restored.colorTolerance)
        assertEquals(original.onMatchAction, restored.onMatchAction)
        assertEquals(original.onMatchGotoStep, restored.onMatchGotoStep)
        assertEquals(original.onMissAction, restored.onMissAction)
        assertEquals(original.onMissGotoStep, restored.onMissGotoStep)
    }

    @Test
    fun `ScriptAction list round-trip preserves size and order`() {
        val actions = listOf(
            ScriptAction(type = ScriptAction.ActionType.CLICK, x1Expr = "100", y1Expr = "200"),
            ScriptAction(type = ScriptAction.ActionType.WAIT, duration = 1000L),
            ScriptAction(type = ScriptAction.ActionType.CONDITION, targetText = "領取")
        )

        val restored = ScriptAction.listFromJson(ScriptAction.listToJson(actions))

        assertEquals(3, restored.size)
        assertEquals(ScriptAction.ActionType.CLICK, restored[0].type)
        assertEquals(ScriptAction.ActionType.WAIT, restored[1].type)
        assertEquals(ScriptAction.ActionType.CONDITION, restored[2].type)
        assertEquals("領取", restored[2].targetText)
    }

    @Test
    fun `ScriptConfig round-trip preserves fields`() {
        val config = ScriptConfig(
            name = "我的腳本",
            description = "錄製螢幕解析度: 1080x2400",
            screenWidth = 1080,
            screenHeight = 2400,
            intervalMs = 300L,
            loopCount = 10,
            loopIntervalMs = 2000L,
            randomOffset = 5,
            antiDetection = true,
            actions = listOf(ScriptAction(type = ScriptAction.ActionType.CLICK, x1Expr = "540", y1Expr = "960"))
        )

        val restored = ScriptConfig.fromJson(config.toJson())

        assertEquals(config.name, restored.name)
        assertEquals(config.intervalMs, restored.intervalMs)
        assertEquals(config.loopCount, restored.loopCount)
        assertEquals(config.loopIntervalMs, restored.loopIntervalMs)
        assertEquals(config.randomOffset, restored.randomOffset)
        assertEquals(config.antiDetection, restored.antiDetection)
        assertEquals(1, restored.actions.size)
    }

    @Test
    fun `fromJson tolerates missing fields with defaults`() {
        // 手寫或舊版 JSON 缺少大部分欄位時不應拋出例外
        val json = JSONObject("""{"name":"精簡腳本"}""")
        val config = ScriptConfig.fromJson(json)

        assertEquals("精簡腳本", config.name)
        assertEquals(500L, config.intervalMs)
        assertEquals(1, config.loopCount)
        assertEquals(0, config.randomOffset)
        assertFalse(config.antiDetection)
        assertTrue(config.actions.isEmpty())
    }

    @Test
    fun `fromJson tolerates missing name`() {
        val json = JSONObject("""{"intervalMs":250,"actions":[]}""")
        val config = ScriptConfig.fromJson(json)

        assertEquals("imported", config.name)
        assertEquals(250L, config.intervalMs)
    }

    @Test
    fun `fromJson tolerates unknown enum values`() {
        val json = JSONObject(
            """{
            "type": "UNKNOWN_FUTURE_TYPE",
            "runCondition": "SOME_DAY",
            "conditionMode": "MAGIC",
            "onMatchAction": "TELEPORT",
            "onMissAction": "EXPLODE"
            }"""
        )
        val action = ScriptAction.fromJson(json)

        assertEquals(ScriptAction.ActionType.CLICK, action.type)
        assertEquals(RunCondition.EVERY_RUN, action.runCondition)
        assertEquals(ConditionMatchMode.TEXT_CONTAINS, action.conditionMode)
        assertEquals(MatchResultAction.CLICK_MATCHED_TARGET, action.onMatchAction)
        assertEquals(MatchResultAction.CONTINUE, action.onMissAction)
    }

    @Test
    fun `fromJson preserves fractional legacy coordinates in expression fallback`() {
        // 舊版 JSON 僅有小數座標、無 Expr 欄位時，不得以 toInt() 截斷小數部分
        val json = JSONObject("""{"type":"CLICK","x1":100.7,"y1":200.3}""")
        val action = ScriptAction.fromJson(json)

        assertEquals("100.7", action.x1Expr)
        assertEquals("200.3", action.y1Expr)
        assertEquals(100.7f, action.getCalculatedX1(), 0.01f)
        assertEquals(200.3f, action.getCalculatedY1(), 0.01f)
    }

    @Test
    fun `calculated coordinates use expressions with run variable`() {
        val action = ScriptAction(
            type = ScriptAction.ActionType.CLICK,
            x1Expr = "w/2",
            y1Expr = "100+run*50"
        )
        // 第 1 輪：y = 150；第 3 輪：y = 250
        assertEquals(540f, action.getCalculatedX1(1, 1080, 2400), 0.01f)
        assertEquals(150f, action.getCalculatedY1(1, 1080, 2400), 0.01f)
        assertEquals(250f, action.getCalculatedY1(3, 1080, 2400), 0.01f)
    }
}
