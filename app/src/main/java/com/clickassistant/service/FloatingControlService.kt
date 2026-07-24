package com.clickassistant.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import com.clickassistant.R
import com.clickassistant.model.ScriptAction
import com.clickassistant.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FloatingControlService : Service() {

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var floatingParams: WindowManager.LayoutParams? = null
    private var dotView: View? = null  // 錄製浮標（可獨立拖曳）

    // 狀態
    private var isRecording = false
    private var isRecordingDrag = false
    private var isProcessingTouch = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingDragX = 0f
    private var pendingDragY = 0f
    private var lastRecordedTime = 0L
    private var intervalMs: Long = 500L
    private var loopCount: Int = 1
    private var loopIntervalMs: Long = 0L
    private var randomOffset: Int = 0
    private var antiDetection: Boolean = false

    var isShowing: Boolean = false; private set

    // 拖曳
    private var dragDx = 0; private var dragDy = 0
    private var targetDragDx = 0f; private var targetDragDy = 0f

    // 按鈕
    private lateinit var btnPlay: ImageButton
    private lateinit var btnStop: ImageButton
    private lateinit var btnRecord: ImageButton
    private lateinit var btnAdd: ImageButton
    private lateinit var btnClear: ImageButton
    private lateinit var btnInspect: ImageButton
    private lateinit var btnReturnApp: ImageButton
    private lateinit var btnClose: ImageButton
    private lateinit var tvCount: android.widget.TextView
    private var rootView: View? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            configIntervalMs = it.getLongExtra("intervalMs", 500L)
            configLoopCount = it.getIntExtra("loopCount", 1)
            configLoopIntervalMs = it.getLongExtra("loopIntervalMs", 0L)
            configRandomOffset = it.getIntExtra("randomOffset", 0)
            configAntiDetection = it.getBooleanExtra("antiDetection", false)
        }
        applyConfig()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, createNotification(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, createNotification())
        }
        showPanel()
        return START_REDELIVER_INTENT
    }

    override fun onBind(intent: Intent?) = null

    // ================================================================
    //  懸浮面板
    // ================================================================

    private fun showPanel() {
        if (isShowing) return

        val inflater = getSystemService(LAYOUT_INFLATER_SERVICE) as LayoutInflater
        floatingView = inflater.inflate(R.layout.floating_control, null)
        val v = floatingView!!

        floatingParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.START or Gravity.TOP; x = 0; y = 250 }

        rootView = v
        bindButtons(v)
        setupListeners()
        updatePanelAppearance()
        v.setOnTouchListener { _, e -> handleDrag(e); false }
        windowManager!!.addView(v, floatingParams!!)
        isShowing = true
    }

    private fun bindButtons(v: View) {
        btnPlay = v.findViewById(R.id.btnPlay)
        btnStop = v.findViewById(R.id.btnStop)
        btnRecord = v.findViewById(R.id.btnRecord)
        btnAdd = v.findViewById(R.id.btnAddClick)
        btnClear = v.findViewById(R.id.btnClear)
        btnInspect = v.findViewById(R.id.btnInspect)
        btnReturnApp = v.findViewById(R.id.btnReturnApp)
        btnClose = v.findViewById(R.id.btnClose)
        tvCount = v.findViewById(R.id.tvCount)
    }

    private fun setupListeners() {
        btnPlay.setOnClickListener { executeScript() }
        btnStop.setOnClickListener { stopExecution() }
        btnRecord.setOnClickListener { toggleRecording() }
        btnAdd.setOnClickListener { onAddClick() }
        btnAdd.setOnLongClickListener { onAddLongClick(); true }
        btnClear.setOnClickListener { clearActions() }
        btnInspect.setOnClickListener { showScreenInspectorDialog() }
        btnReturnApp.setOnClickListener { returnToMainApp() }
        btnClose.setOnClickListener { stopRecording(); stopSelf() }
    }

    private var inspectorOverlayView: View? = null

    private fun showScreenInspectorDialog() {
        vibrate(50)
        val service = ClickAccessibilityServiceManager.instance
        if (service == null) {
            android.widget.Toast.makeText(this, "⚠️ 無障礙服務未連線，無法讀取畫面節點", android.widget.Toast.LENGTH_SHORT).show()
            return
        }

        dismissScreenInspector()

        val inflater = getSystemService(LAYOUT_INFLATER_SERVICE) as LayoutInflater
        val dialogView = inflater.inflate(R.layout.dialog_screen_inspector, null)
        inspectorOverlayView = dialogView

        val rv = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvScannedElements)
        val tvEmpty = dialogView.findViewById<android.widget.TextView>(R.id.tvEmptyScan)
        val tvSubtitle = dialogView.findViewById<android.widget.TextView>(R.id.tvInspectorSubtitle)
        val tvTargetBadge = dialogView.findViewById<android.widget.TextView>(R.id.tvTargetAppBadge)
        val btnCloseInspector = dialogView.findViewById<android.widget.Button>(R.id.btnCloseInspector)
        val btnCloseHeader = dialogView.findViewById<android.widget.Button>(R.id.btnCloseInspectorHeader)

        tvSubtitle.text = "⏳ 正在分析與掃描畫面元素中，請稍候..."
        tvTargetBadge.text = "🎯 正在檢測目標 App..."
        tvEmpty.visibility = View.VISIBLE
        tvEmpty.text = "⏳ 正在掃描畫面元素中..."
        rv.visibility = View.GONE

        val closeListener = View.OnClickListener { dismissScreenInspector() }
        btnCloseInspector?.setOnClickListener(closeListener)
        btnCloseHeader?.setOnClickListener(closeListener)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            windowManager?.addView(dialogView, params)
        } catch (e: Exception) {
            e.printStackTrace()
            android.widget.Toast.makeText(this, "無法顯示畫面分析視窗: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            return
        }

        // 🌟 在背景執行緒異步掃描，防止凍結 UI 或主執行緒當機
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val targetAppPkg = try { service.getCurrentForegroundAppPackage() } catch (_: Exception) { "" }
            if (targetAppPkg.isNotBlank()) {
                service.lockedTargetPackageName = targetAppPkg
            }

            val scannedElements = try {
                service.scanCurrentScreenElements(targetAppPkg.ifBlank { null })
            } catch (_: Exception) {
                emptyList()
            }

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (inspectorOverlayView != dialogView) return@withContext

                if (targetAppPkg.isNotBlank()) {
                    tvTargetBadge.text = "🎯 已精確鎖定目標 App: $targetAppPkg"
                } else {
                    tvTargetBadge.text = "🌐 掃描範圍: 全畫面所有 App"
                }

                tvSubtitle.text = "共掃描到 ${scannedElements.size} 個元素！點擊複製即可填入條件判斷。"

                if (scannedElements.isEmpty()) {
                    tvEmpty.visibility = View.VISIBLE
                    tvEmpty.text = "⚠️ 未能在當前畫面掃描到可讀取的文字或 ID 節點"
                    rv.visibility = View.GONE
                } else {
                    tvEmpty.visibility = View.GONE
                    rv.visibility = View.VISIBLE
                    rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@FloatingControlService)
                    rv.adapter = com.clickassistant.ui.ScannedElementAdapter(scannedElements)
                }
            }
        }
    }

    private fun dismissScreenInspector() {
        inspectorOverlayView?.let { v ->
            try {
                windowManager?.removeView(v)
            } catch (_: Exception) {}
            inspectorOverlayView = null
        }
    }

    private fun returnToMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        startActivity(intent)
    }

    private fun handleDrag(e: MotionEvent) {
        val p = floatingParams ?: return
        when (e.action) {
            MotionEvent.ACTION_DOWN -> { dragDx = p.x - e.rawX.toInt(); dragDy = p.y - e.rawY.toInt() }
            MotionEvent.ACTION_MOVE -> {
                p.x = (e.rawX + dragDx).toInt(); p.y = (e.rawY + dragDy).toInt()
                try { windowManager!!.updateViewLayout(floatingView, p) } catch (_: Exception) {}
            }
        }
    }

    /** 更新面板上的動作計數 */
    private fun updateCountDisplay() {
        tvCount.text = currentActions.size.toString()
    }

    /** 按 ⊕ 時閃面板作為回饋 → 閃 3 次 + 震動 */
    private fun flashAddButton() {
        // 震動
        vibrate(50)
        // 閃 3 次
        for (i in 0 until 3) {
            rootView?.postDelayed({
                rootView?.background = GradientDrawable().apply {
                    setColor(Color.argb(255, 255, 235, 59)) // 黃色
                    cornerRadius = 16f
                }
            }, i * 150L)
            rootView?.postDelayed({
                updatePanelAppearance()
            }, i * 150L + 80)
        }
    }

    /** 震動回饋 */
    private fun vibrate(duration: Long = 50) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE)?.let {
                    (it as android.os.VibratorManager).defaultVibrator
                }
            } else {
                @Suppress("DEPRECATION")
                getSystemService(android.content.Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            }
            vibrator?.vibrate(android.os.VibrationEffect.createOneShot(duration, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    private fun updatePanelAppearance() {
        val isPlaying = getClickService()?.isPlaying == true

        when {
            isRecording -> {
                rootView?.background = GradientDrawable().apply {
                    setColor(Color.argb(200, 180, 40, 40))
                    setStroke(2, Color.argb(180, 255, 200, 100))
                    cornerRadius = 16f
                }
                btnRecord.visibility = View.VISIBLE
                btnRecord.setImageResource(android.R.drawable.ic_media_pause)

                btnPlay.visibility = View.GONE
                btnStop.visibility = View.GONE
                btnAdd.visibility = View.GONE
                btnClear.visibility = View.GONE
                btnInspect.visibility = View.GONE
                btnReturnApp.visibility = View.GONE
                btnClose.visibility = View.GONE
            }
            isPlaying -> {
                rootView?.background = GradientDrawable().apply {
                    setColor(Color.argb(200, 40, 140, 40))
                    setStroke(2, Color.argb(180, 100, 255, 100))
                    cornerRadius = 16f
                }
                btnStop.visibility = View.VISIBLE

                btnPlay.visibility = View.GONE
                btnRecord.visibility = View.GONE
                btnRecord.setImageResource(android.R.drawable.ic_menu_camera)
                btnAdd.visibility = View.GONE
                btnClear.visibility = View.GONE
                btnInspect.visibility = View.GONE
                btnReturnApp.visibility = View.GONE
                btnClose.visibility = View.GONE
            }
            else -> {
                rootView?.background = GradientDrawable().apply {
                    setColor(Color.argb(200, 51, 51, 51))
                    cornerRadius = 16f
                }
                btnPlay.visibility = View.VISIBLE
                btnRecord.visibility = View.VISIBLE
                btnRecord.setImageResource(android.R.drawable.ic_menu_camera)
                btnAdd.visibility = View.VISIBLE
                btnClear.visibility = View.VISIBLE
                btnInspect.visibility = View.VISIBLE
                btnReturnApp.visibility = View.VISIBLE
                btnClose.visibility = View.VISIBLE

                btnStop.visibility = View.GONE
            }
        }
    }

    // ================================================================
    //  錄製：智慧全螢幕手勢即時捕捉 ➔ 自動重播傳遞 ➔ 自動記錄
    // ================================================================

    private var smartCaptureView: View? = null
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var touchStartTime = 0L

    private fun getScreenDimensions(): Pair<Int, Int> {
        val service = getClickService()
        if (service != null) {
            val p = service.getScreenSize()
            return Pair(p.x.toInt(), p.y.toInt())
        }
        val dm = resources.displayMetrics
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    private fun toggleRecording() {
        if (!isRecording) {
            val service = getClickService()
            if (service == null) {
                android.widget.Toast.makeText(this, "⚠️ 無障礙服務未連線，請先前往主畫面啟用無障礙服務", android.widget.Toast.LENGTH_LONG).show()
                return
            }
            isRecording = true
            isRecordingDrag = false
            currentActions.clear()

            // 🌟 錄製時自動將迴圈次數改成 1，方便播放驗證
            configLoopCount = 1
            loopCount = 1
            MainActivity.instance?.updateLoopCountUI(1)

            // 🌟 記錄螢幕寬高解析度
            val (screenW, screenH) = getScreenDimensions()
            recordedScreenInfo = "錄製螢幕解析度: ${screenW}x${screenH}"

            lastRecordedTime = System.currentTimeMillis()
            showSmartCaptureOverlay()
            updatePanelAppearance()
            updateCountDisplay()
            MainActivity.instance?.refreshActionList()
            android.widget.Toast.makeText(this, "🔴 智慧錄製已開啟 (螢幕: ${screenW}x${screenH}，迴圈次數自動設為 1)！", android.widget.Toast.LENGTH_LONG).show()
        } else {
            isRecording = false
            hideSmartCaptureOverlay()
            updatePanelAppearance()
            updateCountDisplay()
            android.widget.Toast.makeText(this, "✅ 智慧錄製已結束！共完成 ${currentActions.size} 個動作", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopRecording() {
        if (isRecording) {
            isRecording = false
            hideSmartCaptureOverlay()
            updatePanelAppearance()
        }
    }

    private fun isPointOnView(v: View?, x: Float, y: Float): Boolean {
        if (v == null || v.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val left = loc[0].toFloat()
        val top = loc[1].toFloat()
        val right = left + v.width.toFloat()
        val bottom = top + v.height.toFloat()
        return x >= left && x <= right && y >= top && y <= bottom
    }

    private fun bringFloatingViewToFront() {
        val v = floatingView ?: return
        val p = floatingParams ?: return
        val wm = windowManager ?: return
        try {
            wm.removeView(v)
            wm.addView(v, p)
        } catch (_: Exception) {}
    }

    private fun showSmartCaptureOverlay() {
        if (smartCaptureView != null) return
        val wm = windowManager ?: return

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.FILL
        }

        val view = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        view.setOnTouchListener { _, e ->
            if (!isRecording || isProcessingTouch) return@setOnTouchListener false

            // 關鍵修復 1：若點擊點在懸浮控制欄或浮標上，不進行錄製攔截，讓控制欄按鈕能正常接收點擊（解決無法結束錄製的問題）
            if (isPointOnView(floatingView, e.rawX, e.rawY) || isPointOnView(dotView, e.rawX, e.rawY)) {
                return@setOnTouchListener false
            }

            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartX = e.rawX
                    touchStartY = e.rawY
                    touchStartTime = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    isProcessingTouch = true
                    val touchEndTime = System.currentTimeMillis()
                    val touchEndX = e.rawX
                    val touchEndY = e.rawY
                    val duration = kotlin.math.max(touchEndTime - touchStartTime, 100L)
                    val dx = touchEndX - touchStartX
                    val dy = touchEndY - touchStartY
                    val dist = kotlin.math.sqrt(dx * dx + dy * dy)

                    // 🌟 關鍵修復：依據使用者實際操作時間，將自上一個動作結束後到本次點擊開始的操作間隔時間 (Elapsed Wait Time)，精準寫入【上一個動作】的 delayAfter！
                    if (currentActions.isNotEmpty()) {
                        val lastIdx = currentActions.size - 1
                        val lastAction = currentActions[lastIdx]
                        val diff = kotlin.math.max(touchStartTime - lastRecordedTime, 100L)
                        currentActions[lastIdx] = lastAction.copy(delayAfter = diff)
                    }

                    // 記錄本次動作結束時間，作為下一個動作計算間隔的基準點
                    lastRecordedTime = touchEndTime

                    val (screenW, screenH) = getScreenDimensions()
                    val isClick = dist < 25f
                    if (isClick) {
                        val action = ScriptAction(
                            type = ScriptAction.ActionType.CLICK,
                            screenWidth = screenW,
                            screenHeight = screenH,
                            x1 = touchStartX,
                            y1 = touchStartY,
                            x1Expr = touchStartX.toInt().toString(),
                            y1Expr = touchStartY.toInt().toString(),
                            delayAfter = 500L, // 預設 500ms（後續若錄製下一個動作，會自動更新為真實操作間隔時間）
                            remark = "智慧錄製點擊 #${currentActions.size + 1} (${screenW}x${screenH})"
                        )
                        currentActions.add(action)
                        vibrate(40)
                    } else {
                        val action = ScriptAction(
                            type = ScriptAction.ActionType.SWIPE,
                            screenWidth = screenW,
                            screenHeight = screenH,
                            x1 = touchStartX,
                            y1 = touchStartY,
                            x2 = touchEndX,
                            y2 = touchEndY,
                            x1Expr = touchStartX.toInt().toString(),
                            y1Expr = touchStartY.toInt().toString(),
                            x2Expr = touchEndX.toInt().toString(),
                            y2Expr = touchEndY.toInt().toString(),
                            duration = duration,
                            delayAfter = 500L, // 預設 500ms（後續若錄製下一個動作，會自動更新為真實操作間隔時間）
                            remark = "智慧錄製滑動 #${currentActions.size + 1} (${screenW}x${screenH})"
                        )
                        currentActions.add(action)
                        vibrate(60)
                    }

                    updateCountDisplay()
                    MainActivity.instance?.refreshActionList()

                    // 🌟 關鍵修復：手勢重播前將全螢幕錄製捕捉層從 WindowManager 完全移除 (removeView)，消除所有遮擋視窗，確保手勢 100% 傳遞至底層遊戲/App
                    val currentView = smartCaptureView
                    if (currentView != null) {
                        try { wm.removeView(currentView) } catch (_: Exception) {}
                        smartCaptureView = null
                    }

                    var hasDone = false
                    val onDone = {
                        if (!hasDone) {
                            hasDone = true
                            mainHandler.post {
                                // 手勢執行完成後：播放波紋動畫視覺回饋，並重新掛載錄製捕捉層
                                if (isClick) {
                                    showTouchRipple(touchStartX, touchStartY)
                                } else {
                                    showTouchRipple(touchStartX, touchStartY, isSwipe = true, endX = touchEndX, endY = touchEndY)
                                }
                                if (isRecording) {
                                    showSmartCaptureOverlay()
                                }
                                isProcessingTouch = false
                            }
                        }
                    }

                    // 延遲 40ms 確保 WMS 完成視窗移除 (removeView) IPC 狀態更新
                    mainHandler.postDelayed({
                        val service = getClickService()
                        if (service != null) {
                            if (isClick) {
                                service.performClickGesturePublic(touchStartX, touchStartY) { onDone() }
                            } else {
                                service.performSwipeGesturePublic(touchStartX, touchStartY, touchEndX, touchEndY, duration) { onDone() }
                            }
                        } else {
                            onDone()
                        }
                    }, 40L)

                    // 安全保底：若系統未回覆 callback，最大 400ms 後強制復原捕捉層狀態
                    mainHandler.postDelayed({
                        onDone()
                    }, 400L + duration)

                    true
                }
                else -> true
            }
        }

        try {
            wm.addView(view, lp)
            smartCaptureView = view
            bringFloatingViewToFront()
        } catch (_: Exception) {}
    }

    private fun hideSmartCaptureOverlay() {
        smartCaptureView?.let { v ->
            try { windowManager?.removeView(v) } catch (_: Exception) {}
            smartCaptureView = null
        }
    }

    /**
     * 錄製點擊/滑動時在螢幕上顯示短暫視覺波紋反饋動畫 (Visual Ripple Indicator)
     */
    private fun showTouchRipple(startX: Float, startY: Float, isSwipe: Boolean = false, endX: Float = 0f, endY: Float = 0f) {
        val wm = windowManager ?: return

        val rippleSize = dpToPx(56)
        val container = android.widget.FrameLayout(this)

        val circleView = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isSwipe) Color.argb(160, 255, 152, 0) else Color.argb(180, 76, 175, 80))
                setStroke(dpToPx(3), Color.WHITE)
            }
        }
        val layoutParams = android.widget.FrameLayout.LayoutParams(rippleSize, rippleSize).apply {
            gravity = Gravity.CENTER
        }
        container.addView(circleView, layoutParams)

        val lp = WindowManager.LayoutParams(
            rippleSize, rippleSize,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (startX - rippleSize / 2f).toInt()
            y = (startY - rippleSize / 2f).toInt()
        }

        try {
            wm.addView(container, lp)

            circleView.scaleX = 0.4f
            circleView.scaleY = 0.4f
            circleView.alpha = 1.0f

            circleView.animate()
                .scaleX(1.4f)
                .scaleY(1.4f)
                .alpha(0.0f)
                .setDuration(350L)
                .withEndAction {
                    try { wm.removeView(container) } catch (_: Exception) {}
                }
                .start()

            if (isSwipe) {
                showTouchRipple(endX, endY, isSwipe = false)
            }
        } catch (_: Exception) {}
    }

    // ================================================================
    //  錄製浮標 — 可獨立拖曳，點擊記錄位置，不擋底層觸控
    // ================================================================

    private fun showRecordingDot() {
        if (dotView != null) return
        val wm = windowManager ?: return
        val size = dpToPx(28)
        val dot = android.widget.TextView(this).apply {
            text = "\u2295" // ⊕ 符號
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(180, 220, 50, 50))
                setStroke(dpToPx(2), Color.WHITE)
            }
        }
        dot.setOnTouchListener { _, e -> handleTargetTouch(e) }
        val lp = WindowManager.LayoutParams(
            size, size,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = dpToPx(200); lp.y = dpToPx(400)
        try { wm.addView(dot, lp); dotView = dot } catch (_: Exception) {}
    }

    private fun handleTargetTouch(e: MotionEvent): Boolean {
        val dot = dotView ?: return false
        val wm = windowManager ?: return false
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                targetDragDx = e.rawX
                targetDragDy = e.rawY
                dot.setTag(R.id.btnPlay, Pair(e.rawX, e.rawY))
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val lp = dot.layoutParams as? WindowManager.LayoutParams ?: return false
                lp.x += (e.rawX - targetDragDx).toInt()
                lp.y += (e.rawY - targetDragDy).toInt()
                targetDragDx = e.rawX
                targetDragDy = e.rawY
                try { wm.updateViewLayout(dot, lp) } catch (_: Exception) {}
                return true
            }
            MotionEvent.ACTION_UP -> {
                // 滑動錄製中不記錄點擊（⊕ 按鈕負責完成滑動）
                if (isRecordingDrag) { dot.setTag(R.id.btnPlay, null); return true }
                val down = dot.getTag(R.id.btnPlay) as? Pair<*, *> ?: return true
                dot.setTag(R.id.btnPlay, null)
                val dx = Math.abs(e.rawX - (down.first as Float))
                val dy = Math.abs(e.rawY - (down.second as Float))
                if (dx < 8f && dy < 8f) {
                    recordClickAt(e.rawX.toInt(), e.rawY.toInt())
                }
                return true
            }
        }
        return false
    }

    private fun recordClickAt(cx: Int, cy: Int) {
        val now = System.currentTimeMillis()
        if (currentActions.isNotEmpty()) {
            val diff = now - lastRecordedTime
            if (diff > 50) {
                val last = currentActions.last()
                currentActions[currentActions.size - 1] = last.copy(delayAfter = diff)
            }
        }
        val (screenW, screenH) = getScreenDimensions()
        currentActions.add(ScriptAction(
            type = ScriptAction.ActionType.CLICK,
            screenWidth = screenW,
            screenHeight = screenH,
            x1 = cx.toFloat(), y1 = cy.toFloat(),
            x1Expr = cx.toString(),
            y1Expr = cy.toString(),
            delayAfter = 0L,
            remark = "錄製點擊 #${currentActions.size + 1} (${screenW}x${screenH})"
        ))
        lastRecordedTime = now
        vibrate(30)
        showTouchRipple(cx.toFloat(), cy.toFloat())
        getClickService()?.performClickGesturePublic(cx.toFloat(), cy.toFloat())
        updateCountDisplay()
        MainActivity.instance?.refreshActionList()
        // 短暫閃爍浮標
        dotView?.let { dot ->
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(180, 76, 175, 80))
                setStroke(dpToPx(2), Color.WHITE)
            }
            dot.postDelayed({
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(180, 220, 50, 50))
                    setStroke(dpToPx(2), Color.WHITE)
                }
            }, 200)
        }
    }

    fun hideRecordingDotPublic() {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            hideRecordingDot()
        }
    }

    private fun hideRecordingDot() {
        dotView?.let {
            try { windowManager?.removeView(it) } catch (_: Exception) {}
            dotView = null
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    /**
     * ⊕ 短按：
     * - 一般模式：螢幕中心加點
     * - 錄製模式中且有擱置拖曳起點 → 記錄為拖曳終點，建立 SWIPE 動作
     * - 錄製模式中一般狀態 → 記錄浮標位置為 CLICK
     */
    private fun onAddClick() {
        if (isRecordingDrag) {
            // 拖曳終點：建立 SWIPE 動作
            val (ex, ey) = getTargetCenter()
            if (currentActions.isNotEmpty()) {
                val diff = System.currentTimeMillis() - lastRecordedTime
                if (diff > 50) {
                    val last = currentActions.last()
                    currentActions[currentActions.size - 1] = last.copy(delayAfter = diff)
                }
            }
            val (screenW, screenH) = getScreenDimensions()
            currentActions.add(ScriptAction(
                type = ScriptAction.ActionType.SWIPE,
                screenWidth = screenW,
                screenHeight = screenH,
                x1 = pendingDragX, y1 = pendingDragY,
                x2 = ex, y2 = ey,
                x1Expr = pendingDragX.toInt().toString(),
                y1Expr = pendingDragY.toInt().toString(),
                x2Expr = ex.toInt().toString(),
                y2Expr = ey.toInt().toString(),
                duration = 200L, delayAfter = 0L,
                remark = "錄製滑動 #${currentActions.size + 1} (${screenW}x${screenH})"
            ))
            isRecordingDrag = false
            lastRecordedTime = System.currentTimeMillis()
            flashPanel(Color.argb(200, 76, 175, 80))
            updatePanelAppearance()
            updateCountDisplay()
            MainActivity.instance?.refreshActionList()
            return
        }

        if (isRecording) {
            val (cx, cy) = getTargetCenter()
            val now = System.currentTimeMillis()
            if (currentActions.isNotEmpty()) {
                val diff = now - lastRecordedTime
                if (diff > 50) {
                    val last = currentActions.last()
                    currentActions[currentActions.size - 1] = last.copy(delayAfter = diff)
                }
            }
            val (screenW, screenH) = getScreenDimensions()
            currentActions.add(ScriptAction(
                type = ScriptAction.ActionType.CLICK,
                screenWidth = screenW,
                screenHeight = screenH,
                x1 = cx, y1 = cy,
                x1Expr = cx.toInt().toString(),
                y1Expr = cy.toInt().toString(),
                delayAfter = 0L,
                remark = "錄製點擊 #${currentActions.size + 1} (${screenW}x${screenH})"
            ))
            lastRecordedTime = now
            flashAddButton()
            updateCountDisplay()
            MainActivity.instance?.refreshActionList()
        } else {
            val service = getClickService()
            val ss = service?.getScreenSize()
            val x = ss?.x?.div(2) ?: 540f
            val y = ss?.y?.div(2) ?: 960f
            val (screenW, screenH) = getScreenDimensions()
            currentActions.add(ScriptAction(
                type = ScriptAction.ActionType.CLICK,
                screenWidth = screenW,
                screenHeight = screenH,
                x1 = x, y1 = y,
                x1Expr = x.toInt().toString(),
                y1Expr = y.toInt().toString(),
                delayAfter = 0L,
                remark = "手動新增點擊 #${currentActions.size + 1} (${screenW}x${screenH})"
            ))
            flashAddButton()
            updateCountDisplay()
            MainActivity.instance?.refreshActionList()
        }
    }

    /**
     * ⊕ 長按：錄製模式中開始記錄拖曳起點（以浮標位置為起點）
     */
    private fun onAddLongClick() {
        if (!isRecording) {
            flashPanel(Color.argb(200, 255, 152, 0)) // 橙 = 先按 ● 進入錄製模式
            return
        }
        val (cx, cy) = getTargetCenter()
        pendingDragX = cx; pendingDragY = cy
        isRecordingDrag = true
        // 面板變藍紫色表示拖曳模式
        rootView?.background = GradientDrawable().apply {
            setColor(Color.argb(200, 156, 39, 176)); cornerRadius = 16f
        }
        tvCount.text = "↕"
    }

    /** 取得浮標中心座標（螢幕絕對像素） */
    private fun getTargetCenter(): Pair<Float, Float> {
        val dot = dotView
        if (dot != null) {
            val loc = IntArray(2)
            dot.getLocationOnScreen(loc)
            val half = dpToPx(14)
            return Pair((loc[0] + half).toFloat(), (loc[1] + half).toFloat())
        }
        // 備用：用工具列位置
        val p = floatingParams
        return if (p != null) Pair(p.x + 28f, p.y + 28f) else Pair(540f, 960f)
    }

    // ================================================================
    //  播放
    // ================================================================

    private fun executeScript() {
        if (currentActions.isEmpty()) {
            flashPanel(android.graphics.Color.argb(200, 255, 152, 0))
            return
        }
        val service = checkOrReconnectAccessibilityService()
        if (service == null) {
            flashPanel(android.graphics.Color.argb(200, 200, 0, 0))
            return
        }
        applyConfig() // 同步最新設定（可能由載入腳本更新過）
        val total = currentActions.size
        service.onProgress = { step, steps, loop, maxLoops ->
            val loopStr = if (maxLoops == Int.MAX_VALUE) "∞" else maxLoops.toString()
            tvCount.text = "$step/$steps · L$loop/$loopStr"
        }
        service.onFinished = {
            mainHandler.post {
                tvCount.text = total.toString()
                service.onProgress = null
                service.onFinished = null
                updatePanelAppearance()
            }
        }
        service.playActions(currentActions.toList(), intervalMs, loopCount, loopIntervalMs, randomOffset, antiDetection)
        updatePanelAppearance()
    }

    private fun isAccessibilityPermissionEnabled(): Boolean {
        val enabledServices = android.provider.Settings.Secure.getString(
            contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""
        return enabledServices.contains(packageName)
    }

    private fun checkOrReconnectAccessibilityService(): ClickAccessibilityService? {
        val service = ClickAccessibilityServiceManager.instance
        if (service != null) return service

        // 🌟 無障礙服務斷線自動檢測與引導修復
        if (isAccessibilityPermissionEnabled()) {
            android.widget.Toast.makeText(
                this,
                "⏳ 正在嘗試連結無障礙服務，請稍候...",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            MainActivity.instance?.updateServiceStatusPublic()
        } else {
            android.widget.Toast.makeText(
                this,
                "❌ 無障礙服務已被系統關閉！請開啟權限",
                android.widget.Toast.LENGTH_LONG
            ).show()

            val intent = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            try { startActivity(intent) } catch (_: Exception) {}
        }
        return null
    }

    private fun stopExecution() {
        getClickService()?.let {
            it.stopPlayback()
            it.onProgress = null
            it.onFinished = null
        }
        updateCountDisplay()
        updatePanelAppearance()
    }

    private fun clearActions() {
        currentActions.clear(); isRecordingDrag = false; stopExecution()
        updateCountDisplay()
        MainActivity.instance?.refreshActionList()
    }

    /** 閃爍面板背景 */
    private fun flashPanel(color: Int) {
        rootView?.background = GradientDrawable().apply {
            setColor(color); cornerRadius = 16f
        }
        rootView?.postDelayed({ updatePanelAppearance() }, 300)
    }

    private fun getClickService() = ClickAccessibilityServiceManager.instance

    fun captureScreenBitmap(): android.graphics.Bitmap? = null

    // ================================================================
    //  生命週期
    // ================================================================

    override fun onDestroy() {
        dismissScreenInspector()
        hideRecordingDot()
        floatingView?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        floatingView = null; isShowing = false
        getClickService()?.stopPlayback()
        instance = null
        super.onDestroy()
    }

    // ---- 通知 ----

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "點擊助手控制欄", NotificationManager.IMPORTANCE_LOW)
            ch.description = "維持懸浮控制欄執行"
            (getSystemService(NotificationManager::class.java)).createNotificationChannel(ch)
        }
    }

    private fun createNotification(): Notification {
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
                else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setContentTitle("點擊助手").setContentText("懸浮控制欄執行中")
            .setSmallIcon(android.R.drawable.ic_menu_manage).setOngoing(true).build()
    }

    fun refreshUI() {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            applyConfig()
            updateCountDisplay()
            updatePanelAppearance()
        }
    }

    companion object {
        private const val CHANNEL_ID = "floating_control_channel"
        private const val NOTIFICATION_ID = 1001
        @JvmStatic val currentActions: MutableList<ScriptAction> = mutableListOf()
        @JvmStatic var configIntervalMs: Long = 500L
        @JvmStatic var configLoopCount: Int = 1
        @JvmStatic var configLoopIntervalMs: Long = 0L
        @JvmStatic var configRandomOffset: Int = 0
        @JvmStatic var configAntiDetection: Boolean = false
        @JvmStatic var recordedScreenInfo: String = ""
        @Volatile var instance: FloatingControlService? = null
    }

    fun applyConfig() {
        intervalMs = configIntervalMs
        loopCount = configLoopCount
        loopIntervalMs = configLoopIntervalMs
        randomOffset = configRandomOffset
        antiDetection = configAntiDetection
    }
}

object ClickAccessibilityServiceManager {
    var instance: ClickAccessibilityService? = null
}
