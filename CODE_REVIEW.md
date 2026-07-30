# ClickAssistant 專案原始碼審核報告 (Code Review Report)

**專案名稱**: ClickAssistant (Android 自動點擊助理)
**最後審核時間**: 2026-07-29
**專案架構**: Single Gradle module (`:app`), Kotlin 1.9.22, AGP 8.2.0, ViewBinding, AccessibilityService gestures

---

## 📋 摘要 (Executive Summary)

本報告對 ClickAssistant 的全案原始碼進行了深入審核，評估範圍涵蓋手勢執行引擎、懸浮控制欄、UI 互動與對話框、ZNCC 圖像模板比對、動態數學表達式解析器及 JSON 腳本持久化儲存。

**初版審核 (2026-07-28)** 揭露的 5 個高風險與 5 個中風險問題已於目前程式碼**全數修復**（詳見「已修復項目」章節，並附目前程式碼位置作為佐證）。本版（2026-07-29）複審在確認前次修復之餘，另發現 1 個高風險（簽章密碼外洩）、2 個中風險與 5 個低風險議題，並已全數修復；`compileDebugKotlin` 編譯無警告、`testDebugUnitTest` 全綠。

---

## 📊 目前風險狀態 (Current Risk Status)

| 風險等級 | 待修數量 | 說明 |
| :--- | :---: | :--- |
| 🚨 **高風險 (Critical / High)** | **0** | 初版 5 項已修復；本版發現的 1 項（簽章密碼）已修復 |
| ⚠️ **中風險 (Medium)** | **0** | 初版 5 項已修復；本版發現的 2 項已修復 |
| 💡 **低風險 (Low)** | **0** | 初版 3 項已修復；本版發現的 5 項已修復 |

---

## ✅ 一、已修復項目（初版審核，已於目前程式碼驗證）

> 以下逐項列出初版揭示的問題及其目前的修復實作位置，作為迴歸確認。

### 高風險（已修復）

1. **非同步手勢執行缺乏 Completion 等待** → 已以 `awaitClickGesture` / `awaitSwipeGesture` 包裝 `suspendCancellableCoroutine`，等待 `onCompleted/onCancelled` 回呼後才返回；播放迴圈中每個手勢皆經 `withContext(Dispatchers.Main)` 懸挂等待，手勢不再重疊。`service/ClickAccessibilityService.kt:991`、`:1041`
2. **`AccessibilityNodeInfo` 未回收造成 IPC 資源耗盡** → 統一透過 `recycleNode()`（`try-finally`）回收所有走訪節點與 root；`scanCurrentScreenElements`、`searchInNodeTree`、`findTargetNodeOnScreen`、`getCurrentForegroundAppPackage` 皆已套用。`service/ClickAccessibilityService.kt:469`
3. **模板 Bitmap 快取多執行緒競爭與記憶體洩漏** → 改用 `LruCache(15)`，`entryRemoved` 自動回收被驅逐的 Bitmap，內部已同步。`service/ClickAccessibilityService.kt:756`
4. **GOTO 無限迴圈保護失效** → 改以單輪「實際執行總步數」計數（`MAX_STEPS_PER_LOOP = 2000`），不論是否連續跳轉皆列入計算，混合型 click+GOTO 迴圈無法繞過。`service/ClickAccessibilityService.kt:64`、`:186`
5. **`captureScreenBitmapSync()` 協程卡死** → 改用 `suspendCancellableCoroutine` 外包 `withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS = 3000)`，逾時或例外路徑一律回傳 `null`。`service/ClickAccessibilityService.kt:940`

### 中風險（已修復）

