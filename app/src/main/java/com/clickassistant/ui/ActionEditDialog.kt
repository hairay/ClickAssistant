package com.clickassistant.ui

import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.clickassistant.R
import com.clickassistant.model.ConditionMatchMode
import com.clickassistant.model.MatchResultAction
import com.clickassistant.model.RunCondition
import com.clickassistant.model.ScriptAction
import com.clickassistant.util.MathExpressionEvaluator

/**
 * 動作編輯對話框 — 新增與編輯共用的實作
 * （原先 editAction() / addNewAction() 各自重複約 350 行，統一抽出至此）
 */
object ActionEditDialog {

    /**
     * 顯示動作編輯對話框
     *
     * @param activity 宿主 MainActivity
     * @param existing 要編輯的既有動作；null 表示新增模式
     * @param actionIndex 動作在清單中的位置（用於標題與自動備註編號，0-based）
     * @param onPickCoordinates 座標選取器（由 MainActivity 提供）：(currentX, currentY, isColorPick, onPicked)
     * @param onCaptureTemplate 模板圖截取器（由 MainActivity 提供）：(currentX, currentY, sizePx, onCaptured(base64?))
     * @param onSaved 驗證通過後的回調，回傳建立好的 ScriptAction
     */
    fun show(
        activity: MainActivity,
        existing: ScriptAction?,
        actionIndex: Int,
        onPickCoordinates: (Float?, Float?, Boolean, (Float, Float, String?) -> Unit) -> Unit,
        onCaptureTemplate: (Float?, Float?, Int, (String?) -> Unit) -> Unit,
        onSaved: (ScriptAction) -> Unit
    ) {
        val dialogView = activity.layoutInflater.inflate(R.layout.dialog_edit_action, null)

        val rgActionType = dialogView.findViewById<RadioGroup>(R.id.rgActionType)
        val rbClick = dialogView.findViewById<RadioButton>(R.id.rbClick)
        val rbSwipe = dialogView.findViewById<RadioButton>(R.id.rbSwipe)
        val rbWait = dialogView.findViewById<RadioButton>(R.id.rbWait)

        val layoutStartPoint = dialogView.findViewById<View>(R.id.layoutStartPoint)
        val layoutEndPoint = dialogView.findViewById<View>(R.id.layoutEndPoint)
        val layoutDuration = dialogView.findViewById<View>(R.id.layoutDuration)
        val tvDurationLabel = dialogView.findViewById<TextView>(R.id.tvDurationLabel)

        val etX1 = dialogView.findViewById<EditText>(R.id.etX1)
        val etY1 = dialogView.findViewById<EditText>(R.id.etY1)
        val etX2 = dialogView.findViewById<EditText>(R.id.etX2)
        val etY2 = dialogView.findViewById<EditText>(R.id.etY2)
        val etDuration = dialogView.findViewById<EditText>(R.id.etDuration)
        val etDelayAfter = dialogView.findViewById<EditText>(R.id.etDelayAfter)
        val etRemark = dialogView.findViewById<EditText>(R.id.etRemark)

        val rgRunCondition = dialogView.findViewById<RadioGroup>(R.id.rgRunCondition)
        val rbRunEvery = dialogView.findViewById<RadioButton>(R.id.rbRunEvery)
        val rbRunFirst = dialogView.findViewById<RadioButton>(R.id.rbRunFirst)
        val rbRunLast = dialogView.findViewById<RadioButton>(R.id.rbRunLast)
        val etRepeatCount = dialogView.findViewById<EditText>(R.id.etRepeatCount)

        val btnPickStart = dialogView.findViewById<Button>(R.id.btnPickStart)
        val btnPickEnd = dialogView.findViewById<Button>(R.id.btnPickEnd)

        val rbCondition = dialogView.findViewById<RadioButton>(R.id.rbCondition)
        val layoutConditionSettings = dialogView.findViewById<View>(R.id.layoutConditionSettings)
        val etTargetText = dialogView.findViewById<EditText>(R.id.etTargetText)
        val rgConditionMode = dialogView.findViewById<RadioGroup>(R.id.rgConditionMode)
        val rbModeText = dialogView.findViewById<RadioButton>(R.id.rbModeText)
        val rbModeColorMatch = dialogView.findViewById<RadioButton>(R.id.rbModeColorMatch)
        val rbModeColorNotMatch = dialogView.findViewById<RadioButton>(R.id.rbModeColorNotMatch)
        val rbModeViewId = dialogView.findViewById<RadioButton>(R.id.rbModeViewId)

        val layoutTextConditionSettings = dialogView.findViewById<View>(R.id.layoutTextConditionSettings)
        val layoutColorSettings = dialogView.findViewById<View>(R.id.layoutColorSettings)
        val btnPickColor = dialogView.findViewById<Button>(R.id.btnPickColor)
        val etTargetColor = dialogView.findViewById<EditText>(R.id.etTargetColor)
        val etColorTolerance = dialogView.findViewById<EditText>(R.id.etColorTolerance)

        val rbModeImageMatch = dialogView.findViewById<RadioButton>(R.id.rbModeImageMatch)
        val rbModeImageNotMatch = dialogView.findViewById<RadioButton>(R.id.rbModeImageNotMatch)
        val layoutImageSettings = dialogView.findViewById<View>(R.id.layoutImageSettings)
        val ivTemplatePreview = dialogView.findViewById<android.widget.ImageView>(R.id.ivTemplatePreview)
        val tvTemplateInfo = dialogView.findViewById<TextView>(R.id.tvTemplateInfo)
        val btnCaptureTemplate = dialogView.findViewById<Button>(R.id.btnCaptureTemplate)
        val rgTemplateSize = dialogView.findViewById<RadioGroup>(R.id.rgTemplateSize)
        val etImageThreshold = dialogView.findViewById<EditText>(R.id.etImageThreshold)

        // 目前持有的模板圖（Base64）；截取成功後更新
        var capturedTemplateBase64: String = existing?.templateImageBase64 ?: ""

        // 更新模板圖預覽與資訊
        fun updateTemplatePreview(base64: String) {
            if (base64.isBlank()) {
                ivTemplatePreview.setImageDrawable(null)
                tvTemplateInfo.text = "尚未截取模板圖"
                return
            }
            try {
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) {
                    ivTemplatePreview.setImageBitmap(bmp)
                    tvTemplateInfo.text = "模板圖 ${bmp.width}x${bmp.height}（已就緒）"
                }
            } catch (_: Exception) {
                tvTemplateInfo.text = "模板圖解析失敗，請重新截取"
            }
        }

