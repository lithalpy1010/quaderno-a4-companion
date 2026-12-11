# Quaderno A4 Companion / Quaderno A4 助手 (v2.5.2)

> **Open-source native companion app for Fujitsu Quaderno A4 Gen 2 (`FMVDP41`) on Android, iPhone & iPad — with built-in Traditional Chinese (繁體中文), Simplified Chinese (简体中文), and English UI.**  
> **專為 Fujitsu Quaderno A4 Gen 2（`FMVDP41`）打造的 Android 與 iOS / iPadOS 原生伴侶 App，內建繁體中文／简体中文／English 即時多語切換。**

![License](https://img.shields.io/badge/License-MIT-green.svg)
![Version](https://img.shields.io/badge/Version-v2.5.2-blue.svg)
![Platforms](https://img.shields.io/badge/Platforms-Android%20%7C%20iOS%20%7C%20iPadOS-black.svg)
![Languages](https://img.shields.io/badge/Languages-繁體中文%20%7C%20简体中文%20%7C%20English-teal.svg)

---

## Screenshots / 介面預覽

| Connect & Pair / 連線 | Files & Search / 檔案 | Sync & Live Monitor / 同步 | Live Color Monitor / 彩色監控 | Web & EPUB Convert / 轉檔 |
| :---: | :---: | :---: | :---: | :---: |
| ![Connect](ios/screenshots/01_connect.png) | ![Files](ios/screenshots/03_files.png) | ![Sync](ios/screenshots/05_sync.png) | ![Monitor](ios/screenshots/06_live_monitor.png) | ![Convert](ios/screenshots/07_convert.png) |

---

## Core Features / 核心功能

- **Trilingual UI (繁體中文 / 简体中文 / English)** — Automatically follows system language (`Auto`) or switches instantly in-app from the **Connect** tab with zero restart.
- **Standalone Native Pairing (No PC App Needed)** — Direct Wi-Fi & Personal Hotspot discovery (`172.20.10.x` on iOS, hotspot subnet on Android), native 2048-bit Diffie-Hellman + RSA-2048 PIN pairing, Wake-on-LAN wake, remote screenshot, sleep timer, and Bluetooth helper.
- **Full File Manager & Cross-Language Search** — Search English, Traditional Chinese, Simplified Chinese, and Japanese filenames seamlessly (e.g. searching `陳浩基` matches `陈浩基`). Tap to open remotely on Quaderno (with 90s deep-sleep auto-open queue) or stream-download; long-press for multi-select Copy, Move (with overwrite warning), Rename, Delete, Properties, and multi-file/multi-folder/template upload.
- **Two-Way Sync & Background Schedule** — Two-way / upload-only / download-only sync with Android SAF folders or iOS **Files / iCloud Drive**, auto-backup to `.quaderno_backup`, and background Wi-Fi scheduling (`30 min` / `60 min` / `Never`).
- **Quaderno Live Color Monitor (彩色監控)** — View your real-time red/blue ink and colored highlighter strokes in full color on your phone or iPad! Includes keep-screen-on, pinch zoom & pan, double-tap reset, single-tap hide toolbar, 90° rotation, 0.5s / 1.0s / 2.0s intervals, PNG export, and automatic background power-saving.
- **Webpage & EPUB → A4 PDF (with Image Compression)** — Pre-validates URLs, loads lazy webpage images via smooth scroll sweep, extracts EPUB chapters/TOC/illustrations preserving original filename, and offers Grayscale (e-ink default) or Color image compression.
- **Handwritten Notes Extractor & Hyperlinked A4 Notebook Generator** — Extract Quaderno ink & highlight annotations into Markdown + PNGs (Obsidian-ready), and generate clickable hyperlinked yearly A4 digital notebooks (12 monthly calendars, 52 weekly planners, custom tabbed sections).

---

## Download & Install / 下載與安裝

Go to the **[Releases](../../releases)** page to download pre-built packages:

### Android
1. Download `QuadernoCompanion-v2.5.2.apk` (~15 MB, Android 8.0+ / API 26+).
2. Open the APK on your Android phone/tablet and allow installation from unknown sources.

### iPhone & iPad (iOS / iPadOS 16.0+ Universal)
1. Download `QuadernoCompanion-iOS-v2.5.2-unsigned.ipa`.
2. Sign & install using **[Sideloadly](https://sideloadly.io/)**, **AltStore**, **SideStore**, or **TrollStore** (free personal Apple ID works!).
3. On first launch:
   - Go to **Settings → General → VPN & Device Management** and trust your Apple ID certificate.
   - Go to **Settings → Privacy & Security → Developer Mode**, turn it ON, and reboot.
   - Allow **Local Network** permission when prompted so the app can discover your Quaderno.

---

## Repository Structure / 專案結構

```text
.
├── README.md                                  # Bilingual overview (this file)
├── LICENSE                                    # MIT License
├── .gitignore                                 # Android / Xcode / OS ignores
├── .github/workflows/build-and-release.yml    # Automated Android APK + iOS IPA CI & Release
├── android/                                   # Native Kotlin + Jetpack Compose Android project (v2.5.2)
│   ├── ReadMe.md                              # Android architecture & Gradle build guide
│   ├── Quaderno助手使用手冊.md                  # Illustrated Android user manual
│   └── app/...
└── ios/                                       # Native Swift + SwiftUI Universal iOS/iPadOS project (v2.5.2)
    ├── ReadMe.md                              # iOS architecture, 27 Swift files & Xcode/CI build guide
    ├── Quaderno助手使用手冊.md                  # Illustrated iOS/iPadOS user manual
    ├── QuadernoCompanion.xcodeproj/
    └── QuadernoCompanion/...
```

---

## Build from Source / 自行編譯

- **GitHub Actions (No Mac Required)**: Push to `main` or manually trigger **`Build & Release Quaderno A4 Companion`** under the **Actions** tab to build both `.apk` and `.ipa` automatically. Pushing a git tag (e.g. `v2.5.2`) automatically publishes both binaries to **GitHub Releases**.
- **Android (Local)**: See [`android/ReadMe.md`](android/ReadMe.md) (`gradle testDebugUnitTest assembleDebug`).
- **iOS / iPadOS (Local Mac + Xcode 15/16+)**: Open `ios/QuadernoCompanion.xcodeproj` in Xcode (zero external dependencies — no CocoaPods/SPM required!) and press Run (`⌘R`). See [`ios/ReadMe.md`](ios/ReadMe.md).

---

## Disclaimer / 免責聲明

This is an independent community open-source project and is not affiliated with, endorsed by, or supported by Fujitsu Client Computing Limited or Sony Corporation. Licensed under the [MIT License](LICENSE).