1. **`MathExpressionEvaluator` 產生 NaN/Infinity 使 `Path` 崩潰** → `eval()` 回傳前以 `sanitize()` 統一過濾為 `0.0`。`util/MathExpressionEvaluator.kt:46`
2. **GOTO 目標邊界檢查 `coerceIn(0, -1)` 崩潰** → `playActions()` 開頭即對 `actions.isEmpty()` 提早 return，後續 `coerceIn(0, actions.size - 1)` 必在合法區間。`service/ClickAccessibilityService.kt:144`
3. **SharedPreferences `commit()` 阻塞主執行緒** → `ScriptRepository.save()` 改用非同步 `apply()`。`data/ScriptRepository.kt:22`
4. **ZNCC 灰階陣列頻繁配置 (GC churn)** → `ImageMatcher` 導入螢幕像素/灰階 Buffer 重用池（單組借出/歸還，並發時各自配置），避免單次 ~20MB 重複配置。`util/ImageMatcher.kt:55`
5. **`min()` / `max()` 單引數誤算** → 單引數時直接回傳原值，不再被預設第二引數 `0.0` 影響。`util/MathExpressionEvaluator.kt:148`

### 低風險（已修復 / 可接受）

1. **點擊 Path 的 `+1f` 微移** → 保留（多數裝置對 1px 位移仍判為點擊，且能穩定觸發 `StrokeDescription`；影響極小）。
2. **`getRunningServices()` 棄用 API** → 已改以靜態狀態指標（`FloatingControlService.instance`）判斷服務是否運行。`ui/MainActivity.kt:424`
3. **`fromJson()` 浮點截斷** → 改以 `numToExpr()` 保留小數，並避免備註累積污染（見本版修復 #6）。

---

## 🛠 二、本版（2026-07-29）新發現並已修復項目

### 🚨 高風險（已修復）

#### N1. `README.md` 明碼公布簽章密碼
* **位置**: `README.md`（原第 58-60 行）
* **問題**: 金鑰庫與金鑰密碼 `clickassistant` 直接寫入受版控的 README，與 `build.gradle.kts:8-14`「密碼由 local.properties 或環境變數提供」的安全設計矛盾；`release.jks` 又在專案樹內，任何取得 repo 者即可簽出與官方相同身份的 APK。
* **修復**: 自 README 移除明文密碼，改指引使用者於 `local.properties`（已 gitignore）設定 `CLICKASSISTANT_STORE_PASSWORD` / `CLICKASSISTANT_KEY_PASSWORD` 或同名環境變數。

### ⚠️ 中風險（已修復）

#### N2. `awaitClickGesture` / `awaitSwipeGesture` 缺少逾時保護
* **位置**: `service/ClickAccessibilityService.kt:991`、`:1041`
* **問題**: 截圖路徑已有 `withTimeoutOrNull(3000)`，但手勢 await 完全沒有逾時。`dispatchGesture` 罕見地回傳 `true` 卻不回呼（OS 異常）時，播放協程會**永久懸掛於該步**，`MAX_STEPS_PER_LOOP` 與 `isPlaying` 皆無法挽救。
* **修復**: 兩個函式皆外包 `withTimeoutOrNull(GESTURE_TIMEOUT_MS = 5000)`，與截圖保護對稱；逾時後視為完成、續行下一步。

#### N3. `stopPlayback()` 的 `onProgress` 未切換至主執行緒
* **位置**: `service/ClickAccessibilityService.kt:413`
* **問題**: 播放迴圈內以 `withContext(Dispatchers.Main)` 呼叫 `onProgress`，但 `stopPlayback()` 直接 `onProgress?.invoke(0,0,0,0)`。該回調於 `FloatingControlService.kt:833` 更新 UI；若從 `onInterrupt` 等非主執行緒呼叫 `stopPlayback` 會跨執行緒動到 UI。
* **修復**: 改以 `mainHandler.post { onProgress?.invoke(0, 0, 0, 0) }` 統一派發至主執行緒；與取消後 `finally` 內 `onFinished`（同樣 post 至主）依 FIFO 順序不變。

### 💡 低風險（已修復）

#### N4. 非結構化協程（fire-and-forget）+ 截圖 swBitmap 洩漏
* **位置**: `service/ClickAccessibilityService.kt:734`、`:796`、`:944`
* **問題**: `capturePixelColorPublic` / `captureTemplatePublic` / 截圖成功後處理使用 `CoroutineScope(Dispatchers.X).launch` 而非服務 `scope`，服務銷毀時 `scope.cancel()` 管不到；其中截圖成功路徑若 continuation 已逾時失效，產出的 `swBitmap` 不會被回收。
* **修復**: 三處皆改為 `scope.launch(...)`；截圖成功路徑重構為：continuation 失效時仍關閉 `HardwareBuffer`，並對未取用的 `swBitmap` 主動 `recycle()`。