        val rgOnMatchAction = dialogView.findViewById<RadioGroup>(R.id.rgOnMatchAction)
        val rbMatchClick = dialogView.findViewById<RadioButton>(R.id.rbMatchClick)
        val rbMatchGoto = dialogView.findViewById<RadioButton>(R.id.rbMatchGoto)
        val rbMatchStop = dialogView.findViewById<RadioButton>(R.id.rbMatchStop)
        val rbMatchContinue = dialogView.findViewById<RadioButton>(R.id.rbMatchContinue)
        val layoutMatchGoto = dialogView.findViewById<View>(R.id.layoutMatchGoto)
        val etMatchGotoStep = dialogView.findViewById<EditText>(R.id.etMatchGotoStep)

        val rgOnMissAction = dialogView.findViewById<RadioGroup>(R.id.rgOnMissAction)
        val rbMissContinue = dialogView.findViewById<RadioButton>(R.id.rbMissContinue)
        val rbMissGoto = dialogView.findViewById<RadioButton>(R.id.rbMissGoto)
        val rbMissStop = dialogView.findViewById<RadioButton>(R.id.rbMissStop)
        val layoutMissGoto = dialogView.findViewById<View>(R.id.layoutMissGoto)
        val etMissGotoStep = dialogView.findViewById<EditText>(R.id.etMissGotoStep)

        val btnTestCondition = dialogView.findViewById<Button>(R.id.btnTestCondition)
        val tvConditionTestResult = dialogView.findViewById<TextView>(R.id.tvConditionTestResult)

