package com.clickassistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.clickassistant.model.ConditionMatchMode
import com.clickassistant.model.MatchResultAction
import com.clickassistant.model.ScriptAction
import kotlin.coroutines.resume
import com.clickassistant.ui.MainActivity
import kotlinx.coroutines.*
import kotlin.math.max
import kotlin.random.Random

/**
 * 無障礙服務 — 實際執行手勢點擊的核心引擎
 */
class ClickAccessibilityService : AccessibilityService() {

    private var playbackJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var uiHandler: Handler? = null

    @Volatile
    var isPlaying = false
        private set

    @Volatile
    var isPaused = false
        private set

    var onProgress: ((currentStep: Int, totalSteps: Int, currentLoop: Int, totalLoops: Int) -> Unit)? = null
    var onFinished: (() -> Unit)? = null

    @Volatile var lastActiveAppPackageName: String = ""

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: ""
        if (pkg.isNotBlank() && pkg != packageName && pkg != "com.android.systemui" && pkg != "android") {
            lastActiveAppPackageName = pkg
        }
    }

    companion object {
        const val ACTION_ACCESSIBILITY_STATE_CHANGED = "com.clickassistant.ACTION_ACCESSIBILITY_STATE_CHANGED"
        const val EXTRA_IS_CONNECTED = "is_connected"

        /** 單輪內允許執行的最大動作步數（含 GOTO 迴圈重複經過的步驟），超過視為異常迴圈並自動停止腳本 */
        private const val MAX_STEPS_PER_LOOP = 2000

        /** 模板圖快取上限（張數），超過時自動移除最久未用項目並回收 Bitmap */
        private const val MAX_TEMPLATE_CACHE_SIZE = 15

        /** 截圖等待逾時（ms），避免系統回調不來時協程永久掛起 */
        private const val SCREENSHOT_TIMEOUT_MS = 3000L

        /** 單次手勢等待逾時（ms）：dispatchGesture 回傳 true 但 onCompleted/onCancelled 遲遲未回呼時，
         *  避免播放協程永久懸掛於該步（與截圖逾時對稱的保護） */
        private const val GESTURE_TIMEOUT_MS = 5000L
    }

    override fun onInterrupt() {
        stopPlayback()
        sendStateBroadcast(false)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        ClickAccessibilityServiceManager.instance = this
        uiHandler = Handler(Looper.getMainLooper())
        Log.d("ClickAssistant", "=== 無障礙服務已連線 ===")
        sendStateBroadcast(true)
        MainActivity.instance?.runOnUiThread {
            MainActivity.instance?.updateServiceStatusPublic()
        }
    }

    override fun onDestroy() {
        stopPlayback()
        scope.cancel()
        // 釋放模板圖快取（evictAll 會逐一觸發 entryRemoved 回收 Bitmap）
        templateBitmapCache.evictAll()
        ClickAccessibilityServiceManager.instance = null
        sendStateBroadcast(false)
        MainActivity.instance?.runOnUiThread {
            MainActivity.instance?.updateServiceStatusPublic()
        }
        super.onDestroy()
    }

    private fun sendStateBroadcast(isConnected: Boolean) {
        try {
            val intent = Intent(ACTION_ACCESSIBILITY_STATE_CHANGED).apply {
                putExtra(EXTRA_IS_CONNECTED, isConnected)
                setPackage(packageName)
            }
            sendBroadcast(intent)
        } catch (_: Exception) {}
    }

    fun getScreenSize(): PointF {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // API 30+ 建議改用 currentWindowMetrics（defaultDisplay 已棄用）
            val bounds = wm.currentWindowMetrics.bounds
            PointF(bounds.width().toFloat(), bounds.height().toFloat())
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            PointF(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
        }
    }

    /**
     * 🌟 統一座標縮放策略：僅當錄製與當前螢幕尺寸差異顯著 (>15%，跨裝置情境) 時才縮放。
     * 實作集中於 CoordinateScaler，手勢執行、顏色取樣與落點預覽共用。
     */
    private fun computeScale(recorded: Int, current: Int): Float =
        com.clickassistant.util.CoordinateScaler.computeScale(recorded, current)

    /**
     * 播放一組動作
     */
    fun playActions(
        actions: List<ScriptAction>,
        intervalMs: Long = 500L,
        loopCount: Int = 1,
        loopIntervalMs: Long = 0L,
        randomOffset: Int = 0,
        antiDetection: Boolean = false
    ) {
        if (actions.isEmpty()) {
            showToast("沒有動作可播放")
            return
        }

        stopPlayback()

        // 掃描器的 App 鎖定僅供掃描當下使用；播放開始時清除，避免跨 App 腳本的文字條件被舊鎖定誤限制
        lockedTargetPackageName = ""

        // 開始新一輪播放時清空並重建執行記錄
        com.clickassistant.model.PlaybackLog.clear()
        com.clickassistant.model.PlaybackLog.add(0, 0, "▶ 播放開始：${actions.size} 個動作 × ${if (loopCount <= 0) "∞" else loopCount} 輪")

        // 預先計算隨機偏移（同一動作在各輪使用相同偏移，避免跨輪位置跳動）
        val offsets = if (randomOffset > 0)
            actions.map { Random.nextInt(-randomOffset, randomOffset + 1) }
        else
            List(actions.size) { 0 }

        Log.d("ClickAssistant", "playActions: ${actions.size} 個動作, ${loopCount} 次, interval=${intervalMs}ms, loopInterval=${loopIntervalMs}ms")
        showToast("播放開始：${actions.size} 個動作")

        isPlaying = true
        isPaused = false

        playbackJob = scope.launch {
            try {
                var loop = 0
                val maxLoops = if (loopCount <= 0) Int.MAX_VALUE else loopCount

                while (loop < maxLoops && isPlaying) {
                    Log.d("ClickAssistant", "第 ${loop + 1} 輪")
                    com.clickassistant.model.PlaybackLog.add(loop + 1, 0, "── 第 ${loop + 1} 輪 ──")
                    val isFirstLoop = (loop == 0)
                    val isLastLoop = (loopCount > 0 && loop == loopCount - 1)

                    var index = 0
                    var stepsExecuted = 0
                    while (index < actions.size && isPlaying) {
                        // 🌟 異常迴圈保護：以單輪實際執行的總步數為上限（不論是否為連續跳轉），
                        //    避免「點擊 → 條件跳回」等混合型 GOTO 迴圈繞過計數造成死循環
                        stepsExecuted++
                        if (stepsExecuted > MAX_STEPS_PER_LOOP) {
                            Log.w("ClickAssistant", "單輪執行超過 $MAX_STEPS_PER_LOOP 步，判定為異常迴圈，自動停止")
                            com.clickassistant.model.PlaybackLog.add(loop + 1, index + 1, "⚠️ 異常迴圈（單輪執行超過 $MAX_STEPS_PER_LOOP 步），自動停止")
                            showToast("⚠️ 偵測到異常迴圈（單輪執行超過 $MAX_STEPS_PER_LOOP 步），已自動停止腳本")
                            isPlaying = false
                            break
                        }

                        val action = actions[index]
                        var jumpTarget: Int? = null

                        // 判斷當前輪次是否需要執行該動作
                        val shouldRun = when (action.runCondition) {
                            com.clickassistant.model.RunCondition.EVERY_RUN -> true
                            com.clickassistant.model.RunCondition.FIRST_RUN_ONLY -> isFirstLoop
                            com.clickassistant.model.RunCondition.LAST_RUN_ONLY -> isLastLoop
                        }
                        if (!shouldRun) {
                            index++
                            continue
                        }

                        val repeats = action.repeatCount.coerceAtLeast(1)
                        for (rep in 0 until repeats) {
                            if (!isPlaying) break

                            // 暫停檢查
                            while (isPaused && isPlaying) {
                                delay(200)
                            }
                            if (!isPlaying) break

                            Log.d("ClickAssistant", "執行動作 $index (${rep + 1}/$repeats 次): ${action.type}")

                            if (action.type == ScriptAction.ActionType.WAIT) {
                                if (action.duration > 0) {
                                    com.clickassistant.model.PlaybackLog.add(loop + 1, index + 1, "⏱ 等待 ${action.duration}ms")
                                    delay(action.duration)
                                }
                            } else if (action.type == ScriptAction.ActionType.CONDITION) {
                                val isMatched: Boolean
                                val targetPt: PointF?
                                var matchDetail = ""

                                if (action.conditionMode == ConditionMatchMode.IMAGE_MATCH ||
                                    action.conditionMode == ConditionMatchMode.IMAGE_NOT_MATCH
                                ) {
                                    // 🖼 圖片模板匹配：全螢幕 ZNCC 搜尋
                                    val template = getTemplateBitmap(action.templateImageBase64)
                                    val screenBmp = if (template != null) captureScreenBitmapSync() else null
                                    if (template == null || screenBmp == null) {
                                        isMatched = false
                                        targetPt = null
                                        matchDetail = if (template == null) "（模板圖缺失）" else "（截圖失敗）"
                                        Log.w("ClickAssistant", "模板匹配無法執行：$matchDetail")
                                    } else {
                                        val result = com.clickassistant.util.ImageMatcher.findTemplate(
                                            screenBmp, template, action.imageMatchThreshold / 100f
                                        )
                                        screenBmp.recycle()
                                        isMatched = if (action.conditionMode == ConditionMatchMode.IMAGE_MATCH) result.found else !result.found
                                        targetPt = if (result.found) PointF(result.centerX, result.centerY) else null
                                        matchDetail = "相似度 ${"%.2f".format(result.score)}"
                                        Log.d("ClickAssistant", "模板匹配 score=${result.score} 門檻=${action.imageMatchThreshold / 100f} found=${result.found} @ (${result.centerX.toInt()}, ${result.centerY.toInt()})")
                                    }
                                } else if (action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_MATCH ||
                                    action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_NOT_MATCH
                                ) {
                                    val screenSize = getScreenSize()
                                    val curW = screenSize.x.toInt()
                                    val curH = screenSize.y.toInt()
                                    val recW = if (action.screenWidth > 0) action.screenWidth else curW
                                    val recH = if (action.screenHeight > 0) action.screenHeight else curH

                                    // 與 executeAction 統一使用 computeScale，確保點擊與取色對到同一像素
                                    val scaleX = computeScale(recW, curW)
                                    val scaleY = computeScale(recH, curH)

                                    val targetX = action.getCalculatedX1(loop + 1, recW, recH) * scaleX
                                    val targetY = action.getCalculatedY1(loop + 1, recW, recH) * scaleY

                                    val colorMatched = checkPixelColorMatchOnScreen(targetX, targetY, action.targetColor, action.colorTolerance)
                                    isMatched = if (action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_MATCH) colorMatched else !colorMatched
                                    targetPt = PointF(targetX, targetY)
                                } else {
                                    // 節點樹遍歷在背景執行緒進行，避免複雜畫面造成主執行緒掉幀
                                    targetPt = withContext(Dispatchers.Default) {
                                        findTargetNodeOnScreen(action.targetText, action.conditionMode)
                                    }
                                    isMatched = (targetPt != null)
                                }

                                if (isMatched) {
                                    Log.d("ClickAssistant", "條件匹配成功！模式: ${action.conditionMode}")
                                    when (action.onMatchAction) {
                                        MatchResultAction.CLICK_MATCHED_TARGET -> {
                                            // 套用與一般點擊相同的隨機偏移，確保反偵測覆蓋一致（命中座標亦需擬人化擾動）
                                            val offset = offsets.getOrElse(index) { 0 }
                                            val base = targetPt ?: PointF(action.getCalculatedX1(), action.getCalculatedY1())
                                            withContext(Dispatchers.Main) {
                                                awaitClickGesture(base.x + offset, base.y + offset, antiDetection)
                                            }
                                        }
                                        MatchResultAction.GOTO_STEP -> {
                                            jumpTarget = (action.onMatchGotoStep - 1).coerceIn(0, actions.size - 1)
                                        }
                                        MatchResultAction.STOP_SCRIPT -> {
                                            isPlaying = false
                                        }
                                        MatchResultAction.CONTINUE -> {}
                                    }
                                } else {
                                    Log.d("ClickAssistant", "條件未命中")
                                    when (action.onMissAction) {
                                        MatchResultAction.GOTO_STEP -> {
                                            jumpTarget = (action.onMissGotoStep - 1).coerceIn(0, actions.size - 1)
                                        }
                                        MatchResultAction.STOP_SCRIPT -> {
                                            isPlaying = false
                                        }
                                        else -> {}
                                    }
                                }

                                // 記錄條件判斷結果（除錯用執行記錄）
                                val condDesc = when (action.conditionMode) {
                                    ConditionMatchMode.TEXT_CONTAINS -> "🔤 文字「${action.targetText}」"
                                    ConditionMatchMode.VIEW_ID_MATCH -> "🆔 ID「${action.targetText}」"
                                    ConditionMatchMode.COLOR_MATCH -> "🎨 顏色匹配 ${action.targetColor}"
                                    ConditionMatchMode.COLOR_NOT_MATCH -> "🎨 顏色不匹配 ${action.targetColor}"
                                    ConditionMatchMode.IMAGE_MATCH -> "🖼 模板匹配(≥${action.imageMatchThreshold}%)"
                                    ConditionMatchMode.IMAGE_NOT_MATCH -> "🖼 模板不匹配(≥${action.imageMatchThreshold}%)"
                                }
                                val branchDesc = if (isMatched) {
                                    when (action.onMatchAction) {
                                        MatchResultAction.CLICK_MATCHED_TARGET -> "→ 點擊目標"
                                        MatchResultAction.GOTO_STEP -> "→ 跳轉第 ${action.onMatchGotoStep} 步"
                                        MatchResultAction.STOP_SCRIPT -> "→ 停止腳本"
                                        MatchResultAction.CONTINUE -> "→ 繼續"
                                    }
                                } else {
                                    when (action.onMissAction) {
                                        MatchResultAction.GOTO_STEP -> "→ 跳轉第 ${action.onMissGotoStep} 步"
                                        MatchResultAction.STOP_SCRIPT -> "→ 停止腳本"
                                        else -> "→ 繼續"
                                    }
                                }
                                com.clickassistant.model.PlaybackLog.add(loop + 1, index + 1, "$condDesc：${if (isMatched) "✅ 命中" else "❌ 未命中"}${if (matchDetail.isNotEmpty()) "（$matchDetail）" else ""} $branchDesc")
                            } else {
                                // 在主執行緒執行手勢
                                val gestureDesc = withContext(Dispatchers.Main) {
                                    executeAction(action, offsets.getOrElse(index) { 0 }, loop + 1, antiDetection)
                                }
                                if (gestureDesc.isNotEmpty()) {
                                    com.clickassistant.model.PlaybackLog.add(loop + 1, index + 1, gestureDesc)
                                }
                            }

                            // 動作後等待（跳轉或停止時立即生效，不再等待）
                            if (jumpTarget == null && isPlaying) {
                                val isLastRep = (rep == repeats - 1)
                                val isLastActionOfLastLoop = (index == actions.size - 1) && isLastLoop && isLastRep
                                val waitMs = if (!isLastActionOfLastLoop) {
                                    if (index == actions.size - 1 && isLastRep) {
                                        val base = if (action.delayAfter > 0L) action.delayAfter else if (loopIntervalMs > 0) loopIntervalMs else intervalMs
                                        if (antiDetection) {
                                            val jitter = (base * 0.2).toLong()
                                            base + Random.nextLong(-jitter, jitter + 1)
                                        } else {
                                            base
                                        }
                                    } else {
                                        val base = if (action.delayAfter > 0L) action.delayAfter else intervalMs
                                        if (antiDetection) {
                                            val jitter = (base * 0.2).toLong()
                                            base + Random.nextLong(-jitter, jitter + 1)
                                        } else {
                                            base
                                        }
                                    }
                                } else {
                                    action.delayAfter
                                }
                                if (waitMs > 0) delay(waitMs)
                            }

                            // 🌟 條件命中跳轉或腳本停止時立即脫離 repeat 迴圈，不再執行剩餘重複次數
                            if (jumpTarget != null || !isPlaying) break
                        }

                        withContext(Dispatchers.Main) {
                            onProgress?.invoke(index + 1, actions.size, loop + 1, maxLoops)
                        }

                        index = jumpTarget ?: (index + 1)
                    }
                    loop++
                }

                Log.d("ClickAssistant", "播放正常結束")
                com.clickassistant.model.PlaybackLog.add(0, 0, "🏁 播放完成（共 $loop 輪）")
            } catch (e: CancellationException) {
                Log.d("ClickAssistant", "播放已取消")
                throw e
            } catch (e: Exception) {
                Log.e("ClickAssistant", "播放錯誤", e)
                com.clickassistant.model.PlaybackLog.add(0, 0, "❌ 播放錯誤：${e.message}")
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@ClickAccessibilityService,
                        "播放錯誤：${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                isPlaying = false
                withContext(Dispatchers.Main) {
                    onFinished?.invoke()
                }
                Log.d("ClickAssistant", "播放結束，isPlaying=false")
            }
        }
    }

    fun pausePlayback() { isPaused = true }
    fun resumePlayback() { isPaused = false }

    fun stopPlayback() {
        val wasPlaying = isPlaying
        isPlaying = false
        isPaused = false
        playbackJob?.cancel()
        playbackJob = null
        // onProgress 回調會更新 UI，統一派發至主執行緒（與播放迴圈內 withContext(Main) 一致），
        // 避免從 onInterrupt 等非主執行緒呼叫 stopPlayback 時跨執行緒動到 UI
        mainHandler.post { onProgress?.invoke(0, 0, 0, 0) }
        if (wasPlaying) {
            com.clickassistant.model.PlaybackLog.add(0, 0, "⏹ 播放被手動停止")
        }
    }
    @Volatile var lockedTargetPackageName: String = ""

    /**
     * 取得當前前台操作的 App 包名 (嚴格排除點擊助手自身與系統 UI)
     */
    fun getCurrentForegroundAppPackage(): String {
        if (lastActiveAppPackageName.isNotBlank()) {
            return lastActiveAppPackageName
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                // 優先尋找類型為 TYPE_APPLICATION 且包名非點擊助手與系統介面的視窗
                val appWindows = windows?.filter { win ->
                    val root = try { win.root } catch (_: Exception) { null }
                    val p = try { root?.packageName?.toString() ?: "" } catch (_: Exception) { "" }
                    // 讀完立即回收，避免未回收 Node 耗盡 Binder IPC 節點池
                    recycleNode(root)
                    p.isNotBlank() && p != packageName && p != "com.android.systemui" && p != "android"
                }

                val targetWin = appWindows?.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                    ?: appWindows?.firstOrNull()

                val targetRoot = try { targetWin?.root } catch (_: Exception) { null }
                val foundPkg = try { targetRoot?.packageName?.toString() ?: "" } catch (_: Exception) { "" }
                recycleNode(targetRoot)
                if (foundPkg.isNotBlank() && foundPkg != packageName) return foundPkg
            }

            val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }
            val rootPkg = try { activeRoot?.packageName?.toString() ?: "" } catch (_: Exception) { "" }
            recycleNode(activeRoot)
            if (rootPkg.isNotBlank() && rootPkg != packageName && rootPkg != "com.android.systemui" && rootPkg != "android") {
                return rootPkg
            }
        } catch (_: Exception) {}

        return ""
    }

    /**
     * 回收 AccessibilityNodeInfo。
     * API 33+ 系統改為自動回收（recycle 已標記棄用，呼叫形同 no-op）；
     * 但 minSdk 24 起的舊裝置仍需手動回收，否則未回收 Node 會耗盡無障礙服務的 Binder IPC 節點池，
     * 導致後續 rootInActiveWindow 回傳 null、掃描失效甚至 OOM。
     */
    private fun recycleNode(node: AccessibilityNodeInfo?) {
        if (node == null) return
        @Suppress("DEPRECATION")
        try { node.recycle() } catch (_: Exception) {}
    }

    /**
     * 擷取當前畫面的所有可見元素 (文字、Description、Resource ID、座標)
     * 支援鎖定僅掃描指定的目標 App 包名 (filterPackage)
     */
    fun scanCurrentScreenElements(filterPackage: String? = null): List<com.clickassistant.model.ScannedElement> {
        val resultList = mutableListOf<com.clickassistant.model.ScannedElement>()
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val targetPkg = filterPackage ?: lockedTargetPackageName.ifBlank { null }

        try {
            rootInActiveWindow?.let { roots.add(it) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                windows?.forEach { win ->
                    win.root?.let { r ->
                        if (!roots.contains(r)) roots.add(r)
                    }
                }
            }
        } catch (_: Exception) {}

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 30) return

            try {
                val nodePkg = try { node.packageName?.toString() ?: "" } catch (_: Exception) { "" }
                val viewId = try { node.viewIdResourceName ?: "" } catch (_: Exception) { "" }

                // 排除點擊助手自身的懸浮控制欄與 UI 節點
                if (nodePkg == packageName || viewId.contains("com.clickassistant") || viewId.contains(packageName)) return

                // 若指定了目標 App 包名，則嚴格只掃描該 App 的節點！
                if (targetPkg != null && targetPkg.isNotBlank() && nodePkg.isNotBlank() && nodePkg != targetPkg) {
                    val count = try { node.childCount } catch (_: Exception) { 0 }
                    for (i in 0 until count) {
                        val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                        try { traverse(child, depth + 1) } catch (_: Exception) {} finally {
                            recycleNode(child)
                        }
                    }
                    return
                }

                val txt = try { node.text?.toString()?.trim() ?: "" } catch (_: Exception) { "" }
                val desc = try { node.contentDescription?.toString()?.trim() ?: "" } catch (_: Exception) { "" }
                val cls = try { node.className?.toString() ?: "" } catch (_: Exception) { "" }

                if (txt.isNotBlank() || desc.isNotBlank() || viewId.isNotBlank()) {
                    val rect = Rect()
                    try { node.getBoundsInScreen(rect) } catch (_: Exception) {}
                    if (rect.width() > 0 && rect.height() > 0) {
                        val elem = com.clickassistant.model.ScannedElement(
                            text = txt,
                            contentDesc = desc,
                            viewId = viewId,
                            className = cls,
                            bounds = rect
                        )
                        if (!resultList.any { it.text == txt && it.contentDesc == desc && it.viewId == viewId && it.bounds == rect }) {
                            resultList.add(elem)
                        }
                    }
                }

                val count = try { node.childCount } catch (_: Exception) { 0 }
                for (i in 0 until count) {
                    val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                    try { traverse(child, depth + 1) } catch (_: Exception) {} finally {
                        recycleNode(child)
                    }
                }
            } catch (_: Exception) {}
        }

        for (root in roots) {
            try { traverse(root, 0) } catch (_: Exception) {} finally {
                recycleNode(root)
            }
        }

        return resultList
    }

    /**
     * 搜尋當前畫面的 AccessibilityNodeInfo 節點，查找符合的目標文字/描述/ID
     * 支援多視窗 (Dialog / Alert / Multi-window)、多欄位 (Text / Description / Hint / Tooltip) 與重試機制
     */
    private suspend fun findTargetNodeOnScreen(target: String, mode: ConditionMatchMode): PointF? {
        val cleanTarget = target.trim()
        if (cleanTarget.isEmpty()) return null

        // 重試最多 3 次（異步非阻塞間隔 150ms），因應彈窗或新頁面繪製時間差
        for (attempt in 0 until 3) {
            val roots = mutableListOf<AccessibilityNodeInfo>()
            try {
                rootInActiveWindow?.let { roots.add(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    windows?.forEach { win ->
                        win.root?.let { r ->
                            if (!roots.contains(r)) roots.add(r)
                        }
                    }
                }
            } catch (_: Exception) {}

            try {
                for (root in roots) {
                    val foundPt = searchInNodeTree(root, cleanTarget, mode)
                    if (foundPt != null) return foundPt
                }
            } finally {
                // 每輪重試結束後回收所有 root node，避免 Binder IPC 資源耗盡
                roots.forEach { recycleNode(it) }
            }

            if (attempt < 2) {
                delay(150)
            }
        }
        return null
    }

    private fun searchInNodeTree(node: AccessibilityNodeInfo?, target: String, mode: ConditionMatchMode): PointF? {
        if (node == null) return null

        val nodePkg = node.packageName?.toString() ?: ""
        val viewId = node.viewIdResourceName ?: ""
        // 排除點擊助手自身的懸浮控制欄與 UI 節點
        if (nodePkg == packageName || viewId.contains("com.clickassistant") || viewId.contains(packageName)) return null

        // 若設定了鎖定目標 App 包名，只搜尋該 App 內的節點
        val targetPkg = lockedTargetPackageName
        if (targetPkg.isNotBlank() && nodePkg.isNotBlank() && nodePkg != targetPkg) {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    val res = searchInNodeTree(child, target, mode)
                    if (res != null) return res
                } finally {
                    recycleNode(child)
                }
            }
            return null
        }

        val isMatched = when (mode) {
            ConditionMatchMode.TEXT_CONTAINS -> {
                val textStr = node.text?.toString()?.trim() ?: ""
                val descStr = node.contentDescription?.toString()?.trim() ?: ""
                val hintStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString()?.trim() ?: "" else ""
                val tooltipStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.tooltipText?.toString()?.trim() ?: "" else ""

                textStr.contains(target, ignoreCase = true) ||
                descStr.contains(target, ignoreCase = true) ||
                hintStr.contains(target, ignoreCase = true) ||
                tooltipStr.contains(target, ignoreCase = true)
            }
            ConditionMatchMode.VIEW_ID_MATCH -> {
                val idStr = node.viewIdResourceName ?: ""
                idStr.contains(target, ignoreCase = true)
            }
            else -> false
        }

        if (isMatched) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                return PointF(rect.centerX().toFloat(), rect.centerY().toFloat())
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                val res = searchInNodeTree(child, target, mode)
                if (res != null) return res
            } finally {
                recycleNode(child)
            }
        }

        return null
    }

    /**
     * 執行手勢動作（掛起函式，會等待手勢完成後才返回）
     * @return 執行記錄用的描述文字（WAIT / CONDITION 回傳空字串，由上層處理）
     */
    private suspend fun executeAction(action: ScriptAction, offset: Int, currentRun: Int, antiDetection: Boolean = false): String {
        val screenSize = getScreenSize()
        val curW = screenSize.x.toInt()
        val curH = screenSize.y.toInt()

        val recW = if (action.screenWidth > 0) action.screenWidth else curW
        val recH = if (action.screenHeight > 0) action.screenHeight else curH

        // 🌟 跨裝置自動等比例座標縮放換算 (Auto Coordinate Scaling)
        // 統一使用 computeScale（>15% 差異才縮放），與顏色條件取樣策略一致
        val scaleX = computeScale(recW, curW)
        val scaleY = computeScale(recH, curH)

        val rawX1 = action.getCalculatedX1(currentRun, recW, recH)
        val rawY1 = action.getCalculatedY1(currentRun, recW, recH)
        val rawX2 = action.getCalculatedX2(currentRun, recW, recH)
        val rawY2 = action.getCalculatedY2(currentRun, recW, recH)

        val calcX1 = (rawX1 * scaleX) + offset
        val calcY1 = (rawY1 * scaleY) + offset
        val calcX2 = (rawX2 * scaleX) + offset
        val calcY2 = (rawY2 * scaleY) + offset

        return when (action.type) {
            ScriptAction.ActionType.CLICK -> {
                if (scaleX != 1.0f || scaleY != 1.0f) {
                    Log.d("ClickAssistant", "執行點擊 (輪次 $currentRun) 縮放前: ($rawX1, $rawY1) ➔ 縮放後: ($calcX1, $calcY1) [換算比例: ${scaleX}x${scaleY}]")
                } else {
                    Log.d("ClickAssistant", "執行點擊 (輪次 $currentRun) 座標: ($calcX1, $calcY1)")
                }
                awaitClickGesture(calcX1, calcY1, antiDetection)
                val offsetDesc = if (offset != 0) "（含隨機偏移 $offset）" else ""
                val scaleDesc = if (scaleX != 1.0f || scaleY != 1.0f) "（已縮放 ${"%.2f".format(scaleX)}x）" else ""
                "👆 點擊 (${calcX1.toInt()}, ${calcY1.toInt()})$offsetDesc$scaleDesc"
            }
            ScriptAction.ActionType.SWIPE -> {
                if (scaleX != 1.0f || scaleY != 1.0f) {
                    Log.d("ClickAssistant", "執行滑動 (輪次 $currentRun) 縮放前: ($rawX1, $rawY1)->($rawX2, $rawY2) ➔ 縮放後: ($calcX1, $calcY1)->($calcX2, $calcY2)")
                } else {
                    Log.d("ClickAssistant", "執行滑動 (輪次 $currentRun) 起點: ($calcX1, $calcY1) ➔ 終點: ($calcX2, $calcY2)")
                }
                awaitSwipeGesture(calcX1, calcY1, calcX2, calcY2, max(action.duration, 100L), antiDetection)
                "👉 滑動 (${calcX1.toInt()}, ${calcY1.toInt()}) → (${calcX2.toInt()}, ${calcY2.toInt()}) ${max(action.duration, 100L)}ms"
            }
            ScriptAction.ActionType.WAIT -> ""   // handled by caller
            ScriptAction.ActionType.CONDITION -> "" // handled by caller
        }
    }

    /**
     * 公開方法：擷取指定座標的螢幕像素顏色 (Hex)，供顏色選擇器使用
     * @return 格式如 "#FF5722" 的 Hex 色碼；失敗或不可用時回傳 null
     */
    fun capturePixelColorPublic(x: Float, y: Float, onResult: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            mainHandler.post {
                showToast("⚠️ 像素顏色取樣僅支援 Android 11 (API 30) 以上")
            }
            onResult(null)
            return
        }
        val screenSize = getScreenSize()
        val screenW = screenSize.x.coerceAtLeast(1f)
        val screenH = screenSize.y.coerceAtLeast(1f)

        scope.launch(Dispatchers.IO) {
            try {
                val bitmap = captureScreenBitmapSync()
                if (bitmap != null) {
                    val pxX = (x * bitmap.width / screenW).toInt().coerceIn(0, bitmap.width - 1)
                    val pxY = (y * bitmap.height / screenH).toInt().coerceIn(0, bitmap.height - 1)
                    val pxColor = bitmap.getPixel(pxX, pxY)
                    val r = android.graphics.Color.red(pxColor)
                    val g = android.graphics.Color.green(pxColor)
                    val b = android.graphics.Color.blue(pxColor)
                    val hex = String.format("#%02X%02X%02X", r, g, b)
                    Log.d("ClickAssistant", "取樣點 ($x, $y) -> Bitmap像素 ($pxX, $pxY), 格式: $hex (RGB: $r, $g, $b)")
                    bitmap.recycle()
                    withContext(Dispatchers.Main) { onResult(hex) }
                } else {
                    Log.w("ClickAssistant", "capturePixelColorPublic 取得 bitmap 為 null")
                    withContext(Dispatchers.Main) { onResult(null) }
                }
            } catch (e: Exception) {
                Log.e("ClickAssistant", "capturePixelColorPublic 錯誤", e)
                withContext(Dispatchers.Main) { onResult(null) }
            }
        }
    }

    // ---- 模板圖快取（Base64 解碼成本高，播放期間重複使用） ----
    // LruCache 內部已同步（播放協程 / 條件即時測試 / onDestroy 分屬不同執行緒，避免多執行緒競爭），
    // 且設有張數上限，超過時自動移除最久未用項目並回收 Bitmap，避免 Native Heap 累積導致 OOM
    private val templateBitmapCache = object : android.util.LruCache<String, android.graphics.Bitmap>(MAX_TEMPLATE_CACHE_SIZE) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: android.graphics.Bitmap, newValue: android.graphics.Bitmap?) {
            if (evicted && oldValue !== newValue && !oldValue.isRecycled) {
                try { oldValue.recycle() } catch (_: Exception) {}
            }
        }
    }

    private fun getTemplateBitmap(base64: String): android.graphics.Bitmap? {
        if (base64.isBlank()) return null
        templateBitmapCache[base64]?.let { if (!it.isRecycled) return it }
        return try {
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp != null) templateBitmapCache.put(base64, bmp)
            bmp
        } catch (e: Exception) {
            Log.e("ClickAssistant", "模板圖 Base64 解碼失敗", e)
            null
        }
    }

    /**
     * ✂️ 截取以 (x, y) 為中心、邊長 sizePx 的螢幕區塊，編碼為 Base64 PNG 模板圖
     * @param onResult 主執行緒回調 Base64 PNG；失敗回傳 null
     */
    fun captureTemplatePublic(x: Float, y: Float, sizePx: Int, onResult: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            mainHandler.post {
                showToast("⚠️ 模板截取僅支援 Android 11 (API 30) 以上")
            }
            onResult(null)
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val bitmap = captureScreenBitmapSync()
                if (bitmap == null) {
                    Log.w("ClickAssistant", "captureTemplatePublic 取得 bitmap 為 null")
                    withContext(Dispatchers.Main) { onResult(null) }
                    return@launch
                }
                val screenSize = getScreenSize()
                val screenW = screenSize.x.coerceAtLeast(1f)
                val screenH = screenSize.y.coerceAtLeast(1f)
                val pxX = (x * bitmap.width / screenW).toInt()
                val pyY = (y * bitmap.height / screenH).toInt()
                val w = sizePx.coerceAtMost(bitmap.width)
                val h = sizePx.coerceAtMost(bitmap.height)
                val left = (pxX - w / 2).coerceIn(0, bitmap.width - w)
                val top = (pyY - h / 2).coerceIn(0, bitmap.height - h)

                val crop = android.graphics.Bitmap.createBitmap(bitmap, left, top, w, h)
                bitmap.recycle()
                val baos = java.io.ByteArrayOutputStream()
                crop.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, baos)
                val base64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
                crop.recycle()
                Log.d("ClickAssistant", "模板截取成功：中心($pxX, $pyY) 尺寸 ${w}x${h}，Base64 ${base64.length} 字元")
                withContext(Dispatchers.Main) { onResult(base64) }
            } catch (e: Exception) {
                Log.e("ClickAssistant", "captureTemplatePublic 錯誤", e)
                withContext(Dispatchers.Main) { onResult(null) }
            }
        }
    }

    private fun hardwareToSoftwareBitmap(hwBitmap: android.graphics.Bitmap): android.graphics.Bitmap? {
        // 🌟 方法 1：android.graphics.Picture 向量繪圖錄製與軟體 Canvas 繪製 (跨 Android 廠商 ROM 相容)
        try {
            val picture = android.graphics.Picture()
            val recordingCanvas = picture.beginRecording(hwBitmap.width, hwBitmap.height)
            recordingCanvas.drawBitmap(hwBitmap, 0f, 0f, null)
            picture.endRecording()

            val swBitmap = android.graphics.Bitmap.createBitmap(
                hwBitmap.width,
                hwBitmap.height,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val swCanvas = android.graphics.Canvas(swBitmap)
            swCanvas.drawPicture(picture)
            Log.d("ClickAssistant", "Picture 轉繪成功！尺寸: ${swBitmap.width}x${swBitmap.height}")
            return swBitmap
        } catch (e: Exception) {
            Log.w("ClickAssistant", "Picture 轉繪失敗，切換至備用模式", e)
        }

        // 🌟 方法 2：hwBitmap.copy 備退
        try {
            val copyBitmap = hwBitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            if (copyBitmap != null) {
                Log.d("ClickAssistant", "hwBitmap.copy 成功！")
                return copyBitmap
            }
        } catch (e: Exception) {
            Log.w("ClickAssistant", "hwBitmap.copy 備退失敗", e)
        }

        // 🌟 方法 3：HardwareRenderer + ImageReader 異步轉繪
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var imageReader: android.media.ImageReader? = null
            var hardwareRenderer: android.graphics.HardwareRenderer? = null
            var acquiredImage: android.media.Image? = null
            try {
                val width = hwBitmap.width
                val height = hwBitmap.height
                val renderNode = android.graphics.RenderNode("hwToSw")
                renderNode.setPosition(0, 0, width, height)
                val canvas = renderNode.beginRecording()
                canvas.drawBitmap(hwBitmap, 0f, 0f, null)
                renderNode.endRecording()

                imageReader = android.media.ImageReader.newInstance(
                    width, height,
                    android.graphics.PixelFormat.RGBA_8888, 2
                )
                val latch = java.util.concurrent.CountDownLatch(1)

                imageReader.setOnImageAvailableListener({ reader ->
                    try {
                        acquiredImage = reader.acquireLatestImage()
                    } catch (e: Exception) {
                        Log.e("ClickAssistant", "acquireLatestImage 失敗", e)
                    } finally {
                        latch.countDown()
                    }
                }, mainHandler)

                hardwareRenderer = android.graphics.HardwareRenderer()
                hardwareRenderer.setSurface(imageReader.surface)
                hardwareRenderer.setContentRoot(renderNode)
                hardwareRenderer.createRenderRequest().syncAndDraw()

                latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)

                val image = acquiredImage
                if (image == null) {
                    Log.w("ClickAssistant", "ImageReader 逾時未收到 GPU 渲染幀")
                    return null
                }

                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width

                val paddedWidth = width + rowPadding / pixelStride
                val swBitmap = android.graphics.Bitmap.createBitmap(paddedWidth, height, android.graphics.Bitmap.Config.ARGB_8888)
                swBitmap.copyPixelsFromBuffer(buffer)

                return if (paddedWidth != width) {
                    val cropped = android.graphics.Bitmap.createBitmap(swBitmap, 0, 0, width, height)
                    swBitmap.recycle()
                    cropped
                } else {
                    swBitmap
                }
            } catch (e: Exception) {
                Log.e("ClickAssistant", "hardwareToSoftwareBitmap 轉換例外", e)
            } finally {
                try { acquiredImage?.close() } catch (_: Exception) {}
                try { imageReader?.close() } catch (_: Exception) {}
                try { hardwareRenderer?.destroy() } catch (_: Exception) {}
            }
        }
        return null
    }

    /**
     * 截圖（掛起函式）。
     * 使用 suspendCancellableCoroutine（支援協程取消）並外包逾時保護，
     * 確保系統回調不來或例外路徑時協程不會永久掛起；逾時或失敗一律回傳 null。
     */
    private suspend fun captureScreenBitmapSync(): android.graphics.Bitmap? = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) {
        suspendCancellableCoroutine<android.graphics.Bitmap?> { continuation ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            // 以服務 scope 接管後續轉換（跟隨服務生命週期），並在背景執行緒處理。
                            // 即使 continuation 已逾時/取消，仍須關閉 HardwareBuffer 避免原生資源洩漏；
                            // 此時產出的 swBitmap 不會被取用，主動回收以免 Native Heap 累積。
                            scope.launch {
                                var swBitmap: android.graphics.Bitmap? = null
                                var hwBitmap: android.graphics.Bitmap? = null
                                val buffer = screenshot.hardwareBuffer
                                try {
                                    if (continuation.isActive) {
                                        hwBitmap = android.graphics.Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                        if (hwBitmap != null) {
                                            swBitmap = hardwareToSoftwareBitmap(hwBitmap)
                                        }
                                    }
                                } catch (e: Exception) {
                                    Log.e("ClickAssistant", "HardwareBuffer 轉換成 Software Bitmap 失敗", e)
                                } finally {
                                    try { hwBitmap?.recycle() } catch (_: Exception) {}
                                    try { buffer.close() } catch (_: Exception) {}
                                }
                                if (continuation.isActive) {
                                    continuation.resume(swBitmap)
                                } else {
                                    swBitmap?.let { bmp -> try { bmp.recycle() } catch (_: Exception) {} }
                                }
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            Log.w("ClickAssistant", "takeScreenshot 失敗 errorCode=$errorCode")
                            if (continuation.isActive) continuation.resume(null)
                        }
                    })
                } catch (e: Exception) {
                    Log.e("ClickAssistant", "takeScreenshot 呼叫異常", e)
                    if (continuation.isActive) continuation.resume(null)
                }
            } else {
                Log.w("ClickAssistant", "captureScreenBitmapSync: API < 30，不支援截圖功能")
                continuation.resume(null)
            }
        }
    }

    fun performClickGesturePublic(x: Float, y: Float, onComplete: (() -> Unit)? = null) {
        performClickGesture(x, y, false, onComplete)
    }

    /**
     * 點擊手勢（掛起等待版）— 等待系統 onCompleted / onCancelled 回調後才返回。
     * 播放迴圈專用：確保上一個手勢完整結束後才送出下一個手勢，
     * 避免 delayAfter 小於手勢實際執行時間時手勢重疊，被系統拒絕而動作失效。
     * 外包逾時保護：dispatchGesture 罕見地不回呼時，協程不會永久懸掛（逾時後視為完成續行）。
     */
    private suspend fun awaitClickGesture(x: Float, y: Float, antiDetection: Boolean) =
        withTimeoutOrNull(GESTURE_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { cont ->
                performClickGesture(x, y, antiDetection) {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }

    /** 滑動手勢（掛起等待版），機制同 awaitClickGesture */
    private suspend fun awaitSwipeGesture(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long, antiDetection: Boolean) =
        withTimeoutOrNull(GESTURE_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { cont ->
                performSwipeGesture(x1, y1, x2, y2, duration, antiDetection) {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }

    fun performSwipeGesturePublic(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long, onComplete: (() -> Unit)? = null) {
        performSwipeGesture(x1, y1, x2, y2, duration, false, onComplete)
    }

    /**
     * 點擊手勢 — 支援防封號擬人化隨機按壓時間
     */
    private fun performClickGesture(x: Float, y: Float, antiDetection: Boolean = false, onComplete: (() -> Unit)? = null) {
        try {
            val path = Path().apply {
                moveTo(x, y)
                lineTo(x + 1f, y + 1f)
            }
            // 🌟 防封號擬人化：按壓時間隨機化 (85ms ~ 165ms)，避免固定 100ms
            val pressDuration = if (antiDetection) Random.nextLong(85L, 165L) else 100L
            val stroke = GestureDescription.StrokeDescription(path, 0, pressDuration)
            val gesture = GestureDescription.Builder()
                .addStroke(stroke)
                .build()

            Log.d("ClickAssistant", "dispatchGesture click ($x, $y), pressDuration=${pressDuration}ms")
            var isCallbackInvoked = false
            val safeCallback = {
                if (!isCallbackInvoked) {
                    isCallbackInvoked = true
                    onComplete?.invoke()
                }
            }

            val result = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    safeCallback()
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.w("ClickAssistant", "performClickGesture 被取消")
                    safeCallback()
                }
            }, mainHandler)

            if (!result) {
                Log.w("ClickAssistant", "dispatchGesture 回傳 false")
                showToast("手勢失敗 ($x, $y)")
                safeCallback()
            }
        } catch (e: Exception) {
            Log.e("ClickAssistant", "performClickGesture 錯誤", e)
            onComplete?.invoke()
        }
    }

    /**
     * 滑動手勢 — 支援防封號擬人化貝茲曲線 (Bezier Curved Swipe)
     */
    private fun performSwipeGesture(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long, antiDetection: Boolean = false, onComplete: (() -> Unit)? = null) {
        try {
            val path = Path().apply {
                moveTo(x1, y1)
                if (antiDetection) {
                    // 🌟 防封號擬人化：構建二次貝茲曲線，模擬人類手指劃過時的自然弧度
                    val midX = (x1 + x2) / 2f
                    val midY = (y1 + y2) / 2f
                    val offsetX = Random.nextFloat() * 40f - 20f
                    val offsetY = Random.nextFloat() * 40f - 20f
                    quadTo(midX + offsetX, midY + offsetY, x2, y2)
                } else {
                    lineTo(x2, y2)
                }
            }
            val strokeDuration = if (antiDetection) {
                val jitter = (duration * 0.15).toLong().coerceAtLeast(20L)
                (duration + Random.nextLong(-jitter, jitter + 1)).coerceAtLeast(100L)
            } else {
                duration
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, strokeDuration)
            val gesture = GestureDescription.Builder()
                .addStroke(stroke)
                .build()

            Log.d("ClickAssistant", "dispatchGesture swipe ($x1,$y1)->($x2,$y2), strokeDuration=${strokeDuration}ms")
            var isCallbackInvoked = false
            val safeCallback = {
                if (!isCallbackInvoked) {
                    isCallbackInvoked = true
                    onComplete?.invoke()
                }
            }

            val result = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    safeCallback()
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.w("ClickAssistant", "performSwipeGesture 被取消")
                    safeCallback()
                }
            }, mainHandler)

            if (!result) {
                Log.w("ClickAssistant", "dispatchGesture swipe 回傳 false")
                safeCallback()
            }
        } catch (e: Exception) {
            Log.e("ClickAssistant", "performSwipeGesture 錯誤", e)
            onComplete?.invoke()
        }
    }

    private fun showToast(text: String) {
        uiHandler?.post {
            try {
                Toast.makeText(this@ClickAccessibilityService, text, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.e("ClickAssistant", "Toast 失敗", e)
            }
        }
    }

    /**
     * 取樣指定座標的像素顏色並與目標色比對（含周圍 3x3 區域）
     * @return Pair(是否匹配, 中心點實際色碼 Hex；截圖失敗或不支援時色碼為 null)
     */
    private suspend fun analyzePixelColorOnScreen(
        x: Float,
        y: Float,
        targetColorHex: String,
        tolerance: Int
    ): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                Log.w("ClickAssistant", "顏色比對不支援 Android 10 以下 (API < 30)")
                return@withContext Pair(false, null)
            }
            val targetColorInt = try {
                android.graphics.Color.parseColor(targetColorHex.ifBlank { "#FF0000" })
            } catch (_: Exception) {
                android.graphics.Color.RED
            }

            val targetR = android.graphics.Color.red(targetColorInt)
            val targetG = android.graphics.Color.green(targetColorInt)
            val targetB = android.graphics.Color.blue(targetColorInt)

            val bitmap = captureScreenBitmapSync() ?: return@withContext Pair(false, null)

            try {
                val pxX = x.toInt().coerceIn(0, bitmap.width - 1)
                val pxY = y.toInt().coerceIn(0, bitmap.height - 1)
                val maxDiff = (255 * (tolerance / 100f)).toInt().coerceAtLeast(1)

                val centerColor = bitmap.getPixel(pxX, pxY)
                val centerHex = String.format(
                    "#%02X%02X%02X",
                    android.graphics.Color.red(centerColor),
                    android.graphics.Color.green(centerColor),
                    android.graphics.Color.blue(centerColor)
                )

                var matched = false
                // 🌟 關鍵修復：抽樣標點與周圍 3x3 區域像素，避免手指微小誤差或字型抗鋸齒邊緣導致比對失敗
                for (dx in -1..1) {
                    for (dy in -1..1) {
                        val cx = (pxX + dx).coerceIn(0, bitmap.width - 1)
                        val cy = (pxY + dy).coerceIn(0, bitmap.height - 1)
                        val pxColor = bitmap.getPixel(cx, cy)
                        val r = android.graphics.Color.red(pxColor)
                        val g = android.graphics.Color.green(pxColor)
                        val b = android.graphics.Color.blue(pxColor)

                        val diffR = kotlin.math.abs(r - targetR)
                        val diffG = kotlin.math.abs(g - targetG)
                        val diffB = kotlin.math.abs(b - targetB)

                        if (diffR <= maxDiff && diffG <= maxDiff && diffB <= maxDiff) {
                            matched = true
                            Log.d("ClickAssistant", "像素色彩匹配成功於 ($cx, $cy): 實際 RGB($r, $g, $b) vs 目標 RGB($targetR, $targetG, $targetB) -> 門檻: $maxDiff")
                            break
                        }
                    }
                    if (matched) break
                }
                Pair(matched, centerHex)
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            Log.e("ClickAssistant", "analyzePixelColorOnScreen 錯誤", e)
            Pair(false, null)
        }
    }

    private suspend fun checkPixelColorMatchOnScreen(
        x: Float,
        y: Float,
        targetColorHex: String,
        tolerance: Int
    ): Boolean = analyzePixelColorOnScreen(x, y, targetColorHex, tolerance).first

    /**
     * 🧪 立即測試條件動作一次（供編輯對話框即時驗證，不影響播放狀態）
     * @param onResult 於主執行緒回調 (matched, detail)
     */
    fun testConditionOnce(action: ScriptAction, onResult: (Boolean, String) -> Unit) {
        // 與播放行為一致：清除掃描器留下的 App 鎖定，避免測試被舊鎖定誤限制
        lockedTargetPackageName = ""
        scope.launch {
            try {
                when (action.conditionMode) {
                    ConditionMatchMode.COLOR_MATCH, ConditionMatchMode.COLOR_NOT_MATCH -> {
                        val screenSize = getScreenSize()
                        val curW = screenSize.x.toInt()
                        val curH = screenSize.y.toInt()
                        val recW = if (action.screenWidth > 0) action.screenWidth else curW
                        val recH = if (action.screenHeight > 0) action.screenHeight else curH
                        val scaleX = computeScale(recW, curW)
                        val scaleY = computeScale(recH, curH)
                        val targetX = action.getCalculatedX1(1, recW, recH) * scaleX
                        val targetY = action.getCalculatedY1(1, recW, recH) * scaleY

                        val (colorMatched, actualHex) = analyzePixelColorOnScreen(targetX, targetY, action.targetColor, action.colorTolerance)
                        val matched = if (action.conditionMode == ConditionMatchMode.COLOR_MATCH) colorMatched else !colorMatched
                        val detail = if (actualHex != null) {
                            "取樣點 (${targetX.toInt()}, ${targetY.toInt()})\n實際顏色 $actualHex  vs  目標 ${action.targetColor}（容差 ${action.colorTolerance}）"
                        } else {
                            "⚠️ 無法截圖取樣（需 Android 11+ 且無障礙服務已授予截圖權限）"
                        }
                        com.clickassistant.model.PlaybackLog.add(0, 0, "🧪 條件測試 ${action.targetColor}：${if (matched) "✅ 命中" else "❌ 未命中"}")
                        withContext(Dispatchers.Main) { onResult(matched, detail) }
                    }
                    ConditionMatchMode.IMAGE_MATCH, ConditionMatchMode.IMAGE_NOT_MATCH -> {
                        val template = getTemplateBitmap(action.templateImageBase64)
                        if (template == null) {
                            withContext(Dispatchers.Main) { onResult(false, "⚠️ 尚未截取模板圖，請先按「✂️ 截取模板圖」") }
                            return@launch
                        }
                        val screenBmp = captureScreenBitmapSync()
                        if (screenBmp == null) {
                            withContext(Dispatchers.Main) { onResult(false, "⚠️ 無法截圖（需 Android 11+ 且無障礙服務已授予截圖權限）") }
                            return@launch
                        }
                        val result = com.clickassistant.util.ImageMatcher.findTemplate(
                            screenBmp, template, action.imageMatchThreshold / 100f
                        )
                        screenBmp.recycle()
                        val found = result.found
                        val matched = if (action.conditionMode == ConditionMatchMode.IMAGE_MATCH) found else !found
                        val detail = if (found) {
                            "模板 ${template.width}x${template.height}，相似度 ${"%.2f".format(result.score)}（門檻 ${action.imageMatchThreshold / 100f}）\n位置: (${result.centerX.toInt()}, ${result.centerY.toInt()})"
                        } else {
                            "模板 ${template.width}x${template.height}，最高相似度 ${"%.2f".format(result.score)}（門檻 ${action.imageMatchThreshold / 100f}）\n全畫面找不到足夠相似的區域"
                        }
                        com.clickassistant.model.PlaybackLog.add(0, 0, "🧪 條件測試 🖼：${if (matched) "✅ 命中" else "❌ 未命中"}（相似度 ${"%.2f".format(result.score)}）")
                        withContext(Dispatchers.Main) { onResult(matched, detail) }
                    }
                    else -> {
                        val pt = withContext(Dispatchers.Default) {
                            findTargetNodeOnScreen(action.targetText, action.conditionMode)
                        }
                        val matched = pt != null
                        val detail = if (pt != null) {
                            "在當前畫面找到「${action.targetText}」\n位置: (${pt.x.toInt()}, ${pt.y.toInt()})"
                        } else {
                            "在當前畫面找不到「${action.targetText}」\n（可切換到目標 App 後再測）"
                        }
                        com.clickassistant.model.PlaybackLog.add(0, 0, "🧪 條件測試「${action.targetText}」：${if (matched) "✅ 命中" else "❌ 未命中"}")
                        withContext(Dispatchers.Main) { onResult(matched, detail) }
                    }
                }
            } catch (e: Exception) {
                Log.e("ClickAssistant", "testConditionOnce 錯誤", e)
                withContext(Dispatchers.Main) { onResult(false, "測試錯誤：${e.message}") }
            }
        }
    }
}
