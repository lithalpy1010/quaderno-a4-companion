# Quaderno A4 助手 iOS / iPadOS 版（v2.5.2）原始程式說明與編譯指南

本資料夾包含 **Quaderno A4 助手 iOS / iPadOS 版（v2.5.2，Build 17）** 的**全部原始程式碼、Xcode 專案檔、GitHub Actions 雲端自動編譯設定檔、圖文使用手冊與截圖**。

* **適用裝置**：iPhone & iPad Universal（iOS 16.0 / iPadOS 16.0 以上）
* **支援硬體**：Fujitsu Quaderno A4 Gen 2（`FMVDP41`）
* **技術架構**：100% 原生 **Swift 5.9 + SwiftUI + Apple 原生框架**（`CommonCrypto`、`Security`、`WebKit`、`PDFKit`、`CoreText`、`CoreImage`、`CoreBluetooth`、`Compression`、`BackgroundTasks`），**零第三方相依套件**（不需 CocoaPods 或外部 SPM），開啟即可編譯！
* **使用教學**：完整操作圖文說明請見同目錄下的 [`Quaderno助手使用手冊.md`](Quaderno助手使用手冊.md)。

---

## 一、母資料夾結構與各程式作用及功能總覽

```text
QuadernoCompanion-iOS-v2.5.2/
├── ReadMe.md                                        # 本檔案：原始碼總覽與完整編譯步驟
├── Quaderno助手使用手冊.md                           # 完整圖文使用手冊（附 9 張介面截圖）
├── screenshots/                                     # 使用手冊對應之 9 張高解析度介面截圖
├── project.yml                                      # XcodeGen 專案設定描述檔（備用重建 .xcodeproj）
├── .github/workflows/build-ios-ipa.yml              # GitHub Actions 雲端 macOS 自動編譯未簽章 .ipa 工作流程
├── QuadernoCompanion.xcodeproj/
│   ├── project.pbxproj                              # Xcode 專案檔（已含全 26 支 Swift 與資源設定）
│   └── xcshareddata/xcschemes/QuadernoCompanion.xcscheme  # 共用建置 Scheme（Release / Debug）
└── QuadernoCompanion/
    ├── Info.plist                                   # 系統權限、淺色介面鎖定、檔案關聯與裝置方向設定
    ├── Assets.xcassets/                             # AppIcon (1024×1024)、AccentColor 與 LaunchBg
    ├── QuadernoCompanionApp.swift                   # App 進入點、背景同步排程註冊與外部開啟接收
    ├── Models/
    │   ├── L10n.swift                               # 繁體中文／简体中文／English 即時多語切換引擎
    │   ├── QuadernoModels.swift                     # 核心資料結構定義
    │   └── SettingsStore.swift                      # 設定持久化、Keychain 金鑰庫與安全檔案讀寫
    ├── Protocol/
    │   ├── BigUInt.swift                            # 純 Swift 2048-bit 大數運算引擎
    │   ├── QuadernoCrypto.swift                     # DH-2048、PBKDF2、AES-CBC 與 RSA-2048 加解密
    │   ├── QuadernoClient.swift                     # Quaderno HTTP/HTTPS 原生 API 用戶端
    │   ├── QuadernoDiscovery.swift                  # Wi-Fi / 個人熱點掃描與 Wake-on-LAN 喚醒
    │   ├── MultilingualSearch.swift                 # 繁簡英日多語正規化搜尋引擎
    │   └── DeviceConnectivityHelpers.swift          # 藍牙 BLE 掃描與裝置連線輔助
    ├── Converter/
    │   ├── A4PdfRenderer.swift                      # CoreText 原生 A4 向量 PDF 排版引擎
    │   ├── WebToPdfConverter.swift                  # 網址預檢與 WKWebView 實貌多頁轉 PDF
    │   ├── EpubToPdfConverter.swift                 # 純 Swift ZIP 解壓與 EPUB 電子書轉 A4 PDF
    │   └── PdfCompressor.swift                      # PDF 圖片壓縮器（灰階預設／彩色）
    ├── Sync/
    │   └── CloudSyncEngine.swift                    # iOS 檔案／iCloud 雲碟雙向差異同步引擎
    ├── Notes/
    │   └── NotesExtractor.swift                     # 手寫筆跡與螢光筆自動擷取為 Markdown + PNG
    ├── Notebook/
    │   └── HyperlinkedNotebookGenerator.swift       # 超連結年度月／週曆與多章節 A4 筆記本產生器
    ├── ViewModel/
    │   └── QuadernoViewModel.swift                  # 全域狀態管理、背景任務協調與彩色監控輪詢
    └── Views/
        ├── ThemeAndControls.swift                   # 統一色彩主題、共用按鈕與系統檔案／分享選擇器
        ├── MainTabView.swift                        # 底部 6 頁籤主容器、進度列與黑底白字提示列
        ├── ConnectView.swift                        # 分頁 1：連線與配對、裝置資訊、截圖與憑證管理
        ├── FilesView.swift                          # 分頁 2：檔案管理、多語搜尋、多選操作與上傳
        ├── SyncView.swift                           # 分頁 3：資料夾同步、自動排程與彩色監控設定
        ├── LiveColorMonitorView.swift               # 全螢幕 Quaderno 彩色監控（頂端 7 純圖示列）
        ├── ConvertView.swift                        # 分頁 4：排版推播壓縮設定、網頁與 EPUB 轉檔
        ├── NotesView.swift                          # 分頁 5：手寫筆記與螢光筆擷取介面
        └── NotebookView.swift                       # 分頁 6：超連結數位筆記本產生器介面
```

