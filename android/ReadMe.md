# Quaderno A4 助手（Quaderno Companion）v2.5.2 原始碼說明與編譯指南

本資料夾包含 **Quaderno A4 助手 v2.5.2（`versionCode = 17`）** 的完整 Android 原生專案原始碼（Kotlin + Jetpack Compose + Material 3）、單元測試與使用手冊。

- **Application ID**：`com.quaderno.companion`
- **最低支援版本**：Android 8.0（API 26）
- **目標編譯版本**：Android 15（`compileSdk = 35` / `targetSdk = 35`）
- **建置工具**：Gradle 8.8 / Android Gradle Plugin 8.5.2 / Kotlin 2.0.20 / JDK 17–21
- **使用手冊**：請參閱同目錄下的 [`Quaderno助手使用手冊.md`](Quaderno助手使用手冊.md)（含完整操作截圖於 `screenshots/`）

---

## 一、專案目錄結構與各程式檔案功能說明

```text
Quaderno-Companion-v2.5.2/
├── ReadMe.md                         # 本技術文件（程式架構與 APK 編譯完整步驟）
├── Quaderno助手使用手冊.md             # 完整圖文使用手冊
├── screenshots/                      # 使用手冊附圖（01_connect.png ~ 08_notebook.png）
├── build.gradle.kts                  # 根專案 Gradle 外掛版本定義（AGP 8.5.2 / Kotlin 2.0.20）
├── settings.gradle.kts               # 專案模組宣告（:app）與 Maven 倉庫設定
├── gradle.properties                 # JVM 記憶體（-Xmx3072m）與 AndroidX 設定
└── app/
    ├── build.gradle.kts              # App 模組設定、版本號（2.5.2）與相依套件清單
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml   # 權限宣告、Activity 入口、Share Intent 與 FileProvider
        │   ├── res/                  # 圖示、字串、主題與 FileProvider 路徑設定
        │   └── java/com/quaderno/companion/
        │       ├── QuadernoApp.kt
        │       ├── MainActivity.kt
        │       ├── i18n/             # 繁體中文／简体中文／English 多語系引擎
        │       ├── data/
        │       ├── protocol/
        │       ├── sync/
        │       ├── converter/
        │       ├── notes/
        │       ├── notebook/
        │       └── ui/
        └── test/java/com/quaderno/companion/  # JUnit 單元測試
```

### 1. 應用程式入口、多語系與架構層

| 檔案路徑 | 作用與功能說明 |
| --- | --- |
| `app/src/main/java/com/quaderno/companion/QuadernoApp.kt` | 自訂 `Application` 類別：啟動時呼叫 `WebView.enableSlowWholeDocumentDraw()` 支援多頁網頁視覺繪製，並初始化 `PDFBoxResourceLoader`。 |
| `app/src/main/java/com/quaderno/companion/MainActivity.kt` | 主畫面入口 `ComponentActivity`：建置 6 個底部頁籤導覽（選取頁籤黑底白字）、頂部／底部進度提示列（「連線」分頁進度一律移至下方）、黑底白字 `SnackbarHost`，並解析由瀏覽器或外部檔案管理器傳入的 `ACTION_SEND` / `ACTION_SEND_MULTIPLE` 分享 Intent。 |
| `app/src/main/java/com/quaderno/companion/i18n/AppI18n.kt` | 繁體中文／简体中文／English 即時多語系顯示引擎（Compose 響應式狀態）：支援自動跟隨系統語系（`Auto`）以及於「連線」分頁即時切換全介面、彈窗與動態提示訊息。 |
| `app/src/main/java/com/quaderno/companion/data/SettingsStore.kt` | 以 `SharedPreferences` 持久化儲存所有本機設定：介面語言、Quaderno IP、MAC、藍牙位址、`client_id` 與 RSA 私鑰、離線檔案清單快取、同步資料夾 URI 與排程週期、轉檔字體大小／推播開關／PDF 壓縮模式（預設灰階）、彩色監控更新頻率與儲存資料夾、以及筆記本章節設定。 |

### 2. Quaderno 通訊協定與裝置連線層（`protocol/`）