#### N5. `hardwareToSoftwareBitmap` 方法 3 資源未包 try-finally
* **位置**: `service/ClickAccessibilityService.kt:863`
* **問題**: 方法 3（HardwareRenderer + ImageReader）在 buffer 複製期間若拋例外，`ImageReader` / `HardwareRenderer` / `Image` 會洩漏。
* **修復**: 改以 `try / catch / finally` 結構，`finally` 必關閉 `acquiredImage`、`imageReader`、`hardwareRenderer`。

#### N6. `ScriptAction.fromJson` 對 `remark` 的副作用
* **位置**: `model/ScriptAction.kt:151`
* **問題**: 解析時會附加 `(WxH)` 到使用者備忘，parse 應為純轉換；round-trip 行為依賴 regex，且備註會被污染。
* **修復**: `remark` 維持原值（錄製時已內嵌解析度標記；螢幕解析度另有 `screenWidth`/`screenHeight` 欄位）。

#### N7. `ClickAccessibilityServiceManager.instance` 非 `@Volatile`
* **位置**: `service/FloatingControlService.kt:972`
* **問題**: 與同檔 `instance` 及 `MainActivity.instance`（皆 `@Volatile`）不一致；雖實務讀寫多在主執行緒，但跨執行緒可見性無保證。
* **修復**: 加上 `@Volatile`。

#### N8. 條件命中點擊不套用隨機偏移
* **位置**: `service/ClickAccessibilityService.kt:286`
* **問題**: `CLICK_MATCHED_TARGET` 直接用命中座標，與一般點擊（套用 `offset`）不一致，反偵測覆蓋有缺口。
* **修復**: 套用與一般點擊相同的 `offsets.getOrElse(index) { 0 }` 偏移。

---

## 🔎 三、持續觀察項目（非缺陷，供後續維護參考）

1. **`MainActivity.instance` 靜態 Activity 引用**: 已於 `onDestroy` 清空（`MainActivity.kt:148`）且為 `@Volatile`，屬可接受的正規模式；惟服務端回調仍以 `?.` 防 Null，無洩漏風險。
2. **`FloatingControlService.currentActions` 等 statics 為共享可變狀態**: 依現有呼叫慣例僅於主執行緒存取（見 `AGENTS.md`），目前無競爭；後續若新增背景呼叫端須嚴守此慣例。
3. **無限迴圈 (`loopCount <= 0`)**: 每輪有 `MAX_STEPS_PER_LOOP = 2000` 步數上限防單輪死循環，但跨輪可永續執行，屬使用者預期行為（設計如此）。
4. **`ScriptRepository.load()` 解析失敗靜默回傳 null**: `listAll()` 以 `mapNotNull` 跳過損壞腳本；單一損壞腳本不會使清單崩潰，但會被無聲隱藏。可考慮未來加入錯誤日誌或備份檔。

---

## 🧪 驗證方式

```powershell
.\gradlew.bat compileDebugKotlin testDebugUnitTest
```

- `compileDebugKotlin`: 通過，無警告。
- `testDebugUnitTest`: 通過（涵蓋 `MathExpressionEvaluator`、`ImageMatcher` ZNCC 核心、`CoordinateScaler`、`ScriptAction`/`ScriptConfig` JSON round-trip）。
- 手勢 / 截圖 / 懸浮欄 / 條件比對等執行期行為需於實機（已開啟無障礙 + 懸浮權限）驗證。

---

## 📝 變更檔案清單（2026-07-29 修復）

| 檔案 | 修復項目 |
| :--- | :--- |
| `README.md` | N1 |
| `service/ClickAccessibilityService.kt` | N2、N3、N4、N5、N8 |
| `service/FloatingControlService.kt` | N7 |
| `model/ScriptAction.kt` | N6 |
