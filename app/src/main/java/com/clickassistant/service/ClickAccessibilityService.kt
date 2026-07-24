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
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.defaultDisplay.getRealMetrics(metrics)
        } else {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
        }
        return PointF(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
    }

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
                    val isFirstLoop = (loop == 0)
                    val isLastLoop = (loopCount > 0 && loop == loopCount - 1)

                    var index = 0
                    while (index < actions.size && isPlaying) {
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
                                if (action.duration > 0) delay(action.duration)
                            } else if (action.type == ScriptAction.ActionType.CONDITION) {
                                val isMatched: Boolean
                                val targetPt: PointF?

                                if (action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_MATCH ||
                                    action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_NOT_MATCH
                                ) {
                                    val screenSize = getScreenSize()
                                    val curW = screenSize.x.toInt()
                                    val curH = screenSize.y.toInt()
                                    val recW = if (action.screenWidth > 0) action.screenWidth else curW
                                    val recH = if (action.screenHeight > 0) action.screenHeight else curH

                                    // 🌟 關鍵修復：僅當螢幕寬高顯著不同 (>15% 跨裝置差異) 時才進行座標比例縮放，避免同裝置因 status bar/nav bar 造成的 Y 軸偏移
                                    val scaleX = if (recW > 0 && kotlin.math.abs(curW - recW) > curW * 0.15f) curW.toFloat() / recW.toFloat() else 1.0f
                                    val scaleY = if (recH > 0 && kotlin.math.abs(curH - recH) > curH * 0.15f) curH.toFloat() / recH.toFloat() else 1.0f

                                    val targetX = action.getCalculatedX1(loop + 1, recW, recH) * scaleX
                                    val targetY = action.getCalculatedY1(loop + 1, recW, recH) * scaleY

                                    val colorMatched = checkPixelColorMatchOnScreen(targetX, targetY, action.targetColor, action.colorTolerance)
                                    isMatched = if (action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_MATCH) colorMatched else !colorMatched
                                    targetPt = PointF(targetX, targetY)
                                } else {
                                    targetPt = withContext(Dispatchers.Main) {
                                        findTargetNodeOnScreen(action.targetText, action.conditionMode)
                                    }
                                    isMatched = (targetPt != null)
                                }

                                if (isMatched) {
                                    Log.d("ClickAssistant", "條件匹配成功！模式: ${action.conditionMode}")
                                    when (action.onMatchAction) {
                                        MatchResultAction.CLICK_MATCHED_TARGET -> {
                                            val clickPt = targetPt ?: PointF(action.getCalculatedX1(), action.getCalculatedY1())
                                            withContext(Dispatchers.Main) {
                                                performClickGesture(clickPt.x, clickPt.y, antiDetection)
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
                            } else {
                                // 在主執行緒執行手勢
                                withContext(Dispatchers.Main) {
                                    executeAction(action, offsets.getOrElse(index) { 0 }, loop + 1, antiDetection)
                                }
                            }

                            // 動作後等待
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

                        withContext(Dispatchers.Main) {
                            onProgress?.invoke(index + 1, actions.size, loop + 1, maxLoops)
                        }

                        index = jumpTarget ?: (index + 1)
                    }
                    loop++
                }

                Log.d("ClickAssistant", "播放正常結束")
            } catch (e: CancellationException) {
                Log.d("ClickAssistant", "播放已取消")
                throw e
            } catch (e: Exception) {
                Log.e("ClickAssistant", "播放錯誤", e)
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
        isPlaying = false
        isPaused = false
        playbackJob?.cancel()
        playbackJob = null
        onProgress?.invoke(0, 0, 0, 0)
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
                    val p = try { win.root?.packageName?.toString() ?: "" } catch (_: Exception) { "" }
                    p.isNotBlank() && p != packageName && p != "com.android.systemui" && p != "android"
                }

                val targetWin = appWindows?.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                    ?: appWindows?.firstOrNull()

                val foundPkg = try { targetWin?.root?.packageName?.toString() ?: "" } catch (_: Exception) { "" }
                if (foundPkg.isNotBlank() && foundPkg != packageName) return foundPkg
            }

            val rootPkg = try { rootInActiveWindow?.packageName?.toString() ?: "" } catch (_: Exception) { "" }
            if (rootPkg.isNotBlank() && rootPkg != packageName && rootPkg != "com.android.systemui" && rootPkg != "android") {
                return rootPkg
            }
        } catch (_: Exception) {}

        return ""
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
                        try { traverse(node.getChild(i), depth + 1) } catch (_: Exception) {}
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
                    try { traverse(node.getChild(i), depth + 1) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }

        for (root in roots) {
            traverse(root, 0)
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

            for (root in roots) {
                val foundPt = searchInNodeTree(root, cleanTarget, mode)
                if (foundPt != null) return foundPt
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
                val res = searchInNodeTree(child, target, mode)
                if (res != null) return res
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
            val res = searchInNodeTree(child, target, mode)
            if (res != null) return res
        }

        return null
    }

    private fun executeAction(action: ScriptAction, offset: Int, currentRun: Int, antiDetection: Boolean = false) {
        val screenSize = getScreenSize()
        val curW = screenSize.x.toInt()
        val curH = screenSize.y.toInt()

        val recW = if (action.screenWidth > 0) action.screenWidth else curW
        val recH = if (action.screenHeight > 0) action.screenHeight else curH

        // 🌟 跨裝置自動等比例座標縮放換算 (Auto Coordinate Scaling)
        val scaleX = if (recW > 0 && recW != curW) curW.toFloat() / recW.toFloat() else 1.0f
        val scaleY = if (recH > 0 && recH != curH) curH.toFloat() / recH.toFloat() else 1.0f

        val rawX1 = action.getCalculatedX1(currentRun, recW, recH)
        val rawY1 = action.getCalculatedY1(currentRun, recW, recH)
        val rawX2 = action.getCalculatedX2(currentRun, recW, recH)
        val rawY2 = action.getCalculatedY2(currentRun, recW, recH)

        val calcX1 = (rawX1 * scaleX) + offset
        val calcY1 = (rawY1 * scaleY) + offset
        val calcX2 = (rawX2 * scaleX) + offset
        val calcY2 = (rawY2 * scaleY) + offset

        when (action.type) {
            ScriptAction.ActionType.CLICK -> {
                if (scaleX != 1.0f || scaleY != 1.0f) {
                    Log.d("ClickAssistant", "執行點擊 (輪次 $currentRun) 縮放前: ($rawX1, $rawY1) ➔ 縮放後: ($calcX1, $calcY1) [換算比例: ${scaleX}x${scaleY}]")
                } else {
                    Log.d("ClickAssistant", "執行點擊 (輪次 $currentRun) 座標: ($calcX1, $calcY1)")
                }
                performClickGesture(calcX1, calcY1, antiDetection)
            }
            ScriptAction.ActionType.SWIPE -> {
                if (scaleX != 1.0f || scaleY != 1.0f) {
                    Log.d("ClickAssistant", "執行滑動 (輪次 $currentRun) 縮放前: ($rawX1, $rawY1)->($rawX2, $rawY2) ➔ 縮放後: ($calcX1, $calcY1)->($calcX2, $calcY2)")
                } else {
                    Log.d("ClickAssistant", "執行滑動 (輪次 $currentRun) 起點: ($calcX1, $calcY1) ➔ 終點: ($calcX2, $calcY2)")
                }
                performSwipeGesture(calcX1, calcY1, calcX2, calcY2, max(action.duration, 100L), antiDetection)
            }
            ScriptAction.ActionType.WAIT -> { /* handled by caller */ }
            ScriptAction.ActionType.CONDITION -> { /* handled by caller */ }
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

        CoroutineScope(Dispatchers.IO).launch {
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

    private fun hardwareToSoftwareBitmap(hwBitmap: android.graphics.Bitmap): android.graphics.Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val width = hwBitmap.width
                val height = hwBitmap.height
                val renderNode = android.graphics.RenderNode("hwToSw")
                renderNode.setPosition(0, 0, width, height)
                val canvas = renderNode.beginRecording()
                canvas.drawBitmap(hwBitmap, 0f, 0f, null)
                renderNode.endRecording()

                val imageReader = android.media.ImageReader.newInstance(
                    width, height,
                    android.graphics.PixelFormat.RGBA_8888, 1
                )
                val hardwareRenderer = android.graphics.HardwareRenderer()
                hardwareRenderer.setSurface(imageReader.surface)
                hardwareRenderer.setContentRoot(renderNode)
                hardwareRenderer.createRenderRequest().syncAndDraw()

                val image = imageReader.acquireNextImage() ?: return null
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width

                val paddedWidth = width + rowPadding / pixelStride
                val swBitmap = android.graphics.Bitmap.createBitmap(paddedWidth, height, android.graphics.Bitmap.Config.ARGB_8888)
                swBitmap.copyPixelsFromBuffer(buffer)

                image.close()
                imageReader.close()
                hardwareRenderer.destroy()

                if (paddedWidth != width) {
                    val cropped = android.graphics.Bitmap.createBitmap(swBitmap, 0, 0, width, height)
                    swBitmap.recycle()
                    cropped
                } else {
                    swBitmap
                }
            } else {
                hwBitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            }
        } catch (e: Exception) {
            Log.e("ClickAssistant", "hardwareToSoftwareBitmap 轉換例外", e)
            null
        }
    }

    private suspend fun captureScreenBitmapSync(): android.graphics.Bitmap? = kotlin.coroutines.suspendCoroutine { continuation ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        CoroutineScope(Dispatchers.Default).launch {
                            var swBitmap: android.graphics.Bitmap? = null
                            try {
                                val buffer = screenshot.hardwareBuffer
                                val colorSpace = screenshot.colorSpace ?: android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
                                val hwBitmap = android.graphics.Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                                if (hwBitmap != null) {
                                    swBitmap = hardwareToSoftwareBitmap(hwBitmap)
                                    hwBitmap.recycle()
                                }
                                buffer.close()
                            } catch (e: Exception) {
                                Log.e("ClickAssistant", "HardwareBuffer 轉換成 Software Bitmap 失敗", e)
                            }
                            continuation.resume(swBitmap)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w("ClickAssistant", "takeScreenshot 失敗 errorCode=$errorCode")
                        continuation.resume(null)
                    }
                })
            } catch (e: Exception) {
                Log.e("ClickAssistant", "takeScreenshot 呼叫異常", e)
                continuation.resume(null)
            }
        } else {
            Log.w("ClickAssistant", "captureScreenBitmapSync: API < 30，不支援截圖功能")
            continuation.resume(null)
        }
    }

    fun performClickGesturePublic(x: Float, y: Float, onComplete: (() -> Unit)? = null) {
        performClickGesture(x, y, false, onComplete)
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

    private suspend fun checkPixelColorMatchOnScreen(
        x: Float,
        y: Float,
        targetColorHex: String,
        tolerance: Int
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                Log.w("ClickAssistant", "顏色比對不支援 Android 10 以下 (API < 30)")
                return@withContext false
            }
            val targetColorInt = try {
                android.graphics.Color.parseColor(targetColorHex.ifBlank { "#FF0000" })
            } catch (_: Exception) {
                android.graphics.Color.RED
            }

            val targetR = android.graphics.Color.red(targetColorInt)
            val targetG = android.graphics.Color.green(targetColorInt)
            val targetB = android.graphics.Color.blue(targetColorInt)

            val bitmap = captureScreenBitmapSync() ?: return@withContext false

            val isMatch = try {
                val pxX = x.toInt().coerceIn(0, bitmap.width - 1)
                val pxY = y.toInt().coerceIn(0, bitmap.height - 1)
                val maxDiff = (255 * (tolerance / 100f)).toInt().coerceAtLeast(1)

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
                matched
            } finally {
                bitmap.recycle()
            }
            isMatch
        } catch (e: Exception) {
            Log.e("ClickAssistant", "checkPixelColorMatchOnScreen 錯誤", e)
            false
        }
    }
}