---

## 二、各程式檔案詳細功能說明（全部 27 支 Swift + 設定檔）

### 1. 專案設定與建置檔
| 檔案路徑 | 作用與功能說明 |
| :--- | :--- |
| `QuadernoCompanion.xcodeproj/project.pbxproj` | Xcode 原生專案檔，設定 Swift 5.9、iOS 16.0 最低版本、iPhone/iPad Universal、Whole-Module Release 最佳化與全部 27 支 Swift 檔案索引。 |
| `QuadernoCompanion.xcodeproj/.../QuadernoCompanion.xcscheme` | 共用建置方案，確保本機 Xcode 與 GitHub Actions 命令列皆可直接識別 `QuadernoCompanion` Scheme。 |
| `project.yml` | XcodeGen 格式之專案規格檔，若日後新增檔案可用 `xcodegen generate` 重新生成專案。 |
| `.github/workflows/build-ios-ipa.yml` | GitHub Actions 雲端自動建置工作流程：在 `macos-15` Runner 上以 `xcodebuild` 編譯無簽章 Release `.app`、打包成 `QuadernoCompanion-iOS-v2.5.2-unsigned.ipa` 並上傳為可下載 Artifact（含 15 分鐘逾時與編譯錯誤摘要輸出）。 |
| `QuadernoCompanion/Info.plist` | 設定繁體中文／簡體中文／英語語系（`CFBundleLocalizations`）、`UIUserInterfaceStyle = Light`（確保所有系統彈窗在深色模式下仍清晰可讀）、區網／相簿／藍牙權限說明、ATS 區網 HTTPS 放行、背景抓取模式（`BGTaskScheduler`）以及 PDF／EPUB 開啟關聯。 |
| `QuadernoCompanion/Assets.xcassets/` | 存放 1024×1024 應用程式圖示（`AppIcon.png`）、品牌主題色（`AccentColor`）與啟動畫面背景色（`LaunchBg`）。 |

