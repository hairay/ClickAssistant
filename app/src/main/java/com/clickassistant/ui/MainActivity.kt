package com.clickassistant.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.clickassistant.R
import com.clickassistant.data.ScriptRepository
import com.clickassistant.model.ScriptAction
import com.clickassistant.model.ScriptConfig
import com.clickassistant.service.ClickAccessibilityServiceManager
import com.clickassistant.service.FloatingControlService
import com.google.android.material.switchmaterial.SwitchMaterial
import android.widget.RadioButton
import android.widget.RadioGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    private lateinit var tvServiceStatus: TextView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var btnRequestOverlay: Button
    private lateinit var btnToggleFloating: Button
    private lateinit var etInterval: EditText
    private lateinit var etLoopCount: EditText
    private lateinit var etLoopInterval: EditText
    private lateinit var etRandomOffset: EditText
    private lateinit var switchAntiDetection: SwitchMaterial
    private lateinit var etScriptName: EditText
    private lateinit var btnSaveScript: Button
    private lateinit var btnLoadScript: Button
    private lateinit var btnDeleteScript: Button
    private lateinit var tvActionCount: TextView
    private lateinit var btnAddAction: Button
    private lateinit var rvActions: RecyclerView
    private lateinit var actionAdapter: ScriptActionAdapter

    private lateinit var repository: ScriptRepository

    companion object {
        @Volatile var instance: MainActivity? = null
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { updateOverlayStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        setContentView(R.layout.activity_main)
        repository = ScriptRepository(this)
        initViews()
        setupListeners()
        autoLoadDefaultScript()
    }

    private fun autoLoadDefaultScript() {
        if (FloatingControlService.currentActions.isEmpty()) {
            val names = repository.listNames()
            if (names.isNotEmpty()) {
                val targetName = if (names.contains("default")) "default" else names.first()
                loadScript(targetName)
            }
        }
    }

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    fun refreshActionList() {
        runOnUiThread {
            updateActionCountFromService()
        }
    }

    override fun onResume() {
        super.onResume()
        updateServiceStatus()
        updateOverlayStatus()
        updateFloatingButtonText()
        updateActionCountFromService()
    }

    private fun initViews() {
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        btnRequestOverlay = findViewById(R.id.btnRequestOverlay)
        btnToggleFloating = findViewById(R.id.btnToggleFloating)
        etInterval = findViewById(R.id.etInterval)
        etLoopCount = findViewById(R.id.etLoopCount)
        etLoopInterval = findViewById(R.id.etLoopInterval)
        etRandomOffset = findViewById(R.id.etRandomOffset)
        switchAntiDetection = findViewById(R.id.switchAntiDetection)
        etScriptName = findViewById(R.id.etScriptName)
        btnSaveScript = findViewById(R.id.btnSaveScript)
        btnLoadScript = findViewById(R.id.btnLoadScript)
        btnDeleteScript = findViewById(R.id.btnDeleteScript)
        tvActionCount = findViewById(R.id.tvActionCount)
        btnAddAction = findViewById(R.id.btnAddAction)
        rvActions = findViewById(R.id.rvActions)
        actionAdapter = ScriptActionAdapter(
            FloatingControlService.currentActions.toList(),
            onItemClick = { position -> editAction(position) },
            onDeleteClick = { position -> deleteAction(position) }
        )
        rvActions.layoutManager = LinearLayoutManager(this)
        rvActions.adapter = actionAdapter
        setupConfigSync()
    }

    private fun setupListeners() {
        btnRequestOverlay.setOnClickListener { requestOverlayPermission() }
        btnToggleFloating.setOnClickListener { toggleFloatingControl() }
        btnSaveScript.setOnClickListener { saveScript() }
        btnLoadScript.setOnClickListener { showLoadScriptDialog() }
        btnDeleteScript.setOnClickListener { showDeleteScriptDialog() }
        btnAddAction.setOnClickListener { addNewAction() }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val serviceName = "$packageName/${com.clickassistant.service.ClickAccessibilityService::class.java.name}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any { it.equals(serviceName, ignoreCase = true) }
    }

    private fun updateServiceStatus() {
        val running = ClickAccessibilityServiceManager.instance != null
        if (running) {
            tvServiceStatus.text = "✅ 已啟用"
            tvServiceStatus.setTextColor(getColor(R.color.green))
        } else {
            if (isAccessibilityServiceEnabled()) {
                tvServiceStatus.text = "⏳ 正在連線..."
                tvServiceStatus.setTextColor(getColor(R.color.orange))
            } else {
                tvServiceStatus.text = "❌ 未啟用"
                tvServiceStatus.setTextColor(getColor(R.color.red))
            }
        }
    }

    fun updateServiceStatusPublic() {
        updateServiceStatus()
    }

    private fun updateOverlayStatus() {
        val granted = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (granted) "✅ 已授予" else "❌ 未授予"
        tvOverlayStatus.setTextColor(getColor(if (granted) R.color.green else R.color.red))
        btnRequestOverlay.visibility = if (granted) View.GONE else View.VISIBLE
    }

    private fun updateFloatingButtonText() {
        btnToggleFloating.text = if (isFloatingServiceRunning())
            "⏹ 關閉懸浮控制欄"
        else
            "▶ 開啟懸浮控制欄"
    }

    /** 從 FloatingControlService 讀取目前動作數量 */
    private fun updateActionCountFromService() {
        val actions = FloatingControlService.currentActions
        val count = actions.size
        if (count == 0) {
            tvActionCount.text = "尚無動作 — 開啟懸浮欄後錄製或新增"
            rvActions.visibility = View.GONE
        } else {
            tvActionCount.text = "共 $count 個動作（點擊項目可進行編輯）"
            rvActions.visibility = View.VISIBLE
            actionAdapter.updateData(actions.toList())
        }
    }

    // ---- 權限 ----

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        }
    }

    // ---- 懸浮控制欄 ----

    private fun toggleFloatingControl() {
        if (isFloatingServiceRunning()) {
            stopService(Intent(this, FloatingControlService::class.java))
            updateFloatingButtonText()
        } else {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "請先授予懸浮視窗權限", Toast.LENGTH_SHORT).show()
                requestOverlayPermission()
                return
            }
            if (ClickAccessibilityServiceManager.instance == null) {
                Toast.makeText(this, "請先到設定 → 輔助使用 → 開啟「點擊助手」", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                })
                return
            }
            startFloatingService()
        }
    }

    private fun startFloatingService() {
        val intent = Intent(this, FloatingControlService::class.java).apply {
            putExtra("intervalMs", etInterval.text.toString().toLongOrNull() ?: 500L)
            putExtra("loopCount", etLoopCount.text.toString().toIntOrNull() ?: 1)
            putExtra("loopIntervalMs", etLoopInterval.text.toString().toLongOrNull() ?: 0L)
            putExtra("randomOffset", etRandomOffset.text.toString().toIntOrNull() ?: 0)
            putExtra("antiDetection", switchAntiDetection.isChecked)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            startForegroundService(intent)
        else
            startService(intent)

        updateFloatingButtonText()
        Toast.makeText(this, "懸浮控制欄已開啟", Toast.LENGTH_SHORT).show()
    }

    private fun isFloatingServiceRunning(): Boolean {
        val service = android.app.ActivityManager.RunningServiceInfo::class.java
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        for (s in am.getRunningServices(Int.MAX_VALUE)) {
            if (s.service.className == FloatingControlService::class.java.name) return true
        }
        return false
    }

    // ---- 腳本管理（存檔 / 載入 / 刪除）----

    /**
     * 儲存腳本 — 從 FloatingControlService 讀取動作
     */
    private fun saveScript() {
        val name = etScriptName.text.toString().ifBlank { "default" }

        // 從靜態變數讀取當前錄製的動作
        val actions = FloatingControlService.currentActions.toList()

        if (actions.isEmpty()) {
            Toast.makeText(this, "⚠️ 沒有動作可儲存，請先錄製或載入", Toast.LENGTH_LONG).show()
            return
        }

        val config = ScriptConfig(
            name = name,
            actions = actions,
            intervalMs = etInterval.text.toString().toLongOrNull() ?: 500L,
            loopCount = etLoopCount.text.toString().toIntOrNull() ?: 1,
            loopIntervalMs = etLoopInterval.text.toString().toLongOrNull() ?: 0L,
            randomOffset = etRandomOffset.text.toString().toIntOrNull() ?: 0,
            antiDetection = switchAntiDetection.isChecked
        )

        if (repository.save(config)) {
            Toast.makeText(this, "✅ 已儲存「$name」（${actions.size} 個動作）", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "❌ 儲存失敗", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 顯示載入腳本對話框
     */
    private fun showLoadScriptDialog() {
        val names = repository.listNames()
        if (names.isEmpty()) {
            Toast.makeText(this, "📂 沒有已儲存的腳本", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("📂 選擇要載入的腳本")
            .setItems(names.toTypedArray()) { _, which ->
                loadScript(names[which])
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 載入腳本 — 把腳本寫入 FloatingControlService 的動作清單
     */
    private fun loadScript(name: String) {
        val config = repository.load(name) ?: run {
            Toast.makeText(this, "❌ 找不到腳本「$name」", Toast.LENGTH_SHORT).show()
            return
        }

        // 更新 UI
        etScriptName.setText(config.name)
        etInterval.setText(config.intervalMs.toString())
        etLoopCount.setText(config.loopCount.toString())
        etLoopInterval.setText(config.loopIntervalMs.toString())
        etRandomOffset.setText(config.randomOffset.toString())
        switchAntiDetection.isChecked = config.antiDetection

        // 把動作與設定寫入 FloatingControlService 的靜態變數
        FloatingControlService.currentActions.clear()
        FloatingControlService.currentActions.addAll(config.actions)
        FloatingControlService.configIntervalMs = config.intervalMs
        FloatingControlService.configLoopCount = config.loopCount
        FloatingControlService.configLoopIntervalMs = config.loopIntervalMs
        FloatingControlService.configRandomOffset = config.randomOffset
        FloatingControlService.configAntiDetection = config.antiDetection

        updateActionCountFromService()
        FloatingControlService.instance?.refreshUI()
        Toast.makeText(this, "✅ 已載入「$name」（${config.actions.size} 個動作）", Toast.LENGTH_LONG).show()
    }

    /**
     * 顯示刪除腳本對話框
     */
    private fun showDeleteScriptDialog() {
        val names = repository.listNames()
        if (names.isEmpty()) {
            Toast.makeText(this, "📂 沒有可刪除的腳本", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("🗑 選擇要刪除的腳本")
            .setItems(names.toTypedArray()) { _, which ->
                val name = names[which]
                AlertDialog.Builder(this)
                    .setTitle("確定刪除？")
                    .setMessage("腳本「$name」將被永久刪除")
                    .setPositiveButton("刪除") { _, _ ->
                        repository.delete(name)
                        Toast.makeText(this, "🗑 已刪除「$name」", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun deleteAction(position: Int) {
        if (position in FloatingControlService.currentActions.indices) {
            FloatingControlService.currentActions.removeAt(position)
            updateActionCountFromService()
            FloatingControlService.instance?.refreshUI()
            Toast.makeText(this, "已刪除第 ${position + 1} 個動作", Toast.LENGTH_SHORT).show()
        }
    }

    private fun editAction(position: Int) {
        val action = FloatingControlService.currentActions.getOrNull(position) ?: return
        val dialogView = layoutInflater.inflate(R.layout.dialog_edit_action, null)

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

        // Populate initial values
        etDelayAfter.setText(action.delayAfter.toString())
        etDuration.setText(action.duration.toString())
        etX1.setText(action.x1.toString())
        etY1.setText(action.y1.toString())
        etX2.setText(action.x2.toString())
        etY2.setText(action.y2.toString())

        // Set type and adjust visibility
        fun updateFieldVisibility(type: ScriptAction.ActionType) {
            when (type) {
                ScriptAction.ActionType.CLICK -> {
                    layoutStartPoint.visibility = View.VISIBLE
                    layoutEndPoint.visibility = View.GONE
                    layoutDuration.visibility = View.GONE
                }
                ScriptAction.ActionType.SWIPE -> {
                    layoutStartPoint.visibility = View.VISIBLE
                    layoutEndPoint.visibility = View.VISIBLE
                    layoutDuration.visibility = View.VISIBLE
                    tvDurationLabel.text = "滑動時間 (毫秒)"
                }
                ScriptAction.ActionType.WAIT -> {
                    layoutStartPoint.visibility = View.GONE
                    layoutEndPoint.visibility = View.GONE
                    layoutDuration.visibility = View.VISIBLE
                    tvDurationLabel.text = "等待時間 (毫秒)"
                }
            }
        }

        when (action.type) {
            ScriptAction.ActionType.CLICK -> {
                rbClick.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.CLICK)
            }
            ScriptAction.ActionType.SWIPE -> {
                rbSwipe.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.SWIPE)
            }
            ScriptAction.ActionType.WAIT -> {
                rbWait.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.WAIT)
            }
        }

        rgActionType.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.rbClick -> updateFieldVisibility(ScriptAction.ActionType.CLICK)
                R.id.rbSwipe -> updateFieldVisibility(ScriptAction.ActionType.SWIPE)
                R.id.rbWait -> updateFieldVisibility(ScriptAction.ActionType.WAIT)
            }
        }

        AlertDialog.Builder(this)
            .setTitle("編輯第 ${position + 1} 個動作")
            .setView(dialogView)
            .setPositiveButton("儲存") { dialog, _ ->
                val selectedType = when (rgActionType.checkedRadioButtonId) {
                    R.id.rbClick -> ScriptAction.ActionType.CLICK
                    R.id.rbSwipe -> ScriptAction.ActionType.SWIPE
                    else -> ScriptAction.ActionType.WAIT
                }

                val x1 = etX1.text.toString().toFloatOrNull() ?: 0f
                val y1 = etY1.text.toString().toFloatOrNull() ?: 0f
                val x2 = etX2.text.toString().toFloatOrNull() ?: x1
                val y2 = etY2.text.toString().toFloatOrNull() ?: y1
                val duration = etDuration.text.toString().toLongOrNull() ?: 0L
                val delayAfter = etDelayAfter.text.toString().toLongOrNull() ?: 0L

                val updatedAction = ScriptAction(
                    type = selectedType,
                    x1 = x1,
                    y1 = y1,
                    x2 = x2,
                    y2 = y2,
                    duration = duration,
                    delayAfter = delayAfter
                )

                FloatingControlService.currentActions[position] = updatedAction
                updateActionCountFromService()
                FloatingControlService.instance?.refreshUI()
                Toast.makeText(this, "已更新動作", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addNewAction() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_edit_action, null)

        val rgActionType = dialogView.findViewById<RadioGroup>(R.id.rgActionType)
        val rbClick = dialogView.findViewById<RadioButton>(R.id.rbClick)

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

        // Populate default values
        etDelayAfter.setText("500")
        etDuration.setText("200")
        etX1.setText("540")
        etY1.setText("960")
        etX2.setText("540")
        etY2.setText("960")

        fun updateFieldVisibility(type: ScriptAction.ActionType) {
            when (type) {
                ScriptAction.ActionType.CLICK -> {
                    layoutStartPoint.visibility = View.VISIBLE
                    layoutEndPoint.visibility = View.GONE
                    layoutDuration.visibility = View.GONE
                }
                ScriptAction.ActionType.SWIPE -> {
                    layoutStartPoint.visibility = View.VISIBLE
                    layoutEndPoint.visibility = View.VISIBLE
                    layoutDuration.visibility = View.VISIBLE
                    tvDurationLabel.text = "滑動時間 (毫秒)"
                }
                ScriptAction.ActionType.WAIT -> {
                    layoutStartPoint.visibility = View.GONE
                    layoutEndPoint.visibility = View.GONE
                    layoutDuration.visibility = View.VISIBLE
                    tvDurationLabel.text = "等待時間 (毫秒)"
                }
            }
        }

        // Default to CLICK
        rbClick.isChecked = true
        updateFieldVisibility(ScriptAction.ActionType.CLICK)

        rgActionType.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.rbClick -> updateFieldVisibility(ScriptAction.ActionType.CLICK)
                R.id.rbSwipe -> updateFieldVisibility(ScriptAction.ActionType.SWIPE)
                R.id.rbWait -> updateFieldVisibility(ScriptAction.ActionType.WAIT)
            }
        }

        AlertDialog.Builder(this)
            .setTitle("新增動作")
            .setView(dialogView)
            .setPositiveButton("新增") { dialog, _ ->
                val selectedType = when (rgActionType.checkedRadioButtonId) {
                    R.id.rbClick -> ScriptAction.ActionType.CLICK
                    R.id.rbSwipe -> ScriptAction.ActionType.SWIPE
                    else -> ScriptAction.ActionType.WAIT
                }

                val x1 = etX1.text.toString().toFloatOrNull() ?: 0f
                val y1 = etY1.text.toString().toFloatOrNull() ?: 0f
                val x2 = etX2.text.toString().toFloatOrNull() ?: x1
                val y2 = etY2.text.toString().toFloatOrNull() ?: y1
                val duration = etDuration.text.toString().toLongOrNull() ?: 0L
                val delayAfter = etDelayAfter.text.toString().toLongOrNull() ?: 0L

                val newAction = ScriptAction(
                    type = selectedType,
                    x1 = x1,
                    y1 = y1,
                    x2 = x2,
                    y2 = y2,
                    duration = duration,
                    delayAfter = delayAfter
                )

                FloatingControlService.currentActions.add(newAction)
                updateActionCountFromService()
                FloatingControlService.instance?.refreshUI()
                Toast.makeText(this, "已新增動作", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun setupConfigSync() {
        val textWatcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                syncConfigToService()
            }
        }
        etInterval.addTextChangedListener(textWatcher)
        etLoopCount.addTextChangedListener(textWatcher)
        etLoopInterval.addTextChangedListener(textWatcher)
        etRandomOffset.addTextChangedListener(textWatcher)
        switchAntiDetection.setOnCheckedChangeListener { _, _ -> syncConfigToService() }
    }

    private fun syncConfigToService() {
        FloatingControlService.configIntervalMs = etInterval.text.toString().toLongOrNull() ?: 500L
        FloatingControlService.configLoopCount = etLoopCount.text.toString().toIntOrNull() ?: 1
        FloatingControlService.configLoopIntervalMs = etLoopInterval.text.toString().toLongOrNull() ?: 0L
        FloatingControlService.configRandomOffset = etRandomOffset.text.toString().toIntOrNull() ?: 0
        FloatingControlService.configAntiDetection = switchAntiDetection.isChecked
        FloatingControlService.instance?.refreshUI()
    }
}