| 檔案路徑 | 作用與功能說明 |
| --- | --- |
| `protocol/QuadernoClient.kt` | Quaderno A4 Gen 2 原生 HTTPS REST 用戶端（Port 8443 / 8080，免原廠 App）：實作兩階段 PIN 配對、RSA 挑戰認證、取得裝置狀態與電量／空間、檔案與資料夾樹列舉、**64 KB 零 OOM 串流上傳與下載**（自動計算 `Content-Length` 避免 HTTP 411）、建立／複製／移動／重新命名／遞迴刪除、遠端開啟指定頁碼、設定自動休眠時間、時間同步與全彩螢幕截圖（`/system/controls/screen_shot2?query=jpeg`）。 |
| `protocol/QuadernoCrypto.kt` | 實作 Quaderno 配對與認證所需的 RSA-2048 金鑰產生、PEM 編解碼與 SHA-256 數位簽章。 |
| `protocol/QuadernoDiscovery.kt` | 區域網路與**手機熱點（Hotspot）**自動探索引擎：整合 mDNS/NSD 服務發現與熱點子網段並行 TCP 8443/8080 探測，免手動查 IP 即可快速找到 Quaderno。 |
| `protocol/WakeHelper.kt` | 休眠喚醒工具：發送 Wake-on-LAN（WoL）UDP Magic Packet 並進行 HTTPS 連接埠喚醒探測。 |
| `protocol/QuadernoNfcHelper.kt` | Android NFC Reader Mode 標籤解析器：感應 Quaderno 機身 NFC 標籤並提取 Tag ID、藍牙位址與網路資訊，協助快速喚醒連線。 |
| `protocol/QuadernoBluetoothHelper.kt` | Android 藍牙權限檢查、掃描附近裝置、識別 Quaderno 裝置並發起系統藍牙配對。 |
| `protocol/MultilingualSearch.kt` | 繁體中文／簡體中文互通轉換表＋英文大小寫＋日文全半形正規化搜尋引擎，讓「檔案」分頁可用任一語言快速精準搜尋檔名。 |

### 3. 同步引擎與背景排程（`sync/`）

| 檔案路徑 | 作用與功能說明 |
| --- | --- |
| `sync/CloudSyncEngine.kt` | 實作手機 SAF 本機／雲端資料夾與 Quaderno 遠端目錄的**雙向／僅上傳／僅下載**差異比對與串流同步、覆蓋前自動備份至 `.quaderno_backup`、下載後自動觸發手寫筆記擷取，並於同步結束時回傳最新 `latestRemoteEntries` 讓「檔案」分頁即時更新。 |
| `sync/AutoSyncWorker.kt` | 基於 Android `WorkManager` 的背景 Wi-Fi 排程同步工作器（支援 30 分鐘、60 分鐘與永不），限定僅在連上 Wi-Fi 網路時執行以節省行動數據與電量。 |

### 4. 網頁與電子書轉檔及 PDF 壓縮引擎（`converter/`）

| 檔案路徑 | 作用與功能說明 |
| --- | --- |
| `converter/WebToPdfConverter.kt` | **網址驗證＋實貌網頁轉 A4 PDF 引擎**：(1) 先驗證網址格式、DNS 網域解析與 HTTP 404/5xx，不存在即拋出 `UrlNotFoundException` 中止轉檔；(2) 以單頁高度 Activity 附掛 Chromium `WebView` 逐頁捲動繪製多頁 A4 `PdfDocument`，內建廣告／追蹤器攔截與每頁讓出主執行緒機制，杜絕大型新聞網站（如中時）ANR，並於 `Dispatchers.IO` 輸出 PDF；(3) 備援 Jsoup 文章擷取引擎。 |
| `converter/EpubToPdfConverter.kt` | EPUB 電子書解析與轉檔引擎：完整解析 OPF spine、遞迴遍歷 DOM（支援 `<svg><image>` 封面、`<dl><dt>` 目錄、標題、段落、引用與插圖），保留原始主檔名並交由 `A4PdfRenderer` 排版為 A4 PDF。 |
| `converter/A4PdfRenderer.kt` | 使用 Android 原生 `PdfDocument` 與 `StaticLayout` 排版 A4（595×842 pt）電子紙最佳化 PDF，原生完整支援系統繁體中文字體（零字體體積膨脹），內建封面頁、目錄樣式、分頁與頁尾頁碼。 |
| `converter/PdfCompressor.kt` | 基於 `pdfbox-android` 的 PDF 圖片智慧壓縮器：維持向量文字 100% 銳利無損，遞迴壓縮內嵌 `PDImageXObject`（支援 **灰階壓縮（預設，150 DPI A4 電子紙最佳化）** 與 **彩色壓縮**），內建資源去重、透明底白化防黑框與不膨脹保護（壓縮未變小自動保留原檔）。 |