### 2. 進入點、多語系與資料模型層（App / Models）
| 檔案路徑 | 作用與功能說明 |
| :--- | :--- |
| `QuadernoCompanion/QuadernoCompanionApp.swift` | SwiftUI `@main` 進入點；負責向系統註冊 `BGTaskScheduler` 背景自動同步任務、鎖定淺色主題並處理外部「分享／開啟方式」傳入的網址或 PDF／EPUB 檔案。 |
| `QuadernoCompanion/Models/L10n.swift` | 繁體中文／简体中文／English 即時多語顯示引擎，預設自動偵測 iOS 系統語系，並支援於「連線」分頁內一鍵即時切換全 App 介面、彈窗與動態提示訊息（不需重啟）。 |
| `QuadernoCompanion/Models/QuadernoModels.swift` | 定義全 App 資料模型：`DiscoveredQuaderno`（探索裝置）、`PairingSession`、`PairingCredentials`、`DeviceStatus`（含空間 GB/%、電量、MAC）、`RemoteEntry`（檔案與資料夾含 ISO 時間轉換）、`CacheStats`、`NotebookSectionConfig`、`PdfCompressionMode` 等。 |
| `QuadernoCompanion/Models/SettingsStore.swift` | 統一管理使用者設定（`UserDefaults`）、透過 **iOS Keychain** 安全保存 RSA 私鑰與 `clientId`、管理 iOS 資料夾永久存取權限（Security-Scoped Bookmarks），並提供 `CoordinatedFileIO` 透過 `NSFileCoordinator` 安全讀寫 Google 雲端硬碟／iCloud 雲碟檔案。 |

### 3. Quaderno 通訊與安全協定層（Protocol）
| 檔案路徑 | 作用與功能說明 |
| :--- | :--- |
| `QuadernoCompanion/Protocol/BigUInt.swift` | 零相依純 Swift 任意精度無號大數運算庫（加、減、乘、除、模冪 `modPow`），專門支撐 RFC 3526 Group 14 2048-bit Diffie-Hellman 金鑰交換。 |
| `QuadernoCompanion/Protocol/QuadernoCrypto.swift` | 與 Sony Digital Paper / Fujitsu Quaderno Gen 2 原廠協定逐位元相容的密碼學實作：2048-bit DH 金鑰協商、二進位 PBKDF2-HMAC-SHA256、AES-128-CBC Key-Wrap/Unwrap（含 8-byte HMAC 驗證）、Security.framework RSA-2048 金鑰產生（自動包裝為 X.509 SPKI PEM）與 SHA256withRSA Nonce 簽章。 |
| `QuadernoCompanion/Protocol/QuadernoClient.swift` | 原生 `URLSession` 用戶端，信任 Quaderno 區網自簽憑證（HTTPS `:8443` / HTTP `:8080`）。實作兩階段 PIN 配對、無密碼 RSA 登入、狀態與空間／檔案大小字串容錯解析（`parseInt64`）、嚴格 RFC 3986（`/` → `%2F`）路徑查詢、精確 `Content-Length` Multipart 上傳、零 OOM 磁碟串流下載、複製／移動／重新命名／遞迴刪除與遠端截圖／開啟文件。 |
| `QuadernoCompanion/Protocol/QuadernoDiscovery.swift` | 讀取 iOS 網路介面（`en0` Wi-Fi 與 `bridge100` 個人熱點 `172.20.10.x`），並行掃描 `:8443` / `:8080` 埠口以自動尋找 Quaderno，並提供 UDP Wake-on-LAN（Magic Packet）喚醒封包發送。 |
| `QuadernoCompanion/Protocol/MultilingualSearch.swift` | 運用 Apple ICU（`CFStringTransform`）將繁體中文、簡體中文、全／半形字元、日文片假名與平假名正規化，實現繁簡英日跨語系即時模糊搜尋。 |
| `QuadernoCompanion/Protocol/DeviceConnectivityHelpers.swift` | 封裝 `CoreBluetooth` 附近藍牙裝置掃描（自動以 `★` 標記疑似 Quaderno 裝置）及輔助連線狀態管理。 |