        // ---- 初始值：新增模式給預設值，編輯模式帶入既有動作 ----
        if (existing != null) {
            etDelayAfter.setText(existing.delayAfter.toString())
            etDuration.setText(existing.duration.toString())
            etX1.setText(existing.x1Expr)
            etY1.setText(existing.y1Expr)
            etX2.setText(existing.x2Expr)
            etY2.setText(existing.y2Expr)
            etRemark.setText(existing.remark)
            etRepeatCount.setText(existing.repeatCount.toString())
            etTargetText.setText(existing.targetText)
            etTargetColor.setText(existing.targetColor)
            etColorTolerance.setText(existing.colorTolerance.toString())
            etMatchGotoStep.setText(existing.onMatchGotoStep.toString())
            etMissGotoStep.setText(existing.onMissGotoStep.toString())

            // 🌟 修復：VIEW_ID_MATCH 需正確勾選 rbModeViewId，
            // 原先與 TEXT_CONTAINS 共用 rbModeText 會導致儲存後模式被靜默改寫
            when (existing.conditionMode) {
                ConditionMatchMode.TEXT_CONTAINS -> {
                    rbModeText.isChecked = true
                    layoutTextConditionSettings.visibility = View.VISIBLE
                    layoutColorSettings.visibility = View.GONE
                    layoutImageSettings.visibility = View.GONE
                }
                ConditionMatchMode.VIEW_ID_MATCH -> {
                    rbModeViewId.isChecked = true
                    layoutTextConditionSettings.visibility = View.VISIBLE
                    layoutColorSettings.visibility = View.GONE
                    layoutImageSettings.visibility = View.GONE
                }
                ConditionMatchMode.COLOR_MATCH -> {
                    rbModeColorMatch.isChecked = true
                    layoutTextConditionSettings.visibility = View.GONE
                    layoutColorSettings.visibility = View.VISIBLE
                    layoutImageSettings.visibility = View.GONE
                }
                ConditionMatchMode.COLOR_NOT_MATCH -> {
                    rbModeColorNotMatch.isChecked = true
                    layoutTextConditionSettings.visibility = View.GONE
                    layoutColorSettings.visibility = View.VISIBLE
                    layoutImageSettings.visibility = View.GONE
                }
                ConditionMatchMode.IMAGE_MATCH -> {
                    rbModeImageMatch.isChecked = true
                    layoutTextConditionSettings.visibility = View.GONE
                    layoutColorSettings.visibility = View.GONE
                    layoutImageSettings.visibility = View.VISIBLE
                }
                ConditionMatchMode.IMAGE_NOT_MATCH -> {
                    rbModeImageNotMatch.isChecked = true
                    layoutTextConditionSettings.visibility = View.GONE
                    layoutColorSettings.visibility = View.GONE
                    layoutImageSettings.visibility = View.VISIBLE
                }
            }
            etImageThreshold.setText(existing.imageMatchThreshold.toString())
            updateTemplatePreview(capturedTemplateBase64)

            when (existing.runCondition) {
                RunCondition.EVERY_RUN -> rbRunEvery.isChecked = true
                RunCondition.FIRST_RUN_ONLY -> rbRunFirst.isChecked = true
                RunCondition.LAST_RUN_ONLY -> rbRunLast.isChecked = true
            }

            when (existing.onMatchAction) {
                MatchResultAction.CLICK_MATCHED_TARGET -> rbMatchClick.isChecked = true
                MatchResultAction.GOTO_STEP -> {
                    rbMatchGoto.isChecked = true
                    layoutMatchGoto.visibility = View.VISIBLE
                }
                MatchResultAction.STOP_SCRIPT -> rbMatchStop.isChecked = true
                MatchResultAction.CONTINUE -> rbMatchContinue.isChecked = true
            }

            when (existing.onMissAction) {
                MatchResultAction.GOTO_STEP -> {
                    rbMissGoto.isChecked = true
                    layoutMissGoto.visibility = View.VISIBLE
                }
                MatchResultAction.STOP_SCRIPT -> rbMissStop.isChecked = true
                else -> rbMissContinue.isChecked = true
            }
        } else {
            etDelayAfter.setText("500")
            etDuration.setText("200")
            etX1.setText("540")
            etY1.setText("960")
            etX2.setText("540")
            etY2.setText("960")
            rbRunEvery.isChecked = true
            etRepeatCount.setText("1")
            rbMatchClick.isChecked = true
            rbMissContinue.isChecked = true
            etMatchGotoStep.setText("1")
            etMissGotoStep.setText("1")

            rbModeColorMatch.isChecked = true
            layoutTextConditionSettings.visibility = View.GONE
            layoutColorSettings.visibility = View.VISIBLE
        }