### 5. 手寫筆記擷取與超連結範本產生器（`notes/`、`notebook/`）

| 檔案路徑 | 作用與功能說明 |
| --- | --- |
| `notes/NotesExtractor.kt` | 以 `pdfbox-android` 解析 Quaderno 產出的 PDF 註解（Highlight 螢光筆、Ink 手寫筆跡、Text 註記），搭配 Android `PdfRenderer` 擷取標註頁面 PNG，輸出結構化 Markdown（`.md`）與圖檔至使用者指定的 SAF 資料夾。 |
| `notebook/HyperlinkedNotebookGenerator.kt` | 程式化產生 A4 超連結數位筆記本 PDF：自動繪製指定年份的 12 個月曆、52 週計畫頁、各章節底紋（康乃爾／5mm方格／橫線／點陣／會議紀錄）與右側索引標籤，並嵌入可點擊跳頁的原生 PDF `PDAnnotationLink`。 |

### 6. 介面與狀態管理（`ui/`）

| 檔案路徑 | 作用與功能說明 |
| --- | --- |
| `ui/QuadernoViewModel.kt` | 全域 `AndroidViewModel` 與單一不可變狀態容器 `UiState`：協調配對連線、斷線狀態重置、檔案瀏覽／批次複製移動刪除／系統分享上傳、深度休眠 90 秒自動開啟佇列、同步與即時更新清單、網頁／EPUB 轉檔與背景壓縮、筆記擷取、範本產生、以及 **Quaderno 彩色監控** 連線輪詢、背景省電與 SAF 存檔。 |
| `ui/FileFormatters.kt` | 檔案大小（B／KB／MB／GB）與日期字串格式化工具。 |
| `ui/PdfThumbnailCache.kt` | 以 Android `PdfRenderer` 在背景產生並快取 PDF 封面縮圖，支援從本機檔案或 `Uri` 建立縮圖與一鍵清除快取。 |
| `ui/theme/Theme.kt` | 統一的電子紙簡潔亮色 Material 3 佈景主題（`QuadernoTheme`）。 |
| `ui/screens/CommonControls.kt` | 共用元件：高對比 `AppSwitch`、綠底白字 `GreenSelectableButton` / `GreenSelectableChip`、淡色提示常數 `SubtleHintColor` 與自繪向量圖示（資料夾、電池、儲存空間、上層目錄等）。 |
| `ui/screens/ConnectScreen.kt` | **「連線」分頁 UI**：頂部空間／連線／電量狀態列、IP 掃描與配對控制、NFC／藍牙／休眠設定對話框、裝置資訊卡、遠端截圖預覽（開啟／下載／關閉）、清除暫存與桌面捷徑釘選。 |
| `ui/screens/FilesScreen.kt` | **「檔案」分頁 UI**：深色頂部工具列、青綠底線內嵌多語搜尋、麵包屑導覽、PDF 封面清單、單擊快捷視窗、多選青綠列、複製／移動目標資料夾選擇與覆寫衝突提醒對話框。 |
| `ui/screens/FileActionComponents.kt` | 「檔案」分頁專用子元件：選取模式深色底部操作列（複製／移動／重新命名／刪除／屬性）與多資料夾上傳選擇對話框（含取消／清除／開始）。 |
| `ui/screens/SyncScreen.kt` | **「同步」分頁 UI**：SAF 同步資料夾與放大鏡 Quaderno 資料夾選擇、同步方式、背景排程設定、同步紀錄，以及最下方的 **「Quaderno 彩色監控」** 設定與啟動卡片。 |
| `ui/screens/LiveColorMonitorDialog.kt` | **Quaderno 彩色監控全螢幕 UI**：實作螢幕常亮（`FLAG_KEEP_SCREEN_ON`）、雙指縮放拖曳與雙擊重置、單擊隱藏工具列、頂端單一 7 個純圖示工具列（局部放大、全螢幕自動重置縮放與隱藏系統列、旋轉 90°、暫停／繼續、儲存彩色 PNG、選擇資料夾、跳出）及生命週期背景自動省電。 |
| `ui/screens/ConvertScreen.kt` | **「轉檔」分頁 UI**：字體大小（10–36 pt + 自訂框）、自動推送開關（預設關閉清空，開啟改為必填放大鏡目標資料夾）、PDF 圖片壓縮開關與灰階／彩色模式、網址輸入（固定 `https://`＋清除鍵）與 EPUB 選檔按鈕。 |
| `ui/screens/NotesScreen.kt` | **「筆記」分頁 UI**：筆記輸出資料夾設定、單檔擷取與批次掃描按鈕、擷取紀錄與 Markdown 預覽。 |
| `ui/screens/NotebookScreen.kt` | **「範本」分頁 UI**：自動更新直排 3 年份選擇、標題設定、自訂章節版型卡片與產生 PDF／產生並上傳按鈕。 |

