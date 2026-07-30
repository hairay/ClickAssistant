# 點擊助手 (Click Assistant)

Android 免 Root 連點工具 — 基於無障礙服務 (AccessibilityService) 實現自動點擊、滑動手勢與腳本錄製播放。
採用全新的 Slate（板岩灰）與 Royal Blue（皇家藍）高對比介面設計，操作流暢且兼顧極佳的易讀性。

---

## 🚀 核心功能特色

*   **✅ 免 Root** — 使用 Android 官方無障礙服務 API 執行點擊與滑動。
*   **✅ 雙向實時同步** — 主設定介面與側邊懸浮欄資料即時連動，無論是編輯、新增還是載入腳本皆能即時更新。
*   **✅ 高級執行邏輯與輪次條件** 🌟 — 支援為單一動作設定「執行輪次時機」（每一次 / 僅第1次 / 僅最後1次），以及「單一動作重複執行次數」，彈性構建初始化與收尾流程。
*   **✅ 步驟自訂備忘 (Action Remarks)** 🌟 — 支援為每個動作步驟手動加上註解（如「點擊確認」、「等待載入」），大幅提升複雜腳本的清晰度。
*   **✅ 座標視覺化選取 (Coordinate Picker)** 🌟 — 在新增或編輯動作時，提供「點選螢幕取得座標」按鈕，隱藏對話框直接於螢幕上點選即可自動填入點擊點。
*   **✅ 腳本 JSON 匯出/匯入 (Import & Export)** 🌟 — 一鍵將腳本打包成 JSON 格式並複製到剪貼簿，方便備份或分享給好友；亦可貼上代碼快速匯入腳本。
*   **✅ 精細化執行設定**：
    *   **點擊間隔**與**執行後延遲**設定
    *   **迴圈次數**（支援無限迴圈）與**迴圈間隔**時間
    *   **隨機偏移** — 點擊處自動加入隨機像素偏移，防範檢測機制
    *   **反偵測模式** — 自動加入微小延遲變化，模擬真人操作
*   **✅ 懸浮控制列** — 支援隨意拖曳，提供播放、停止、手動錄製、清除與快速關閉功能。
*   **✅ 整合簽名發布功能** — 內建發布金鑰配置，支援一鍵編譯簽名發布版本。

---

## 📱 系統需求

*   Android 7.0 (API 24) 以上。
*   需啟用 **無障礙服務（Accessibility Service）**（路徑：系統設定 → 輔助使用 → 已下載的應用程式 → 點擊助手）。
*   需授予 **懸浮視窗權限（Draw Overlays）**（路徑：系統設定 → 應用程式 → 點擊助手 → 顯示在其他應用程式上層）。

---

## 🛠️ 建置與打包方式

### 1. APK 輸出路徑
*   **除錯測試版 (Debug APK)**：
    *   編譯出的 APK 位在：`app/build/outputs/apk/debug/app-debug.apk`
*   **正式發布版 (Release APK)**：
    *   編譯出的已簽名 APK 位在：`app/build/outputs/apk/release/app-release.apk`

---

### 2. 編譯指令 (Gradle)

#### 🛠️ 編譯測試版 (Debug)
在專案根目錄下，開啟終端機（CMD 或 PowerShell）執行：
```powershell
.\gradlew.bat assembleDebug
```

#### 🔒 編譯已簽名正式版 (Release)
專案內建 `release.jks` 金鑰（別名 `clickkey`），簽章設定已於 [build.gradle.kts](file:///E:/Hairay/android/ClickAssistant/app/build.gradle.kts) 中配置完成。
若要編譯已簽名的 Release APK，請在根目錄執行：
```powershell
.\gradlew.bat assembleRelease
```

> ⚠️ **金鑰庫／金鑰密碼不寫入專案檔**，請於 `local.properties`（已 gitignore）設定下列兩個鍵，或透過同名環境變數提供：
> ```properties
> CLICKASSISTANT_STORE_PASSWORD=<您的金鑰庫密碼>
> CLICKASSISTANT_KEY_PASSWORD=<您的金鑰密碼>
> ```

---

## 📖 使用指南

### 1. 初次啟動與權限授予
1. 安裝並啟動 App。
2. 點選「授予懸浮視窗權限」，跳轉至系統設定頁面開啟開關。
3. 點選「啟用無障礙服務」，前往系統的「輔助使用/無障礙」設定，找到「點擊助手」並開啟服務。
4. 返回 App 主頁面，此時狀態應會自動更新並顯示為 **「✅ 已啟用」**。

### 2. 編輯與點選座標
*   **手動新增/編輯**：在主畫面動作清單下點選「新增動作」或直接點選清單項目。
*   **點選螢幕抓取座標**：在編輯視窗中，點擊 **「🎯 點選螢幕取得起點/終點座標」**，視窗將暫時隱藏。請直接在螢幕上點擊您的目標位置，手機會發出震動回饋並自動帶入 X、Y 座標。
*   **自訂備註**：在「步驟備忘」中輸入說明，以便清單閱讀。

### 3. 保活與穩定執行說明
當 App 被手動關閉或被系統後台清除（強行停止）時，**Android 系統安全機制會強制將無障礙開關關閉**。
若希望 App 長時間穩定運行，請進行以下設定：
1. 進入手機「最近任務」畫面，**下拉鎖定點擊助手 🔒**，防止一鍵清理。
2. 前往「手機設定 ➔ 應用程式管理 ➔ 點擊助手 ➔ 電池管理（省電策略）」，將其設定為 **「無限制（或不限制背景活動）」**。

---

## 📂 專案結構

```
ClickAssistant/
├── release.jks                   # 自我簽署的 Release 金鑰檔
├── app/
│   ├── build.gradle.kts          # App 建置設定與簽名配置 (Kotlin DSL)
│   └── src/main/
│       ├── AndroidManifest.xml    # 權限、元件與前景服務宣告
│       ├── java/com/clickassistant/
│       │   ├── model/
│       │   │   └── ScriptAction.kt       # 腳本動作與備忘模型 (支援 JSON 序列化)
│       │   ├── data/
│       │   │   └── ScriptRepository.kt   # 腳本 SharedPreferences 本地儲存層
│       │   ├── service/
│       │   │   ├── ClickAccessibilityService.kt  # 無障礙連點引擎與手勢執行器
│       │   │   └── FloatingControlService.kt     # 前景懸浮視窗控制服務
│       │   └── ui/
│       │       ├── MainActivity.kt       # 主設定畫面與同步邏輯 (整合螢幕選取)
│       │       └── ScriptActionAdapter.kt  # 動作清單適配器 (支援備註展示)
│       └── res/                          # 資源檔案 (含高對比主題配色)
```

## 📝 授權條款

本專案採用 [MIT License](LICENSE) 授權條款。