### 4. 文件轉換與壓縮層（Converter）
| 檔案路徑 | 作用與功能說明 |
| :--- | :--- |
| `QuadernoCompanion/Converter/A4PdfRenderer.swift` | 使用 `UIGraphicsPDFRenderer` + `CoreText` 排版 A4（595×842 pt）電子紙向量 PDF：支援封面滿版、階層標題、目錄縮排、引言左色條、內嵌插圖、頁尾頁碼、`cg.textMatrix = .identity` 字形端正繪製與 `autoreleasepool` 低記憶體分頁。 |
| `QuadernoCompanion/Converter/WebToPdfConverter.swift` | 網頁轉 A4 PDF 引擎：先做網址格式、DNS 與 HTTP 404/5xx 預檢；過濾常見廣告追蹤網域；透過 `WKWebView` 展開 `data-src` / `loading="lazy"` 延遲圖片、分段捲動觸發下方圖片載入並等待載圖完成後，以 `webView.pdf(configuration:)` 輸出實貌 PDF 並精準裁切為標準多頁 A4。 |
| `QuadernoCompanion/Converter/EpubToPdfConverter.swift` | 內建零相依 ZIP 解壓器（`Compression` 框架 `COMPRESSION_ZLIB`），解析 `container.xml`、OPF Spine、封面、目錄（`<dl><dt>`）與內嵌插圖；預先編譯靜態 Regex 防止長篇小說卡頓，保留原始主檔名並僅針對圖片進行壓縮、文字維持純向量。 |
| `QuadernoCompanion/Converter/PdfCompressor.swift` | 基於 `PDFKit` + `CoreImage` 的圖片壓縮模組：提供單張插圖壓縮（供 EPUB 使用）與網頁多頁 150 DPI 灰階（預設）／彩色 JPEG 壓縮，並自動保證不會輸出比原檔更大的 PDF。 |

### 5. 同步、筆記擷取與數位筆記本層（Sync / Notes / Notebook）
| 檔案路徑 | 作用與功能說明 |
| :--- | :--- |
| `QuadernoCompanion/Sync/CloudSyncEngine.swift` | 比對本機／iCloud 雲碟資料夾與 Quaderno 遠端目錄的 PDF 修改時間，執行雙向／僅上傳／僅下載同步、覆蓋前自動備份至 `.quaderno_backup`、下載新版後自動觸發手寫筆記擷取，並回傳最新遠端列表即時更新檔案分頁。 |
| `QuadernoCompanion/Notes/NotesExtractor.swift` | 以 `PDFKit` 掃描 Quaderno PDF 內的手寫筆跡（`Ink`）與螢光筆標註（`Highlight`），自動匯出結構化 Markdown 摘要檔與標註頁 PNG 截圖至指定輸出資料夾。 |
| `QuadernoCompanion/Notebook/HyperlinkedNotebookGenerator.swift` | 產生全年 12 個月曆、52 週計畫與自訂多章節（康乃爾／5mm方格／橫線／點陣／會議紀錄）的 A4 PDF，透過 `PDFAnnotation` 寫入真實可點擊跳頁超連結。 |