### 7. 資源檔與單元測試

| 檔案路徑 | 作用與功能說明 |
| --- | --- |
| `app/src/main/AndroidManifest.xml` | 宣告網路、Wi-Fi、Multicast、NFC、藍牙權限、主啟動器 Activity、系統分享接收過濾器與 `FileProvider`。 |
| `app/src/main/res/xml/file_paths.xml` | 定義 `FileProvider` 可安全分享的暫存與檔案目錄。 |
| `app/src/main/res/values/{strings,colors,themes}.xml` | App 顯示名稱（`Quaderno 助手`）、啟動器色彩與無 ActionBar 主題。 |
| `app/src/main/res/{drawable,mipmap-anydpi-v26}/*` | Android Adaptive Launcher 應用程式圖示。 |
| `app/src/test/.../EpubToPdfConverterTest.kt` | 驗證 EPUB 封面、目錄與章節解析及檔名保留。 |
| `app/src/test/.../PdfCompressorTest.kt` | 驗證 PDF 壓縮模式預設值與異常位元組安全回退。 |
| `app/src/test/.../WebUrlValidationTest.kt` | 驗證無效與不存在網址格式於轉檔前即時攔截。 |
| `app/src/test/.../MultilingualSearchTest.kt` | 驗證繁／簡／英／日多語檔名搜尋比對邏輯。 |
| `app/src/test/.../QuadernoCryptoTest.kt` | 驗證 RSA-2048 金鑰產生與簽章驗章。 |
| `app/src/test/.../QuadernoDiscoveryTest.kt` | 驗證熱點與區網 IP 網段推算邏輯。 |
| `app/src/test/.../WakeHelperTest.kt` | 驗證 Wake-on-LAN Magic Packet 封包組裝。 |
| `app/src/test/.../FileFormattersTest.kt` | 驗證檔案大小與日期格式化。 |

---

## 二、編譯成 APK 的完整步驟

### 方法 A：使用 Android Studio（推薦，最簡單，支援 Windows / macOS / Linux）

1. **安裝環境**
   - 下載並安裝最新版 **Android Studio**（Ladybug / 2024.2 以上，內建 JDK 17/21 與 Gradle）。
   - 開啟 Android Studio → `Settings / Preferences` → `Languages & Frameworks` → `Android SDK`：
     - 勾選安裝 **Android 15.0 (API Level 35)** SDK Platform。
     - 切到 `SDK Tools` 分頁，勾選安裝 **Android SDK Build-Tools 35.0.0** 與 **Android SDK Platform-Tools**。
2. **匯入專案**
   - 解壓縮或下載本母資料夾 `Quaderno-Companion-v2.5.2/`。
   - 開啟 Android Studio → 點選 **Open** → 選擇 `Quaderno-Companion-v2.5.2` 資料夾。
   - 等待 Android Studio 自動執行 Gradle Sync 並下載相依套件（首次需連網，約 1～3 分鐘；Android Studio 會自動產生 `local.properties` 指向您的本機 Android SDK）。
3. **執行單元測試（選用但建議）**
   - 於上方工具列或 Terminal 執行 `testDebugUnitTest`，確認所有測試均為綠燈通過。
4. **編譯 Debug APK（直接安裝測試）**
   - 點選上方選單 **`Build` → `Build Bundle(s) / APK(s)` → `Build APK(s)`**。
   - 編譯完成後點擊右下角提示中的 **`locate`**，即可取得 APK：
     ```text
     app/build/outputs/apk/debug/app-debug.apk
     ```
   - 產出大小約 **15 MB**，可直接複製至手機安裝（或使用 USB 偵錯直接點選 ▶ Run 安裝至手機）。
