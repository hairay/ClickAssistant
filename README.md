# 點擊助手 (Click Assistant)

Android 免 Root 連點工具 — 基於無障礙服務 (AccessibilityService) 實現自動點擊、滑動手勢與腳本錄製播放。

## 功能特色

- ✅ **免 Root** — 使用 Android 無障礙服務 API 執行手勢
- ✅ **自動點擊** — 在指定座標執行點擊，可設間隔時間
- ✅ **滑動手勢** — 支援滑動路徑錄製與回放
- ✅ **腳本錄製/播放** — 錄製操作後可重複播放
- ✅ **迴圈執行** — 設定執行次數或無限迴圈
- ✅ **隨機偏移** — 每次點擊加入隨機像素偏移，避免被偵測
- ✅ **反偵測模式** — 加入微小延遲變化，模擬真人操作
- ✅ **懸浮控制欄** — 側邊懸浮工具列，可拖曳移動
- ✅ **腳本儲存/載入** — 多組腳本可命名儲存

## 系統需求

- Android 7.0 (API 24) 以上
- 需開啟 **無障礙服務**（設定 → 輔助使用 → 點擊助手）
- 需授予 **懸浮視窗權限**（設定 → 應用程式 → 點擊助手 → 顯示懸浮視窗）

## 建置方式

### 方法一：Android Studio（推薦）

1. 開啟 Android Studio → **File** → **Open**
2. 選擇 `ClickAssistant/` 資料夾
3. 等待 Gradle 同步完成
4. 按 **Run** (▶) 按鈕安裝至手機

### 方法二：命令列

```bash
# 需要先設定 ANDROID_HOME 環境變數
export ANDROID_HOME=/path/to/android/sdk

# 除錯建置
./gradlew assembleDebug

# APK 產出在 app/build/outputs/apk/debug/
```

## 使用方式

### 第一次使用

1. 安裝後開啟 App
2. 點擊「授予懸浮視窗權限」前往設定開啟
3. 前往手機 **設定 → 輔助使用 → 點擊助手** 開啟服務
4. 返回 App，點擊「開啟懸浮控制欄」

### 建立自動點擊腳本

1. 在設定區調整 **點擊間隔**、**迴圈次數**
2. 開啟懸浮控制欄後，點擊 **⊕** 新增點擊點（預設在螢幕中央）
3. 或點擊 **●（錄製）** 按鈕開始錄製操作（需實作觸控攔截）
4. 點擊 **▶（播放）** 執行腳本
5. 可命名腳本並點擊 **儲存** 以便日後載入

## 專案結構

```
ClickAssistant/
├── app/
│   ├── build.gradle.kts          # App 建置設定
│   └── src/main/
│       ├── AndroidManifest.xml    # 權限與元件宣告
│       ├── java/com/clickassistant/
│       │   ├── model/
│       │   │   └── ScriptAction.kt       # 腳本資料模型
│       │   ├── data/
│       │   │   └── ScriptRepository.kt   # 腳本儲存層
│       │   ├── service/
│       │   │   ├── ClickAccessibilityService.kt  # 無障礙服務（手勢執行引擎）
│       │   │   └── FloatingControlService.kt     # 前景服務（懸浮控制欄）
│       │   └── ui/
│       │       └── MainActivity.kt       # 主畫面
│       └── res/                          # 資源檔
├── build.gradle.kts              # 根專案建置檔
├── settings.gradle.kts           # Gradle 設定
└── gradle/wrapper/               # Gradle Wrapper
```

## 技術說明

### 點擊原理

使用 `AccessibilityService.dispatchGesture()` API（Android 7.0+ 提供），不需 Root 權限即可在手機上執行點擊、滑動等手勢操作。

### 權限需求

| 權限 | 用途 |
|------|------|
| `BIND_ACCESSIBILITY_SERVICE` | 取得手勢執行能力 |
| `SYSTEM_ALERT_WINDOW` | 顯示懸浮控制欄 |
| `FOREGROUND_SERVICE` | 保持懸浮控制欄不被系統回收 |

### 限制

- 兩指縮放（Pinch）因 `GestureDescription` API 限制，實作較複雜，目前未完整支援
- 觸控錄製需額外 overlay 攔截觸控事件，本版本提供框架但需配合實作
- 部分中國品牌手機（如小米、OPPO）對懸浮視窗有額外限制，需手動在安全中心允許

## License

MIT