### 6. 狀態管理與使用者介面層（ViewModel / Views）
| 檔案路徑 | 作用與功能說明 |
| :--- | :--- |
| `QuadernoCompanion/ViewModel/QuadernoViewModel.swift` | 全 App 核心狀態控制器（`ObservableObject`），統一協調配對、90 秒休眠喚醒開啟佇列、檔案 CRUD、背景執行緒（`Task.detached`）EPUB／網頁轉檔與即時章節進度、同步排程與彩色監控輪詢。 |
| `QuadernoCompanion/Views/ThemeAndControls.swift` | 定義統一電子紙色票（`AppPalette`）、綠底白字按鈕／選取標籤元件、檔案大小與日期格式化工具、iOS 分享表（`ActivityShareSheet`）、自動切換 `asCopy` 的系統檔案／資料夾選擇器（`DocumentPickerSheet`）與 Quaderno 目錄選擇器。 |
| `QuadernoCompanion/Views/MainTabView.swift` | App 主畫面框架：包含底部 6 頁籤（選中黑底白字）、依分頁切換的頂部／底部進度列、黑底白字 Toast 提示、分享表與全螢幕彩色監控入口。 |
| `QuadernoCompanion/Views/ConnectView.swift` | **分頁一（連線）**：頂部空間／連線／電量狀態列、IP 掃描、高對比淺色 PIN 配對輸入視窗、喚醒、藍牙連線、休眠設定、裝置資訊卡片、遠端截圖預覽（開啟／下載／關閉）、清除暫存與清除憑證。 |
| `QuadernoCompanion/Views/FilesView.swift` | **分頁二（檔案）**：深黑頂欄、青綠底線內嵌多語搜尋、麵包屑、單擊快捷視窗、長按青綠多選與底部 5 鍵深黑操作列、多檔／多資料夾／範本上傳與同名覆寫確認。 |
| `QuadernoCompanion/Views/SyncView.swift` | **分頁三（同步）**：同步資料夾與遠端目錄選擇、同步方式、自動備份與自動擷取開關、預覽與立即同步、背景 Wi-Fi 排程及最下方的 Quaderno 彩色監控設定卡片。 |
| `QuadernoCompanion/Views/LiveColorMonitorView.swift` | 全螢幕 **Quaderno 彩色監控**視窗：頂端單一 7 個純圖示圓鈕（局部放大、全螢幕自動重置滿版、旋轉 90°、暫停、儲存彩色 PNG、選擇資料夾、跳出）、雙指縮放與雙擊重置、單擊隱藏工具列、螢幕常亮與背景自動省電暫停。 |
| `QuadernoCompanion/Views/ConvertView.swift` | **分頁四（轉檔）**：最上方排版字體／自動推送／圖片壓縮設定卡片、空白 `https://` 網址輸入框（含一鍵清除 `✕`）與 EPUB 電子書轉檔卡片。 |
| `QuadernoCompanion/Views/NotesView.swift` | **分頁五（筆記）**：筆記輸出資料夾設定、單檔／批次擷取按鈕、擷取紀錄列表與 Markdown 即時預覽。 |
| `QuadernoCompanion/Views/NotebookView.swift` | **分頁六（範本）**：自動更新直排 3 年份選擇、標題設定、產生 PDF／產生並上傳按鈕及自訂章節紙張樣式編輯器。 |

---

## 三、完整編譯步驟

依照您是否有 Mac 電腦，以下提供**兩種完整編譯路線**：

### 路線 A：沒有 Mac？使用免費 GitHub Actions 雲端編譯 `.ipa`（最省事）

本專案已內建 `.github/workflows/build-ios-ipa.yml`，只需一個免費 GitHub 帳號即可於雲端 macOS 編譯完成：

1. **建立 GitHub 儲存庫**：
   * 登入 GitHub → 點右上角 **`+` → `New repository`** → 輸入名稱（例如 `quaderno-ios`）→ 建議選 **`Private`** → 點 **`Create repository`**。
2. **上傳完整原始碼**：
   * 將本資料夾解壓後的**所有內容**上傳至儲存庫根目錄（可使用 Git 或 GitHub 網頁上傳）：
     * 務必確認根目錄包含：`QuadernoCompanion/`、`QuadernoCompanion.xcodeproj/` 以及 **`.github/workflows/build-ios-ipa.yml`**。
     * *（提示：GitHub 網頁拖曳有時會忽略 `.github` 隱藏資料夾，若 Actions 頁籤沒看到工作流程，可在 GitHub 網頁點 `Add file → Create new file`，檔名輸入 `.github/workflows/build-ios-ipa.yml` 並貼入該檔內容。）*
3. **執行雲端編譯**：
   * 點上方 **`Actions`** 頁籤 → 左側選 **`Build Quaderno Companion iOS IPA (v2.5.2)`** → 點右側 **`Run workflow`**（或每次 Push 到 `main` 分支也會自動觸發）。
   * 實際編譯時間約 **30 秒～2 分鐘**；完成出現**綠色打勾**後，點進該筆紀錄，拉到最下方 **`Artifacts`** 下載 **`QuadernoCompanion-iOS-v2.5.2-unsigned-ipa`**。
4. **安裝到 iPhone / iPad（使用 Sideloadly）**：
   * 解壓下載檔取得 `QuadernoCompanion-iOS-v2.5.2-unsigned.ipa`。
   * 電腦安裝 **Sideloadly**（https://sideloadly.io/ ；Windows 需安裝網頁版 iTunes 與 iCloud）。
   * USB 連接 iPhone / iPad → 拖入 `.ipa` → 輸入 Apple ID → 點 **`Start`** 等待出現 **`Done`**。
   * 首次開啟前於裝置設定：**`設定 → 一般 → VPN 與裝置管理`** 信任憑證，並於 **`設定 → 隱私權與安全性 → 開發者模式`** 開啟開發者模式後重開機。