5. **編譯正式簽章 Release APK（進階）**
   - 點選 **`Build` → `Generate Signed Bundle / APK...`** → 選擇 **`APK`**。
   - 建立或選擇您自己的 `.jks` 金鑰庫（Keystore），填寫密碼與別名後選擇 **`release`** 變體即可產出正式簽章 APK：
     ```text
     app/build/outputs/apk/release/app-release.apk
     ```

---

### 方法 B：使用命令列（CLI）編譯（Linux / macOS / Windows PowerShell）

#### 步驟 1：確認環境變數與工具版本
需安裝：
- **JDK 17 或 JDK 21**（`java -version` 確認）
- **Gradle 8.8+**（`gradle -v` 確認）
- **Android SDK**（含 `platforms;android-35` 與 `build-tools;35.0.0`）

設定 `ANDROID_HOME`（若使用自備 SDK）：
- **Linux / macOS**：
  ```bash
  export ANDROID_HOME="$HOME/Android/Sdk"
  # 或於專案根目錄建立 local.properties：
  echo "sdk.dir=$ANDROID_HOME" > local.properties
  ```
- **Windows (PowerShell)**：
  ```powershell
  $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
  "sdk.dir=$($env:ANDROID_HOME -replace '\\','\\')" | Out-File -Encoding ascii local.properties
  ```

若尚未安裝 API 35 SDK 元件，可使用 `sdkmanager` 安裝：
```bash
sdkmanager --licenses
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
```

#### 步驟 2：執行單元測試並編譯 Debug APK
進入 `Quaderno-Companion-v2.5.2` 目錄執行：
```bash
gradle testDebugUnitTest assembleDebug --no-daemon --console=plain
```
編譯成功後，APK 位於：
```text
app/build/outputs/apk/debug/app-debug.apk
```

#### 步驟 3：驗證 APK 簽章與版本資訊（選用）
```bash
# 檢查 APK 檔案大小（應約 15 MB）
ls -lh app/build/outputs/apk/debug/app-debug.apk

# 驗證 APK 簽章
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose app/build/outputs/apk/debug/app-debug.apk

# 檢查版本號（versionCode='17' versionName='2.5.2'）
"$ANDROID_HOME/build-tools/35.0.0/aapt2" dump badging app/build/outputs/apk/debug/app-debug.apk | head -n 5
```

#### 步驟 4：透過 USB（ADB）直接安裝至手機（選用）
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

#### 步驟 5：命令列編譯並簽章 Release APK（選用）
```bash
# 1. 編譯未簽章 Release APK
gradle assembleRelease --no-daemon

# 2. 若尚未建立簽章金鑰，產生一組 .jks 金鑰（妥善保存密碼與檔案）
keytool -genkeypair -v -keystore my-release-key.jks \
  -keyalg RSA -keysize 2048 -validity 10000 -alias quaderno

# 3. 對齊（zipalign）並以 apksigner 進行 v2 簽章
"$ANDROID_HOME/build-tools/35.0.0/zipalign" -p -f 4 \
  app/build/outputs/apk/release/app-release-unsigned.apk \
  app-release-aligned.apk

"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign \
  --ks my-release-key.jks --ks-key-alias quaderno \
  --out QuadernoCompanion-v2.5.2-release.apk \
  app-release-aligned.apk
```

---

## 三、主要第三方相依套件

| 套件 | 版本 | 用途 |
| --- | --- | --- |
| Jetpack Compose BOM + Material 3 | `2024.09.03` | 全套原生宣告式 UI 與 Material 3 元件（僅引用 `material-icons-core` 控制 APK 體積 < 20 MB） |
| `androidx.work:work-runtime-ktx` | `2.9.1` | 背景 Wi-Fi 自動排程同步 |
| `androidx.documentfile:documentfile` | `1.0.1` | Android SAF 資料夾存取（同步、多資料夾上傳、筆記輸出、彩色圖檔儲存） |
| `com.squareup.okhttp3:okhttp` | `4.12.0` | Quaderno HTTPS 串流通訊與網址存在性探測 |
| `org.jsoup:jsoup` | `1.18.1` | HTML / EPUB XHTML DOM 結構解析 |
| `com.tom-roush:pdfbox-android` | `2.0.27.0` | PDF 圖片壓縮、手寫筆跡／螢光筆擷取與超連結筆記本產生 |
| `junit:junit` | `4.13.2` | 本機 JVM 單元測試 |
