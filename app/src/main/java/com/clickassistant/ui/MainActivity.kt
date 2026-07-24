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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.switchmaterial.SwitchMaterial
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.WindowManager
import android.view.MotionEvent
import android.view.Gravity
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    private lateinit var tvServiceStatus: TextView
    private lateinit var btnFixService: Button
    private lateinit var tvOverlayStatus: TextView
    private lateinit var btnRequestOverlay: Button
    private lateinit var btnToggleFloating: Button
    private lateinit var etInterval: EditText
    private lateinit var etLoopCount: EditText
    private lateinit var etLoopInterval: EditText
    private lateinit var etRandomOffset: EditText
    private lateinit var switchAntiDetection: SwitchMaterial
    private lateinit var etScriptName: EditText
    private lateinit var tvScriptDescription: TextView
    private lateinit var btnSaveScript: Button
    private lateinit var btnLoadScript: Button
    private lateinit var btnDeleteScript: Button
    private lateinit var btnExportScript: Button
    private lateinit var btnImportScript: Button
    private lateinit var tvActionCount: TextView
    private lateinit var btnAddAction: Button
    private lateinit var btnInspectScreen: Button
    private lateinit var rvActions: RecyclerView
    private lateinit var actionAdapter: ScriptActionAdapter

    private lateinit var repository: ScriptRepository

    companion object {
        @Volatile var instance: MainActivity? = null
    }

    private var pendingExportJson: String? = null

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { updateOverlayStatus() }

    private val exportJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        uri?.let { saveJsonToUri(it) }
    }

    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { loadJsonFromUri(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO)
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
            actionAdapter.updateData(FloatingControlService.currentActions.toList())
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
        btnFixService = findViewById(R.id.btnFixService)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        btnRequestOverlay = findViewById(R.id.btnRequestOverlay)
        btnToggleFloating = findViewById(R.id.btnToggleFloating)
        etInterval = findViewById(R.id.etInterval)
        etLoopCount = findViewById(R.id.etLoopCount)
        etLoopInterval = findViewById(R.id.etLoopInterval)
        etRandomOffset = findViewById(R.id.etRandomOffset)
        switchAntiDetection = findViewById(R.id.switchAntiDetection)
        etScriptName = findViewById(R.id.etScriptName)
        tvScriptDescription = findViewById(R.id.tvScriptDescription)
        btnSaveScript = findViewById(R.id.btnSaveScript)
        btnLoadScript = findViewById(R.id.btnLoadScript)
        btnDeleteScript = findViewById(R.id.btnDeleteScript)
        btnExportScript = findViewById(R.id.btnExportScript)
        btnImportScript = findViewById(R.id.btnImportScript)
        tvActionCount = findViewById(R.id.tvActionCount)
        btnAddAction = findViewById(R.id.btnAddAction)
        btnInspectScreen = findViewById(R.id.btnInspectScreen)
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
        btnFixService.setOnClickListener { fixServiceConnection() }
        btnRequestOverlay.setOnClickListener { requestOverlayPermission() }
        btnToggleFloating.setOnClickListener { toggleFloatingControl() }
        btnSaveScript.setOnClickListener { saveScript() }
        btnLoadScript.setOnClickListener { showLoadScriptDialog() }
        btnDeleteScript.setOnClickListener { showDeleteScriptDialog() }
        btnExportScript.setOnClickListener { exportScript() }
        btnImportScript.setOnClickListener { showImportScriptDialog() }
        btnAddAction.setOnClickListener { addNewAction() }
        btnInspectScreen.setOnClickListener { showScreenInspectorDialog() }
    }

    private fun fixServiceConnection() {
        if (ClickAccessibilityServiceManager.instance != null) {
            Toast.makeText(this, "✅ 無障礙服務已正常連線中！", Toast.LENGTH_SHORT).show()
            updateServiceStatus()
            return
        }

        if (isAccessibilityServiceEnabled()) {
            Toast.makeText(this, "⏳ 服務已授權，正在開啟設定重新觸發連線...", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "請在無障礙設定中找到「點擊助手」並開啟權限", Toast.LENGTH_LONG).show()
        }
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(this, "無法開啟無障礙設定: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showScreenInspectorDialog() {
        val service = ClickAccessibilityServiceManager.instance
        if (service == null) {
            Toast.makeText(this, "⚠️ 無障礙服務未連線，請先啟用無障礙服務", Toast.LENGTH_SHORT).show()
            return
        }

        val dialogView = layoutInflater.inflate(R.layout.dialog_screen_inspector, null)
        val rv = dialogView.findViewById<RecyclerView>(R.id.rvScannedElements)
        val tvEmpty = dialogView.findViewById<TextView>(R.id.tvEmptyScan)
        val tvSubtitle = dialogView.findViewById<TextView>(R.id.tvInspectorSubtitle)
        val tvTargetBadge = dialogView.findViewById<TextView>(R.id.tvTargetAppBadge)
        val btnCloseHeader = dialogView.findViewById<Button>(R.id.btnCloseInspectorHeader)
        val btnClose = dialogView.findViewById<Button>(R.id.btnCloseInspector)

        tvSubtitle.text = "⏳ 正在分析與掃描畫面元素中，請稍候..."
        tvTargetBadge.text = "🎯 正在檢測目標 App..."
        tvEmpty.visibility = View.VISIBLE
        tvEmpty.text = "⏳ 正在掃描畫面元素中..."
        rv.visibility = View.GONE

        val alertDialog = AlertDialog.Builder(this, R.style.CustomAlertDialogTheme)
            .setView(dialogView)
            .setPositiveButton("關閉", null)
            .create()

        btnCloseHeader?.visibility = View.GONE
        btnClose?.setOnClickListener { alertDialog.dismiss() }

        alertDialog.show()

        lifecycleScope.launch(Dispatchers.IO) {
            val targetAppPkg = try { service.getCurrentForegroundAppPackage() } catch (_: Exception) { "" }
            val scannedElements = try {
                service.scanCurrentScreenElements(targetAppPkg.ifBlank { null })
            } catch (_: Exception) {
                emptyList()
            }

            withContext(Dispatchers.Main) {
                if (!alertDialog.isShowing) return@withContext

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
                    rv.layoutManager = LinearLayoutManager(this@MainActivity)
                    rv.adapter = ScannedElementAdapter(scannedElements)
                }
            }
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabledServices.contains(packageName)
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
        val desc = FloatingControlService.recordedScreenInfo.ifBlank {
            val dm = resources.displayMetrics
            "錄製螢幕解析度: ${dm.widthPixels}x${dm.heightPixels}"
        }
        tvScriptDescription.text = "📐 $desc"

        if (count == 0) {
            tvActionCount.text = "尚無動作 — 開啟懸浮欄後錄製或新增 ($desc)"
            rvActions.visibility = View.GONE
        } else {
            tvActionCount.text = "共 $count 個動作 · $desc"
            rvActions.visibility = View.VISIBLE
            actionAdapter.updateData(actions.toList())
        }
    }

    fun updateLoopCountUI(count: Int) {
        runOnUiThread {
            etLoopCount.setText(count.toString())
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
            if (!isAccessibilityServiceEnabled()) {
                Toast.makeText(this, "請到設定 → 輔助使用 → 開啟「點擊助手」無障礙服務", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                })
                return
            }
            if (ClickAccessibilityServiceManager.instance == null) {
                Toast.makeText(this, "⚡ 無障礙服務已授權，正在背景連線，請稍候 1~2 秒再點擊一次", Toast.LENGTH_LONG).show()
                updateServiceStatus()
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
        val name = etScriptName.text.toString().trim().ifEmpty { "default" }
        val actions = FloatingControlService.currentActions.toList()

        val desc = FloatingControlService.recordedScreenInfo.ifBlank {
            val dm = resources.displayMetrics
            "錄製螢幕解析度: ${dm.widthPixels}x${dm.heightPixels}"
        }

        val config = ScriptConfig(
            name = name,
            description = desc,
            actions = actions,
            intervalMs = etInterval.text.toString().toLongOrNull() ?: 500L,
            loopCount = etLoopCount.text.toString().toIntOrNull() ?: 1,
            loopIntervalMs = etLoopInterval.text.toString().toLongOrNull() ?: 0L,
            randomOffset = etRandomOffset.text.toString().toIntOrNull() ?: 0,
            antiDetection = switchAntiDetection.isChecked
        )

        // 同步寫入 FloatingControlService 當前設定
        FloatingControlService.configIntervalMs = config.intervalMs
        FloatingControlService.configLoopCount = config.loopCount
        FloatingControlService.configLoopIntervalMs = config.loopIntervalMs
        FloatingControlService.configRandomOffset = config.randomOffset
        FloatingControlService.configAntiDetection = config.antiDetection

        // 寫入 SharedPreferences (commit 立即寫入磁碟)
        val success = repository.save(config)

        if (success) {
            Toast.makeText(this, "✅ 已成功儲存腳本「$name」（${actions.size} 個動作）", Toast.LENGTH_SHORT).show()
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

        val displayItems = names.map { name ->
            val cfg = repository.load(name)
            val desc = cfg?.description ?: ""
            if (desc.isNotBlank()) "$name (${cfg?.actions?.size ?: 0}個動作 · $desc)" else "$name (${cfg?.actions?.size ?: 0}個動作)"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("📂 選擇要載入的腳本")
            .setItems(displayItems) { _, which ->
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

        val desc = config.description.ifBlank {
            "錄製螢幕解析度: 未標記"
        }
        FloatingControlService.recordedScreenInfo = desc
        tvScriptDescription.text = "📐 $desc"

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
        Toast.makeText(this, "✅ 已載入「$name」（${config.actions.size} 個動作 | $desc）", Toast.LENGTH_LONG).show()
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

    private fun exportScript() {
        val actions = FloatingControlService.currentActions
        if (actions.isEmpty()) {
            Toast.makeText(this, "📭 目前沒有動作可以匯出", Toast.LENGTH_SHORT).show()
            return
        }

        val name = etScriptName.text.toString().trim().ifEmpty { "unnamed" }
        val defaultFileName = if (name.endsWith(".json")) name else "$name.json"
        val desc = FloatingControlService.recordedScreenInfo.ifBlank {
            val dm = resources.displayMetrics
            "錄製螢幕解析度: ${dm.widthPixels}x${dm.heightPixels}"
        }
        val config = ScriptConfig(
            name = name,
            description = desc,
            actions = actions.toList(),
            intervalMs = etInterval.text.toString().toLongOrNull() ?: 500L,
            loopCount = etLoopCount.text.toString().toIntOrNull() ?: 1,
            loopIntervalMs = etLoopInterval.text.toString().toLongOrNull() ?: 0L,
            randomOffset = etRandomOffset.text.toString().toIntOrNull() ?: 0,
            antiDetection = switchAntiDetection.isChecked
        )

        try {
            val jsonStr = config.toJson().toString(2)
            pendingExportJson = jsonStr

            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16))
            }

            val successBtnBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(8).toFloat()
                setColor(Color.parseColor("#2E7D32")) // 鮮明翡翠綠
            }

            val primaryBtnBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(8).toFloat()
                setColor(Color.parseColor("#1565C0")) // 鮮明皇家藍
            }

            val purpleBtnBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(8).toFloat()
                setColor(Color.parseColor("#6A1B9A")) // 鮮明紫色
            }

            val btnDirectDownloads = Button(this).apply {
                text = "💾 一鍵儲存至「下載資料夾 (Downloads)」"
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = successBtnBg
                setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
            }

            val btnPickFolder = Button(this).apply {
                text = "📁 自訂資料夾儲存 (系統選擇器)"
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = primaryBtnBg
                setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpToPx(10) }
            }

            val btnShareFile = Button(this).apply {
                text = "📤 傳送 / 分享腳本檔案 (.json)"
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = purpleBtnBg
                setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpToPx(10) }
            }

            val tvPreviewTitle = TextView(this).apply {
                text = "────── 腳本 JSON 內容預覽 ──────"
                textSize = 12f
                setTextColor(getColor(R.color.gray))
                gravity = Gravity.CENTER
                setPadding(0, dpToPx(16), 0, dpToPx(8))
            }

            val textView = TextView(this).apply {
                text = jsonStr
                setTextIsSelectable(true)
                setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12))
                textSize = 12f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(getColor(R.color.black))
                background = getDrawable(R.drawable.edit_text_bg)
            }

            val scrollView = ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dpToPx(150)
                )
                addView(textView)
            }

            layout.addView(btnDirectDownloads)
            layout.addView(btnPickFolder)
            layout.addView(btnShareFile)
            layout.addView(tvPreviewTitle)
            layout.addView(scrollView)

            var dialogRef: AlertDialog? = null

            btnPickFolder.setOnClickListener {
                dialogRef?.dismiss()
                try {
                    exportJsonLauncher.launch(defaultFileName)
                } catch (e: Exception) {
                    Toast.makeText(this, "無法開啟檔案選擇器: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }

            btnDirectDownloads.setOnClickListener {
                saveJsonToDownloads(defaultFileName, jsonStr)
            }

            btnShareFile.setOnClickListener {
                shareJsonFile(defaultFileName, jsonStr)
            }

            dialogRef = AlertDialog.Builder(this)
                .setTitle("📤 匯出腳本「$name」")
                .setView(layout)
                .setPositiveButton("📋 複製 JSON 內容") { _, _ ->
                    val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = android.content.ClipData.newPlainText("ClickAssistant Script", jsonStr)
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(this, "📋 已將 JSON 腳本內容複製到剪貼簿", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("關閉", null)
                .show()

        } catch (e: Exception) {
            Toast.makeText(this, "❌ 匯出失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveJsonToDownloads(fileName: String, jsonStr: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(jsonStr.toByteArray(Charsets.UTF_8))
                    }
                    Toast.makeText(this, "✅ 已成功儲存至 Downloads/$fileName", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "❌ 寫入 Downloads 失敗", Toast.LENGTH_SHORT).show()
                }
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                val targetFile = java.io.File(downloadsDir, fileName)
                targetFile.writeText(jsonStr, Charsets.UTF_8)
                Toast.makeText(this, "✅ 已成功儲存至 ${targetFile.absolutePath}", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "❌ 儲存失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareJsonFile(fileName: String, jsonStr: String) {
        try {
            val cacheFile = java.io.File(cacheDir, fileName)
            cacheFile.writeText(jsonStr, Charsets.UTF_8)
            val contentUri: Uri = androidx.core.content.FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                cacheFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "📤 分享腳本檔案"))
        } catch (e: Exception) {
            Toast.makeText(this, "❌ 分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveJsonToUri(uri: Uri) {
        val jsonStr = pendingExportJson ?: return
        try {
            contentResolver.openOutputStream(uri)?.use { os ->
                os.write(jsonStr.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "✅ 腳本已成功匯出儲存為 .json 檔案！", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "❌ 儲存檔案失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showImportScriptDialog() {
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 16)
        }

        val btnPickFile = Button(this).apply {
            text = "📂 從手機資料夾選擇 .json 檔案"
            textSize = 14f
            setTextColor(Color.WHITE)
            background = getDrawable(R.drawable.floating_btn_bg)
            setPadding(32, 20, 32, 20)
        }

        val tvOr = TextView(this).apply {
            text = "────── 或在下方貼上 JSON 內容 ──────"
            textSize = 12f
            setTextColor(getColor(R.color.gray))
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 16)
        }

        val editText = EditText(this).apply {
            hint = "請在此處貼上腳本 JSON 內容..."
            setPadding(24, 24, 24, 24)
            gravity = Gravity.TOP or Gravity.START
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            maxLines = 10
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(getColor(R.color.black))
            background = getDrawable(R.drawable.edit_text_bg)
        }

        layout.addView(btnPickFile)
        layout.addView(tvOr)
        layout.addView(editText)

        var alertDialog: AlertDialog? = null

        btnPickFile.setOnClickListener {
            alertDialog?.dismiss()
            try {
                importJsonLauncher.launch(arrayOf("*/*"))
            } catch (e: Exception) {
                Toast.makeText(this, "無法開啟檔案選擇器: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        alertDialog = AlertDialog.Builder(this)
            .setTitle("📥 匯入腳本")
            .setView(layout as View)
            .setPositiveButton("匯入貼上內容") { dialog, _ ->
                val inputJson = editText.text.toString().trim()
                if (inputJson.isEmpty()) {
                    Toast.makeText(this, "⚠️ 請點擊上方選擇 .json 檔案或貼上 JSON 內容", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                applyImportedJson(inputJson)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadJsonFromUri(uri: Uri) {
        try {
            val jsonStr = contentResolver.openInputStream(uri)?.use { isStream ->
                isStream.bufferedReader(Charsets.UTF_8).readText()
            } ?: ""

            if (jsonStr.isBlank()) {
                Toast.makeText(this, "⚠️ 讀取的檔案內容為空", Toast.LENGTH_SHORT).show()
                return
            }

            applyImportedJson(jsonStr)
        } catch (e: Exception) {
            Toast.makeText(this, "❌ 讀取腳本檔案失敗: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun applyImportedJson(inputJson: String) {
        try {
            val jsonObject = org.json.JSONObject(inputJson)
            val config = ScriptConfig.fromJson(jsonObject)

            // Import into App settings & actions
            etScriptName.setText(config.name)
            etInterval.setText(config.intervalMs.toString())
            etLoopCount.setText(config.loopCount.toString())
            etLoopInterval.setText(config.loopIntervalMs.toString())
            etRandomOffset.setText(config.randomOffset.toString())
            switchAntiDetection.isChecked = config.antiDetection

            val desc = config.description.ifBlank {
                "錄製螢幕解析度: ${config.screenWidth}x${config.screenHeight}"
            }
            FloatingControlService.recordedScreenInfo = desc
            tvScriptDescription.text = "📐 $desc"

            FloatingControlService.currentActions.clear()
            FloatingControlService.currentActions.addAll(config.actions)
            FloatingControlService.configIntervalMs = config.intervalMs
            FloatingControlService.configLoopCount = config.loopCount
            FloatingControlService.configLoopIntervalMs = config.loopIntervalMs
            FloatingControlService.configRandomOffset = config.randomOffset
            FloatingControlService.configAntiDetection = config.antiDetection

            updateActionCountFromService()
            FloatingControlService.instance?.refreshUI()

            // 存入腳本庫中，方便下次從載入清單選取
            repository.save(config)

            Toast.makeText(this, "✅ 成功匯入並儲存腳本「${config.name}」（${config.actions.size} 個動作）", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("❌ 匯入失敗")
                .setMessage("解析腳本格式錯誤，請確保選擇的是完整的 .json 腳本檔案。\n錯誤原因: ${e.message}")
                .setPositiveButton("確定", null)
                .show()
        }
    }

    private fun vibrate(ms: Long) {
        val vibrator = getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(ms)
        }
    }

    private fun dpToPx(dp: Int): Int {
        val density = resources.displayMetrics.density
        return (dp * density).toInt()
    }

    private fun parseCoordinateString(text: String): Float? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return trimmed.toFloatOrNull() ?: try {
            com.clickassistant.util.MathExpressionEvaluator.eval(trimmed, 1).toFloat()
        } catch (_: Exception) { null }
    }

    private fun startCoordinatePicker(
        currentX: Float? = null,
        currentY: Float? = null,
        isColorPick: Boolean = false,
        onPicked: (Float, Float, String?) -> Unit
    ) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "需要有懸浮視窗權限才能在螢幕上點選選取座標", Toast.LENGTH_SHORT).show()
            requestOverlayPermission()
            return
        }

        // 🌟 隱藏懸浮控制服務的浮標，確保畫面 100% 無多餘紅圈干擾
        FloatingControlService.instance?.hideRecordingDotPublic()

        // 🌟 100% 確保將 App 推至背景，直達下方遊戲畫面
        moveTaskToBack(true)

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager

        // 🌟 關鍵修正：背景設為完全透明 (Color.TRANSPARENT)，絕不加任何黑色遮擋層，確保遊戲畫面 100% 清晰！
        val pickView = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        // 🌟 頂部極簡提示橫條帶 [✕ 取消] 按鈕
        val topContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dpToPx(16), dpToPx(8), dpToPx(16), dpToPx(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(20).toFloat()
                setColor(Color.argb(220, 20, 20, 20))
                setStroke(dpToPx(1), Color.argb(100, 255, 255, 255))
            }
        }

        val guideText = TextView(this).apply {
            text = if (isColorPick) "🎨 請點選螢幕選取目標顏色與座標" else "🎯 請點選螢幕選取目標座標"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        topContainer.addView(guideText)

        val cancelBtn = TextView(this).apply {
            text = "  ✕ 取消"
            setTextColor(Color.parseColor("#FF5252"))
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setOnClickListener {
                vibrate(20)
                try { wm.removeView(pickView) } catch (_: Exception) {}
                val bringFrontIntent = Intent(this@MainActivity, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(bringFrontIntent)
            }
        }
        topContainer.addView(cancelBtn)

        val topLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = dpToPx(48)
        }
        pickView.addView(topContainer, topLp)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

        var currentDotView: View? = null
        val size = dpToPx(32)

        fun renderDotAtRawScreen(rawX: Float, rawY: Float, isNew: Boolean = false) {
            val loc = IntArray(2)
            pickView.getLocationOnScreen(loc)
            val targetX = (rawX - loc[0]) - size / 2f
            val targetY = (rawY - loc[1]) - size / 2f

            if (currentDotView == null) {
                val dot = TextView(this).apply {
                    text = "⊕"
                    textSize = 18f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isNew) Color.argb(230, 233, 30, 99) else Color.argb(200, 220, 50, 50))
                        setStroke(dpToPx(2), Color.WHITE)
                    }
                }
                val dotLp = FrameLayout.LayoutParams(size, size).apply {
                    gravity = Gravity.TOP or Gravity.START
                    leftMargin = 0
                    topMargin = 0
                }
                dot.layoutParams = dotLp
                dot.translationX = targetX
                dot.translationY = targetY
                pickView.addView(dot)
                currentDotView = dot
            } else {
                currentDotView?.let { dot ->
                    dot.translationX = targetX
                    dot.translationY = targetY
                    if (isNew) {
                        dot.background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.argb(230, 233, 30, 99))
                            setStroke(dpToPx(2), Color.YELLOW)
                        }
                    }
                }
            }
        }

        // 🌟 視窗完成載入後，將目前原本設定的座標精準繪製為小紅圈 ⊕
        // 若 currentX / currentY 為空（例如新增動作），預設顯示於螢幕中心，確保使用者永遠能看見小紅圈標記
        val displayMetrics = resources.displayMetrics
        val initX = if (currentX != null && currentX > 0f) currentX else displayMetrics.widthPixels / 2f
        val initY = if (currentY != null && currentY > 0f) currentY else displayMetrics.heightPixels / 2f

        pickView.post {
            renderDotAtRawScreen(initX, initY, isNew = (currentX == null || currentX <= 0f))
        }

        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        var isProcessingTouch = false

        pickView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN && !isProcessingTouch) {
                isProcessingTouch = true
                val rawX = event.rawX
                val rawY = event.rawY
                vibrate(40)

                fun finishAndReturn(colorHex: String?) {
                    mainHandler.postDelayed({
                        try {
                            wm.removeView(pickView)
                        } catch (_: Exception) {}

                        // 點選與取色完成後，將 App 主介面重新喚回前台
                        val bringFrontIntent = Intent(this@MainActivity, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        startActivity(bringFrontIntent)

                        onPicked(rawX, rawY, colorHex)
                    }, 120L)
                }

                if (isColorPick) {
                    // 🌟 關鍵修復：進行截圖取色前，先將選取層設為 INVISIBLE 隱藏並延遲 50ms，確保 SurfaceFlinger 完全刷新無遮擋畫面！
                    pickView.visibility = View.INVISIBLE
                    pickView.postDelayed({
                        val service = ClickAccessibilityServiceManager.instance
                        if (service != null) {
                            service.capturePixelColorPublic(rawX, rawY) { hex ->
                                pickView.visibility = View.VISIBLE
                                renderDotAtRawScreen(rawX, rawY, isNew = true)
                                finishAndReturn(hex)
                            }
                        } else {
                            pickView.visibility = View.VISIBLE
                            renderDotAtRawScreen(rawX, rawY, isNew = true)
                            finishAndReturn(null)
                        }
                    }, 50L)
                } else {
                    renderDotAtRawScreen(rawX, rawY, isNew = true)
                    finishAndReturn(null)
                }
            }
            true
        }

        try {
            wm.addView(pickView, params)
        } catch (e: Exception) {
            Toast.makeText(this, "無法顯示選取層: ${e.message}", Toast.LENGTH_SHORT).show()
            val bringFrontIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            startActivity(bringFrontIntent)
        }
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

        // Populate initial values
        etDelayAfter.setText(action.delayAfter.toString())
        etDuration.setText(action.duration.toString())
        etX1.setText(action.x1Expr)
        etY1.setText(action.y1Expr)
        etX2.setText(action.x2Expr)
        etY2.setText(action.y2Expr)
        etRemark.setText(action.remark)
        etRepeatCount.setText(action.repeatCount.toString())
        etTargetText.setText(action.targetText)
        etTargetColor.setText(action.targetColor)
        etColorTolerance.setText(action.colorTolerance.toString())
        etMatchGotoStep.setText(action.onMatchGotoStep.toString())
        etMissGotoStep.setText(action.onMissGotoStep.toString())

        when (action.conditionMode) {
            com.clickassistant.model.ConditionMatchMode.TEXT_CONTAINS, com.clickassistant.model.ConditionMatchMode.VIEW_ID_MATCH -> {
                rbModeText.isChecked = true
                layoutTextConditionSettings.visibility = View.VISIBLE
                layoutColorSettings.visibility = View.GONE
            }
            com.clickassistant.model.ConditionMatchMode.COLOR_MATCH -> {
                rbModeColorMatch.isChecked = true
                layoutTextConditionSettings.visibility = View.GONE
                layoutColorSettings.visibility = View.VISIBLE
            }
            com.clickassistant.model.ConditionMatchMode.COLOR_NOT_MATCH -> {
                rbModeColorNotMatch.isChecked = true
                layoutTextConditionSettings.visibility = View.GONE
                layoutColorSettings.visibility = View.VISIBLE
            }
        }

        rgConditionMode.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == R.id.rbModeColorMatch || checkedId == R.id.rbModeColorNotMatch) {
                layoutTextConditionSettings.visibility = View.GONE
                layoutColorSettings.visibility = View.VISIBLE
                layoutStartPoint.visibility = View.VISIBLE
            } else {
                layoutTextConditionSettings.visibility = View.VISIBLE
                layoutColorSettings.visibility = View.GONE
                layoutStartPoint.visibility = View.GONE
            }
        }

        when (action.runCondition) {
            com.clickassistant.model.RunCondition.EVERY_RUN -> rbRunEvery.isChecked = true
            com.clickassistant.model.RunCondition.FIRST_RUN_ONLY -> rbRunFirst.isChecked = true
            com.clickassistant.model.RunCondition.LAST_RUN_ONLY -> rbRunLast.isChecked = true
        }

        when (action.onMatchAction) {
            com.clickassistant.model.MatchResultAction.CLICK_MATCHED_TARGET -> rbMatchClick.isChecked = true
            com.clickassistant.model.MatchResultAction.GOTO_STEP -> {
                rbMatchGoto.isChecked = true
                layoutMatchGoto.visibility = View.VISIBLE
            }
            com.clickassistant.model.MatchResultAction.STOP_SCRIPT -> rbMatchStop.isChecked = true
            com.clickassistant.model.MatchResultAction.CONTINUE -> rbMatchContinue.isChecked = true
        }

        when (action.onMissAction) {
            com.clickassistant.model.MatchResultAction.GOTO_STEP -> {
                rbMissGoto.isChecked = true
                layoutMissGoto.visibility = View.VISIBLE
            }
            com.clickassistant.model.MatchResultAction.STOP_SCRIPT -> rbMissStop.isChecked = true
            else -> rbMissContinue.isChecked = true
        }

        rgOnMatchAction.setOnCheckedChangeListener { _, checkedId ->
            layoutMatchGoto.visibility = if (checkedId == R.id.rbMatchGoto) View.VISIBLE else View.GONE
        }
        rgOnMissAction.setOnCheckedChangeListener { _, checkedId ->
            layoutMissGoto.visibility = if (checkedId == R.id.rbMissGoto) View.VISIBLE else View.GONE
        }

        // Set type and adjust visibility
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
                    if (rgConditionMode.checkedRadioButtonId == R.id.rbModeColorMatch || rgConditionMode.checkedRadioButtonId == R.id.rbModeColorNotMatch) {
                        layoutStartPoint.visibility = View.VISIBLE
                    } else {
                        layoutStartPoint.visibility = View.GONE
                    }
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
            ScriptAction.ActionType.CONDITION -> {
                rbCondition.isChecked = true
                updateFieldVisibility(ScriptAction.ActionType.CONDITION)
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

        val builder = AlertDialog.Builder(this)
            .setTitle("編輯第 ${position + 1} 個動作")
            .setView(dialogView)
            .setPositiveButton("儲存") { dialog, _ ->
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

                val x1Val = com.clickassistant.util.MathExpressionEvaluator.eval(x1Expr, 1).toFloat()
                val y1Val = com.clickassistant.util.MathExpressionEvaluator.eval(y1Expr, 1).toFloat()
                val x2Val = com.clickassistant.util.MathExpressionEvaluator.eval(x2Expr, 1).toFloat()
                val y2Val = com.clickassistant.util.MathExpressionEvaluator.eval(y2Expr, 1).toFloat()

                val duration = etDuration.text.toString().toLongOrNull() ?: 0L
                val delayAfter = etDelayAfter.text.toString().toLongOrNull() ?: 0L
                val remark = etRemark.text.toString().trim()
                val selectedRunCondition = when (rgRunCondition.checkedRadioButtonId) {
                    R.id.rbRunFirst -> com.clickassistant.model.RunCondition.FIRST_RUN_ONLY
                    R.id.rbRunLast -> com.clickassistant.model.RunCondition.LAST_RUN_ONLY
                    else -> com.clickassistant.model.RunCondition.EVERY_RUN
                }
                val repeatCount = etRepeatCount.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1

                val selectedCondMode = when (rgConditionMode.checkedRadioButtonId) {
                    R.id.rbModeColorMatch -> com.clickassistant.model.ConditionMatchMode.COLOR_MATCH
                    R.id.rbModeColorNotMatch -> com.clickassistant.model.ConditionMatchMode.COLOR_NOT_MATCH
                    R.id.rbModeViewId -> com.clickassistant.model.ConditionMatchMode.VIEW_ID_MATCH
                    else -> com.clickassistant.model.ConditionMatchMode.TEXT_CONTAINS
                }

                val onMatchAct = when (rgOnMatchAction.checkedRadioButtonId) {
                    R.id.rbMatchGoto -> com.clickassistant.model.MatchResultAction.GOTO_STEP
                    R.id.rbMatchStop -> com.clickassistant.model.MatchResultAction.STOP_SCRIPT
                    R.id.rbMatchContinue -> com.clickassistant.model.MatchResultAction.CONTINUE
                    else -> com.clickassistant.model.MatchResultAction.CLICK_MATCHED_TARGET
                }

                val onMissAct = when (rgOnMissAction.checkedRadioButtonId) {
                    R.id.rbMissGoto -> com.clickassistant.model.MatchResultAction.GOTO_STEP
                    R.id.rbMissStop -> com.clickassistant.model.MatchResultAction.STOP_SCRIPT
                    else -> com.clickassistant.model.MatchResultAction.CONTINUE
                }

                val updatedAction = ScriptAction(
                    type = selectedType,
                    screenWidth = action.screenWidth,
                    screenHeight = action.screenHeight,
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
                    remark = remark,
                    runCondition = selectedRunCondition,
                    repeatCount = repeatCount,
                    conditionMode = selectedCondMode,
                    targetText = etTargetText.text.toString().trim(),
                    targetColor = etTargetColor.text.toString().trim().ifBlank { "#FF0000" },
                    colorTolerance = etColorTolerance.text.toString().toIntOrNull()?.coerceIn(0, 100) ?: 20,
                    onMatchAction = onMatchAct,
                    onMatchGotoStep = etMatchGotoStep.text.toString().toIntOrNull() ?: 1,
                    onMissAction = onMissAct,
                    onMissGotoStep = etMissGotoStep.text.toString().toIntOrNull() ?: 1
                )

                FloatingControlService.currentActions[position] = updatedAction
                updateActionCountFromService()
                FloatingControlService.instance?.refreshUI()
                Toast.makeText(this, "已更新動作", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)

        val alertDialog = builder.create()

        btnPickStart.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX1.text.toString())
            val curY = parseCoordinateString(etY1.text.toString())
            startCoordinatePicker(curX, curY) { x, y, _ ->
                etX1.setText(x.toInt().toString())
                etY1.setText(y.toInt().toString())
                alertDialog.show()
            }
        }

        btnPickColor.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX1.text.toString())
            val curY = parseCoordinateString(etY1.text.toString())
            startCoordinatePicker(curX, curY, isColorPick = true) { x, y, hex ->
                etX1.setText(x.toInt().toString())
                etY1.setText(y.toInt().toString())
                if (hex != null) {
                    etTargetColor.setText(hex)
                    Toast.makeText(this@MainActivity, "🎨 已成功取得座標 (${x.toInt()}, ${y.toInt()}) 顏色色碼: $hex", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@MainActivity, "⚠️ 無法讀取螢幕顏色（請確保無障礙服務「自動點擊助理」已在系統設定重新關閉再啟用以載入截圖權限）", Toast.LENGTH_LONG).show()
                }
                alertDialog.show()
            }
        }

        btnPickEnd.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX2.text.toString())
            val curY = parseCoordinateString(etY2.text.toString())
            startCoordinatePicker(curX, curY) { x, y, _ ->
                etX2.setText(x.toInt().toString())
                etY2.setText(y.toInt().toString())
                alertDialog.show()
            }
        }

        alertDialog.show()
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
        val etRemark = dialogView.findViewById<EditText>(R.id.etRemark)
        val rgRunCondition = dialogView.findViewById<RadioGroup>(R.id.rgRunCondition)
        val rbRunEvery = dialogView.findViewById<RadioButton>(R.id.rbRunEvery)
        val etRepeatCount = dialogView.findViewById<EditText>(R.id.etRepeatCount)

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

        val btnPickStart = dialogView.findViewById<Button>(R.id.btnPickStart)
        val btnPickEnd = dialogView.findViewById<Button>(R.id.btnPickEnd)

        // Populate default values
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

        rgConditionMode.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == R.id.rbModeColorMatch || checkedId == R.id.rbModeColorNotMatch) {
                layoutTextConditionSettings.visibility = View.GONE
                layoutColorSettings.visibility = View.VISIBLE
                layoutStartPoint.visibility = View.VISIBLE
            } else {
                layoutTextConditionSettings.visibility = View.VISIBLE
                layoutColorSettings.visibility = View.GONE
                layoutStartPoint.visibility = View.GONE
            }
        }

        rgOnMatchAction.setOnCheckedChangeListener { _, checkedId ->
            layoutMatchGoto.visibility = if (checkedId == R.id.rbMatchGoto) View.VISIBLE else View.GONE
        }
        rgOnMissAction.setOnCheckedChangeListener { _, checkedId ->
            layoutMissGoto.visibility = if (checkedId == R.id.rbMissGoto) View.VISIBLE else View.GONE
        }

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
                    if (rgConditionMode.checkedRadioButtonId == R.id.rbModeColorMatch || rgConditionMode.checkedRadioButtonId == R.id.rbModeColorNotMatch) {
                        layoutStartPoint.visibility = View.VISIBLE
                    } else {
                        layoutStartPoint.visibility = View.GONE
                    }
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
                R.id.rbCondition -> updateFieldVisibility(ScriptAction.ActionType.CONDITION)
            }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("新增動作")
            .setView(dialogView)
            .setPositiveButton("新增") { dialog, _ ->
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

                val x1Val = com.clickassistant.util.MathExpressionEvaluator.eval(x1Expr, 1).toFloat()
                val y1Val = com.clickassistant.util.MathExpressionEvaluator.eval(y1Expr, 1).toFloat()
                val x2Val = com.clickassistant.util.MathExpressionEvaluator.eval(x2Expr, 1).toFloat()
                val y2Val = com.clickassistant.util.MathExpressionEvaluator.eval(y2Expr, 1).toFloat()

                val duration = etDuration.text.toString().toLongOrNull() ?: 0L
                val delayAfter = etDelayAfter.text.toString().toLongOrNull() ?: 0L
                val remark = etRemark.text.toString().trim()
                val selectedRunCondition = when (rgRunCondition.checkedRadioButtonId) {
                    R.id.rbRunFirst -> com.clickassistant.model.RunCondition.FIRST_RUN_ONLY
                    R.id.rbRunLast -> com.clickassistant.model.RunCondition.LAST_RUN_ONLY
                    else -> com.clickassistant.model.RunCondition.EVERY_RUN
                }
                val repeatCount = etRepeatCount.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1

                val selectedCondMode = when (rgConditionMode.checkedRadioButtonId) {
                    R.id.rbModeColorMatch -> com.clickassistant.model.ConditionMatchMode.COLOR_MATCH
                    R.id.rbModeColorNotMatch -> com.clickassistant.model.ConditionMatchMode.COLOR_NOT_MATCH
                    R.id.rbModeViewId -> com.clickassistant.model.ConditionMatchMode.VIEW_ID_MATCH
                    else -> com.clickassistant.model.ConditionMatchMode.TEXT_CONTAINS
                }

                val onMatchAct = when (rgOnMatchAction.checkedRadioButtonId) {
                    R.id.rbMatchGoto -> com.clickassistant.model.MatchResultAction.GOTO_STEP
                    R.id.rbMatchStop -> com.clickassistant.model.MatchResultAction.STOP_SCRIPT
                    R.id.rbMatchContinue -> com.clickassistant.model.MatchResultAction.CONTINUE
                    else -> com.clickassistant.model.MatchResultAction.CLICK_MATCHED_TARGET
                }

                val onMissAct = when (rgOnMissAction.checkedRadioButtonId) {
                    R.id.rbMissGoto -> com.clickassistant.model.MatchResultAction.GOTO_STEP
                    R.id.rbMissStop -> com.clickassistant.model.MatchResultAction.STOP_SCRIPT
                    else -> com.clickassistant.model.MatchResultAction.CONTINUE
                }

                val dm = resources.displayMetrics
                val actionTypeLabel = when (selectedType) {
                    ScriptAction.ActionType.CLICK -> "點擊"
                    ScriptAction.ActionType.SWIPE -> "滑動"
                    ScriptAction.ActionType.WAIT -> "等待"
                    ScriptAction.ActionType.CONDITION -> "條件判斷"
                }
                val autoRemark = remark.ifBlank { "手動新增${actionTypeLabel} #${FloatingControlService.currentActions.size + 1} (${dm.widthPixels}x${dm.heightPixels})" }
                val newAction = ScriptAction(
                    type = selectedType,
                    screenWidth = dm.widthPixels,
                    screenHeight = dm.heightPixels,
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
                    remark = autoRemark,
                    runCondition = selectedRunCondition,
                    repeatCount = repeatCount,
                    conditionMode = selectedCondMode,
                    targetText = etTargetText.text.toString().trim(),
                    targetColor = etTargetColor.text.toString().trim().ifBlank { "#FF0000" },
                    colorTolerance = etColorTolerance.text.toString().toIntOrNull()?.coerceIn(0, 100) ?: 20,
                    onMatchAction = onMatchAct,
                    onMatchGotoStep = etMatchGotoStep.text.toString().toIntOrNull() ?: 1,
                    onMissAction = onMissAct,
                    onMissGotoStep = etMissGotoStep.text.toString().toIntOrNull() ?: 1
                )

                FloatingControlService.currentActions.add(newAction)
                updateActionCountFromService()
                FloatingControlService.instance?.refreshUI()
                Toast.makeText(this, "已新增動作", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)

        val alertDialog = builder.create()

        btnPickStart.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX1.text.toString())
            val curY = parseCoordinateString(etY1.text.toString())
            startCoordinatePicker(curX, curY) { x, y, _ ->
                etX1.setText(x.toInt().toString())
                etY1.setText(y.toInt().toString())
                alertDialog.show()
            }
        }

        btnPickColor.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX1.text.toString())
            val curY = parseCoordinateString(etY1.text.toString())
            startCoordinatePicker(curX, curY, isColorPick = true) { x, y, hex ->
                etX1.setText(x.toInt().toString())
                etY1.setText(y.toInt().toString())
                if (hex != null) {
                    etTargetColor.setText(hex)
                    Toast.makeText(this@MainActivity, "🎨 已成功取得座標 (${x.toInt()}, ${y.toInt()}) 顏色色碼: $hex", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@MainActivity, "⚠️ 無法讀取螢幕顏色（請確保無障礙服務「自動點擊助理」已在系統設定重新關閉再啟用以載入截圖權限）", Toast.LENGTH_LONG).show()
                }
                alertDialog.show()
            }
        }

        btnPickEnd.setOnClickListener {
            alertDialog.hide()
            val curX = parseCoordinateString(etX2.text.toString())
            val curY = parseCoordinateString(etY2.text.toString())
            startCoordinatePicker(curX, curY) { x, y, _ ->
                etX2.setText(x.toInt().toString())
                etY2.setText(y.toInt().toString())
                alertDialog.show()
            }
        }

        alertDialog.show()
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