---

### 路線 B：使用本機 Mac + Xcode 15 / 16+ 編譯與安裝

#### 方法 1：Xcode 圖形介面編譯（適合直接安裝到自己的 iPhone / iPad）
1. 至 Mac App Store 免費安裝 **Xcode 15 或 Xcode 16+**，啟動一次完成必要元件安裝。
2. 解壓縮本資料夾，雙擊開啟 **`QuadernoCompanion.xcodeproj`**。
3. 點左側專案根節點 → 選擇 Target **`QuadernoCompanion`** → 切換至 **`Signing & Capabilities`** 分頁：
   * 勾選 **`Automatically manage signing`**。
   * **Team**：選擇您的 Apple ID（免費個人 Apple ID 即可直接安裝到自己的實機）。
   * **Bundle Identifier**：若出現名稱衝突提示，將 `com.quaderno.companion` 改為專屬名稱（如 `com.yourname.quaderno`）。
4. 用 USB 線連接 iPhone 或 iPad，於 Xcode 頂端裝置選單選取該實機，按 **`⌘R`（Run）** 即可自動編譯、簽章並安裝。

#### 方法 2：macOS 終端機 `xcodebuild` 打包未簽章 `.ipa`
在 Mac 終端機進入 `QuadernoCompanion-iOS-v2.5.2` 目錄後依序執行：

```bash
# 1. 編譯 Release 通用版 .app（支援 iPhone & iPad）
xcodebuild \
  -project QuadernoCompanion.xcodeproj \
  -scheme QuadernoCompanion \
  -configuration Release \
  -sdk iphoneos \
  -derivedDataPath build \
  CODE_SIGNING_ALLOWED=NO \
  CODE_SIGNING_REQUIRED=NO \
  CODE_SIGN_IDENTITY="" \
  SWIFT_TREAT_WARNINGS_AS_ERRORS=NO \
  clean build

# 2. 打包成未簽章 .ipa（可供 Sideloadly / AltStore / SideStore / TrollStore 安裝）
rm -rf Payload QuadernoCompanion-iOS-v2.5.2-unsigned.ipa
mkdir -p Payload
cp -R build/Build/Products/Release-iphoneos/QuadernoCompanion.app Payload/
zip -r -9 QuadernoCompanion-iOS-v2.5.2-unsigned.ipa Payload
ls -lh QuadernoCompanion-iOS-v2.5.2-unsigned.ipa
```

---

## 四、版本紀錄摘要（iOS / iPadOS v2.5.2）
* 完整對齊 Android v2.5.2 全部 6 大分頁與 **Quaderno 彩色監控**（頂端 7 純圖示列、全螢幕自動重置縮放滿版、背景省電）。
* 針對 iOS / iPadOS 實機實測最佳化：
  * 鎖定淺色系統介面（`UIUserInterfaceStyle = Light`）＋高對比 PIN 配對輸入視窗，徹底解決深色模式看不到 PIN 碼問題。
  * 完整解析 Quaderno 字串格式空間與檔案大小（`parseInt64`）及 RFC 3986（`%2F`）路徑編碼，修正 0 B 與同步 `40007` 衝突錯誤。
  * 移除 iPad 不支援之 NFC 按鈕並將「藍牙連線」左移對齊。
  * 網頁轉 A4 PDF 加入延遲載圖展開與自動捲動觸發，確保網頁下半部圖片完整呈現；預設網址留白。
  * EPUB 轉檔與檔案選擇器改用 `asCopy: true` + `NSFileCoordinator` + 背景執行緒分章節進度＋純向量文字＋單獨插圖壓縮＋`cg.textMatrix = .identity`，完整支援 Google 雲端硬碟選檔且長篇小說數秒完成不卡頓、文字端正清晰。