        rgConditionMode.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.rbModeColorMatch, R.id.rbModeColorNotMatch -> {
                    layoutTextConditionSettings.visibility = View.GONE
                    layoutColorSettings.visibility = View.VISIBLE
                    layoutImageSettings.visibility = View.GONE
                    layoutStartPoint.visibility = View.VISIBLE
                }
                R.id.rbModeImageMatch, R.id.rbModeImageNotMatch -> {
                    layoutTextConditionSettings.visibility = View.GONE
                    layoutColorSettings.visibility = View.GONE
                    layoutImageSettings.visibility = View.VISIBLE
                    layoutStartPoint.visibility = View.GONE
                }
                else -> {
                    layoutTextConditionSettings.visibility = View.VISIBLE
                    layoutColorSettings.visibility = View.GONE
                    layoutImageSettings.visibility = View.GONE
                    layoutStartPoint.visibility = View.GONE
                }
            }
        }

        rgOnMatchAction.setOnCheckedChangeListener { _, checkedId ->
            layoutMatchGoto.visibility = if (checkedId == R.id.rbMatchGoto) View.VISIBLE else View.GONE
        }
        rgOnMissAction.setOnCheckedChangeListener { _, checkedId ->
            layoutMissGoto.visibility = if (checkedId == R.id.rbMissGoto) View.VISIBLE else View.GONE
        }

        // 依動作類型調整欄位可見性
        fun updateFieldVisibility(type: ScriptAction.ActionType) {
            when (type) {
                ScriptAction.ActionType.CLICK -> {
                    layoutStartPoint.visibility = View.VISIBLE
                    layoutEndPoint.visibility = View.GONE
                    layoutDuration.visibility = View.GONE
                    layoutConditionSettings.visibility = View.GONE
                }
                ScriptAction.ActionType.SWIPE -> {
                    layoutStartPoint.visibility = View.VISIBLE
                    layoutEndPoint.visibility = View.VISIBLE
                    layoutDuration.visibility = View.VISIBLE
                    layoutConditionSettings.visibility = View.GONE
                    tvDurationLabel.text = "滑動時間 (毫秒)"
                }
                ScriptAction.ActionType.WAIT -> {
                    layoutStartPoint.visibility = View.GONE
                    layoutEndPoint.visibility = View.GONE
                    layoutDuration.visibility = View.VISIBLE
                    layoutConditionSettings.visibility = View.GONE
                    tvDurationLabel.text = "等待時間 (毫秒)"
                }
                ScriptAction.ActionType.CONDITION -> {
                    layoutEndPoint.visibility = View.GONE
                    layoutDuration.visibility = View.GONE
                    layoutConditionSettings.visibility = View.VISIBLE
                    btnTestCondition.visibility = View.VISIBLE
                    if (rgConditionMode.checkedRadioButtonId == R.id.rbModeColorMatch || rgConditionMode.checkedRadioButtonId == R.id.rbModeColorNotMatch) {
                        layoutStartPoint.visibility = View.VISIBLE
                    } else {
                        layoutStartPoint.visibility = View.GONE
                    }
                }
            }
            // 切換動作類型時，只有條件判斷顯示測試按鈕，並清空舊測試結果
            if (type != ScriptAction.ActionType.CONDITION) {
                btnTestCondition.visibility = View.GONE
                tvConditionTestResult.visibility = View.GONE
            }
        }

        when (existing?.type) {
            ScriptAction.ActionType.SWIPE -> {
                rbSwipe.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.SWIPE)
            }
            ScriptAction.ActionType.WAIT -> {
                rbWait.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.WAIT)
            }
            ScriptAction.ActionType.CONDITION -> {
                rbCondition.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.CONDITION)
            }
            else -> {
                rbClick.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.CLICK)
            }
        }

        rgActionType.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.rbClick -> updateFieldVisibility(ScriptAction.ActionType.CLICK)
                R.id.rbSwipe -> updateFieldVisibility(ScriptAction.ActionType.SWIPE)
                R.id.rbWait -> updateFieldVisibility(ScriptAction.ActionType.WAIT)
                R.id.rbCondition -> updateFieldVisibility(ScriptAction.ActionType.CONDITION)
            }
        }

        val isEditMode = (existing != null)
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (isEditMode) "編輯第 ${actionIndex + 1} 個動作" else "新增動作")
            .setView(dialogView)
            .setPositiveButton(if (isEditMode) "儲存" else "新增", null) // 於 onShow 中覆寫，避免驗證失敗時對話框被關閉
            .setNegativeButton("取消", null)

        val alertDialog = builder.create()

        // 收集目前對話框欄位並建立 ScriptAction（儲存與條件測試共用）
        fun collectAction(): ScriptAction {
            val selectedType = when (rgActionType.checkedRadioButtonId) {
                R.id.rbClick -> ScriptAction.ActionType.CLICK
                R.id.rbSwipe -> ScriptAction.ActionType.SWIPE
                R.id.rbWait -> ScriptAction.ActionType.WAIT
                R.id.rbCondition -> ScriptAction.ActionType.CONDITION
                else -> ScriptAction.ActionType.CLICK
            }

            val x1Expr = etX1.text.toString().trim().ifBlank { "0" }
            val y1Expr = etY1.text.toString().trim().ifBlank { "0" }
            val x2Expr = etX2.text.toString().trim().ifBlank { x1Expr }
            val y2Expr = etY2.text.toString().trim().ifBlank { y1Expr }

            val x1Val = MathExpressionEvaluator.eval(x1Expr, 1).toFloat()
            val y1Val = MathExpressionEvaluator.eval(y1Expr, 1).toFloat()
            val x2Val = MathExpressionEvaluator.eval(x2Expr, 1).toFloat()
            val y2Val = MathExpressionEvaluator.eval(y2Expr, 1).toFloat()

            val duration = etDuration.text.toString().toLongOrNull() ?: 0L
            val delayAfter = etDelayAfter.text.toString().toLongOrNull() ?: 0L
            val remark = etRemark.text.toString().trim()
            val selectedRunCondition = when (rgRunCondition.checkedRadioButtonId) {
                R.id.rbRunFirst -> RunCondition.FIRST_RUN_ONLY
                R.id.rbRunLast -> RunCondition.LAST_RUN_ONLY
                else -> RunCondition.EVERY_RUN
            }
            val repeatCount = etRepeatCount.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1

            val selectedCondMode = when (rgConditionMode.checkedRadioButtonId) {
                R.id.rbModeColorMatch -> ConditionMatchMode.COLOR_MATCH
                R.id.rbModeColorNotMatch -> ConditionMatchMode.COLOR_NOT_MATCH
                R.id.rbModeViewId -> ConditionMatchMode.VIEW_ID_MATCH
                R.id.rbModeImageMatch -> ConditionMatchMode.IMAGE_MATCH
                R.id.rbModeImageNotMatch -> ConditionMatchMode.IMAGE_NOT_MATCH
                else -> ConditionMatchMode.TEXT_CONTAINS
            }

            val onMatchAct = when (rgOnMatchAction.checkedRadioButtonId) {
                R.id.rbMatchGoto -> MatchResultAction.GOTO_STEP
                R.id.rbMatchStop -> MatchResultAction.STOP_SCRIPT
                R.id.rbMatchContinue -> MatchResultAction.CONTINUE
                else -> MatchResultAction.CLICK_MATCHED_TARGET
            }

            val onMissAct = when (rgOnMissAction.checkedRadioButtonId) {
                R.id.rbMissGoto -> MatchResultAction.GOTO_STEP
                R.id.rbMissStop -> MatchResultAction.STOP_SCRIPT
                else -> MatchResultAction.CONTINUE
            }

            val dm = activity.resources.displayMetrics
            val screenW = existing?.screenWidth ?: dm.widthPixels
            val screenH = existing?.screenHeight ?: dm.heightPixels

            // 新增模式且未填備註時自動產生備註
            val finalRemark = if (!isEditMode && remark.isBlank()) {
                val actionTypeLabel = when (selectedType) {
                    ScriptAction.ActionType.CLICK -> "點擊"
                    ScriptAction.ActionType.SWIPE -> "滑動"
                    ScriptAction.ActionType.WAIT -> "等待"
                    ScriptAction.ActionType.CONDITION -> "條件判斷"
                }
                "手動新增${actionTypeLabel} #${actionIndex + 1} (${dm.widthPixels}x${dm.heightPixels})"
            } else {
                remark
            }

            return ScriptAction(
                type = selectedType,
                screenWidth = screenW,
                screenHeight = screenH,
                x1 = x1Val,
                y1 = y1Val,
                x2 = x2Val,
                y2 = y2Val,
                x1Expr = x1Expr,
                y1Expr = y1Expr,
                x2Expr = x2Expr,
                y2Expr = y2Expr,
                duration = duration,
                delayAfter = delayAfter,
                remark = finalRemark,
                runCondition = selectedRunCondition,
                repeatCount = repeatCount,
                conditionMode = selectedCondMode,
                targetText = etTargetText.text.toString().trim(),
                targetColor = etTargetColor.text.toString().trim().ifBlank { "#FF0000" },
                colorTolerance = etColorTolerance.text.toString().toIntOrNull()?.coerceIn(0, 100) ?: 20,
                templateImageBase64 = capturedTemplateBase64,
                imageMatchThreshold = etImageThreshold.text.toString().toIntOrNull()?.coerceIn(0, 100) ?: 80,
                onMatchAction = onMatchAct,
                onMatchGotoStep = etMatchGotoStep.text.toString().toIntOrNull() ?: 1,
                onMissAction = onMissAct,
                onMissGotoStep = etMissGotoStep.text.toString().toIntOrNull() ?: 1
            )
        }

        alertDialog.setOnShowListener {
            alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val x1Expr = etX1.text.toString().trim().ifBlank { "0" }
                val y1Expr = etY1.text.toString().trim().ifBlank { "0" }
                val x2Expr = etX2.text.toString().trim().ifBlank { x1Expr }
                val y2Expr = etY2.text.toString().trim().ifBlank { y1Expr }

                // 🌟 即時驗證表達式，避免錯誤表達式在播放時靜默歸零而點到 (0,0)
                val invalidField = listOf(
                    "X1" to x1Expr, "Y1" to y1Expr, "X2" to x2Expr, "Y2" to y2Expr
                ).firstOrNull { (_, expr) -> !MathExpressionEvaluator.isValid(expr) }
                if (invalidField != null) {
                    Toast.makeText(
                        activity,
                        "❌ ${invalidField.first} 座標表達式無法解析：「${invalidField.second}」\n請檢查語法（支援 + - * / % ^、括號與 run/w/h 變數）",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }

                // 圖片模板模式必須先截取模板圖
                val isImageMode = rgActionType.checkedRadioButtonId == R.id.rbCondition &&
                        (rgConditionMode.checkedRadioButtonId == R.id.rbModeImageMatch ||
                                rgConditionMode.checkedRadioButtonId == R.id.rbModeImageNotMatch)
                if (isImageMode && capturedTemplateBase64.isBlank()) {
                    Toast.makeText(activity, "⚠️ 圖片模板模式需先按「✂️ 截取模板圖」取得目標小圖", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }

                onSaved(collectAction())
                alertDialog.dismiss()
            }
        }

        // 🧪 條件即時測試：先把 App 推到背景讓目標遊戲/App 畫面露出，
        // 否則截圖取色與節點搜尋只會對到主畫面自己，測完自動喚回並顯示結果
        btnTestCondition.setOnClickListener {
            val service = com.clickassistant.service.ClickAccessibilityServiceManager.instance
            if (service == null) {
                tvConditionTestResult.visibility = View.VISIBLE
                tvConditionTestResult.setTextColor(android.graphics.Color.parseColor("#D32F2F"))
                tvConditionTestResult.text = "⚠️ 無障礙服務未連線，無法測試"
                return@setOnClickListener
            }

            tvConditionTestResult.visibility = View.VISIBLE
            tvConditionTestResult.setTextColor(android.graphics.Color.parseColor("#616161"))
            tvConditionTestResult.text = "⏳ 切換至目標畫面測試中…"

            alertDialog.hide()
            // 不可在此顯示任何 Toast / 提示：Toast 會停留約 2 秒，500ms 後截圖時仍覆蓋在
            // 遊戲畫面上，會污染 COLOR_MATCH 的取樣像素與 IMAGE_MATCH 的全螢幕掃描，造成誤判
            activity.moveTaskToBack(true)

            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var callbackReceived = false

            fun bringBackAndShow(matched: Boolean?, detail: String) {
                val bringFrontIntent = android.content.Intent(activity, MainActivity::class.java).apply {
                    flags = android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                activity.startActivity(bringFrontIntent)
                alertDialog.show()
                when (matched) {
                    null -> {
                        tvConditionTestResult.setTextColor(android.graphics.Color.parseColor("#D32F2F"))
                        tvConditionTestResult.text = detail
                    }
                    else -> {
                        tvConditionTestResult.setTextColor(
                            android.graphics.Color.parseColor(if (matched) "#2E7D32" else "#D32F2F")
                        )
                        tvConditionTestResult.text = (if (matched) "✅ 命中！\n" else "❌ 未命中\n") + detail
                    }
                }
            }

            // 等待 500ms 讓目標畫面完成繪製後再測試
            handler.postDelayed({
                service.testConditionOnce(collectAction()) { matched, detail ->
                    callbackReceived = true
                    bringBackAndShow(matched, detail)
                }
            }, 500L)

            // 安全保底：8 秒無回應時自動返回並提示
            handler.postDelayed({
                if (!callbackReceived) {
                    bringBackAndShow(null, "⚠️ 測試逾時無回應，請重試")
                }
            }, 8500L)
        }

        fun parseCoordinateString(text: String): Float? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return trimmed.toFloatOrNull() ?: try {
                MathExpressionEvaluator.eval(trimmed, 1).toFloat()
            } catch (_: Exception) { null }
        }

        btnPickStart.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX1.text.toString())
            val curY = parseCoordinateString(etY1.text.toString())
            onPickCoordinates(curX, curY, false) { x, y, _ ->
                etX1.setText(x.toInt().toString())
                etY1.setText(y.toInt().toString())
                alertDialog.show()
            }
        }

        btnPickColor.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX1.text.toString())
            val curY = parseCoordinateString(etY1.text.toString())
            onPickCoordinates(curX, curY, true) { x, y, hex ->
                etX1.setText(x.toInt().toString())
                etY1.setText(y.toInt().toString())
                if (hex != null) {
                    etTargetColor.setText(hex)
                    Toast.makeText(activity, "🎨 已成功取得座標 (${x.toInt()}, ${y.toInt()}) 顏色色碼: $hex", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(activity, "⚠️ 無法讀取螢幕顏色（請確保無障礙服務「自動點擊助理」已在系統設定重新關閉再啟用以載入截圖權限）", Toast.LENGTH_LONG).show()
                }
                alertDialog.show()
            }
        }

        btnPickEnd.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX2.text.toString())
            val curY = parseCoordinateString(etY2.text.toString())
            onPickCoordinates(curX, curY, false) { x, y, _ ->
                etX2.setText(x.toInt().toString())
                etY2.setText(y.toInt().toString())
                alertDialog.show()
            }
        }

        // ✂️ 截取模板圖：切到背景點選目標中心後截圖裁切
        btnCaptureTemplate.setOnClickListener {
            alertDialog.hide()
            val sizePx = when (rgTemplateSize.checkedRadioButtonId) {
                R.id.rbTplSize48 -> 48
                R.id.rbTplSize128 -> 128
                else -> 80
            }
            onCaptureTemplate(null, null, sizePx) { base64 ->
                if (base64 != null) {
                    capturedTemplateBase64 = base64
                    updateTemplatePreview(base64)
                    Toast.makeText(activity, "✂️ 模板圖截取成功（${sizePx}x${sizePx}）", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "⚠️ 模板圖截取失敗（請確認無障礙服務已授予截圖權限）", Toast.LENGTH_LONG).show()
                }
                alertDialog.show()
            }
        }

        alertDialog.show()
    }
}
