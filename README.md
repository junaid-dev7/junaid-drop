<div align="center">

<img src="assets/icon.png" alt="Junaid Drop icon" width="160" />

# Junaid Drop

**Fast, private file transfer between Android, iPhone, and desktop — over your local Wi-Fi, with no cloud, no cables, and no account.**

![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-green)
![Version](https://img.shields.io/badge/version-0.6-blue)
![License](https://img.shields.io/badge/license-MIT-lightgrey)
![Kotlin](https://img.shields.io/badge/language-Kotlin-purple)

</div>

---

## Overview

Junaid Drop turns an Android phone into a small, secure file-transfer hub on your
local network. The Android app starts a lightweight HTTP server on the phone;
any other device on the same Wi-Fi network — an iPhone, another Android phone,
or a desktop/laptop — simply opens a link in its browser to send files to the
Android phone or download files from it.

Nothing is uploaded to the internet. There is no cloud storage, no sign-up,
and no third-party service involved: files move directly between your devices
over your own Wi-Fi or hotspot, at local-network speed.

Junaid Drop was built to solve a real everyday problem: moving photos, videos,
and documents between an iPhone and an Android phone, where AirDrop does not
work across platforms and cables cannot transfer files directly.

## Features

- **Cross-platform by design** — Android ↔ iPhone, Android ↔ Android, and
  Android ↔ desktop/laptop. The receiving/sending device needs only a web
  browser (Safari, Brave, Chrome, etc.); nothing to install on iPhone or PC.
- **Professional SHAREit-style interface** — large SEND and RECEIVE actions,
  clean cards, dark gradient theme, and a custom app icon.
- **Background transfer** — transfers run inside an Android foreground service
  with a persistent notification, wake lock, and Wi-Fi lock, so they keep
  going when the app is in the background or the screen is off.
- **Bulk transfer** — select 1,000–2,000 items at once. An upload queue sends
  4 files in parallel, one file per request, with live progress percentage
  and transfer speed. The web page shows only count, total size, and progress,
  so it never freezes while handling huge selections.
- **Original quality, no conversion** — HEIC/HEIF photos and MOV/HEVC videos
  are accepted and saved byte-for-byte exactly as received. No recompression,
  no format conversion on the Android side.
- **Fast iPhone picker** — dedicated "Choose Photos / Videos (Original)" and
  "Choose Files" buttons with correct `accept` types, so iOS opens the fast
  photo picker directly instead of slowly scanning all files. Upload starts
  automatically as soon as files are selected.
- **Save to Photos on iPhone** — photos and videos shared from Android show a
  preview with a **Save to Photos** button that opens the iOS share sheet
  (Save Image / Save Video), plus long-press-to-save support.
- **Token-secured sessions** — every transfer session generates a fresh random
  secret token embedded in the link. Requests without the correct token are
  rejected with HTTP 403.
- **English / Hindi interface** — one-tap language toggle, remembered between
  sessions. Professional English labels by default.
- **No root required** — works on any Android 8.0+ phone, stock or custom ROM.

## How It Works

### Architecture

```
┌─────────────────────────────┐         Local Wi-Fi / Hotspot        ┌──────────────────────────────┐
│        Android phone        │  ◄────────────────────────────────►  │  iPhone / Android / Desktop  │
│                             │      HTTP on port 8765               │                              │
│  Junaid Drop app            │      http://192.168.x.x:8765/?t=…    │  Any web browser             │
│  ├─ Foreground Service      │                                      │  (Safari, Brave, Chrome…)    │
│  │   └─ HTTP server         │                                      │                              │
│  ├─ Upload queue (×4)       │                                      │  Upload page + download list │
│  └─ Downloads/JunaidDrop/   │                                      │  Save to Photos button       │
└─────────────────────────────┘                                      └──────────────────────────────┘
```

1. **Foreground service HTTP server** — When you tap RECEIVE (or pick files
   with SEND), the app starts an Android foreground service
   (`TransferService`) that hosts a small hand-written HTTP server
   (`WifiTransfer`) on port **8765**. Running as a foreground service with a
   notification, wake lock, and Wi-Fi lock keeps transfers alive in the
   background and with the screen off.
2. **Token-secured local link** — Each session generates a fresh random token.
   The app displays a link such as `http://192.168.1.5:8765/?t=<token>`. The
   server checks the token on every request and rejects anything else
   (HTTP 403). The server runs only while you have explicitly started it, and
   stops when you tap **Stop Transfer** (in the app or the notification).
3. **Browser client** — The other device opens the link in any browser. The
   server returns a tiny (~5 KB), self-contained web page — no external
   resources — with upload buttons and the list of files shared from Android.
   Page load takes roughly 50–60 ms on a local network.
4. **Upload queue** — Files selected in the browser are uploaded through a
   queue with **4 parallel connections**, one file per request, over
   keep-alive connections. Uploads are streamed to disk (never fully loaded
   into memory) and saved to `Downloads/JunaidDrop/`, exactly as received.
5. **Downloads & Save to Photos** — Files the Android user shares are listed
   on the web page for download. Images and videos include an inline preview
   and a Save to Photos button using the Web Share API
   (`navigator.share`), which opens the iOS share sheet so the file can be
   saved straight into the Photos app.

### Data Transfer, Step by Step

**iPhone → Android (receive on Android)**

1. Connect both phones to the same Wi-Fi network, or connect the iPhone to
   the Android phone's hotspot.
2. Open Junaid Drop on Android and tap **RECEIVE**.
3. The app shows a link like `http://192.168.x.x:8765/?t=xxxxxx`.
4. Open that link in Safari (or Brave/Chrome) on the iPhone.
5. Tap **Choose Photos / Videos (Original)** or **Choose Files**, and select
   as many items as you like.
6. Upload starts automatically; progress and speed are shown on both devices.
7. Received files appear in `Downloads/JunaidDrop/` on the Android phone.

**Android → iPhone (send from Android)**

1. Open Junaid Drop and tap **SEND**, then pick the files to share.
2. The transfer service starts automatically and shows the link.
3. Open the link in the iPhone browser.
4. Tap a file to download it, or use **Save to Photos** on photos/videos to
   save them directly into the iPhone Photos app via the share sheet.

The same flow works for Android ↔ Android and Android ↔ desktop — only a
browser is needed on the other side.

## Requirements

- **Android phone:** Android 8.0 (API 26) or newer. No root required.
- **Other device:** iPhone, Android, Windows, macOS, or Linux with any modern
  web browser.
- **Network:** both devices on the same Wi-Fi network, or one connected to
  the other's hotspot. Internet access is **not** required.

## Installation

1. Download `JunaidDrop.apk` from the Releases section (or build it yourself —
   see below).
2. Install it on your Android phone (allow "Install unknown apps" if asked).
3. On first start, allow the notification permission so the background
   transfer notification can be shown.
4. If transfers ever stop in the background on Xiaomi/HyperOS or similar
   ROMs, set **Settings → Apps → Junaid Drop → Battery → No restrictions**.

## Usage Tips

- **Original HEIC/MOV from iPhone:** In the iOS photo picker, tap
  **options (…) → Format → Current → Done** once. iOS remembers this, and
  afterwards photos arrive as original HEIC and videos as original MOV with
  no conversion delay. Files sent through the Files app are always original.
- **Huge selections:** Selecting thousands of items is supported. Note that
  the iOS picker itself may take some time to prepare very large selections —
  that step is controlled by iOS, not by Junaid Drop.
- **Speed:** Transfer speed depends on your Wi-Fi/hotspot quality. On a good
  5 GHz network, large videos transfer in seconds.

## Privacy & Security

- **Local only.** Files travel directly between your devices over your local
  network. Nothing is sent to the internet, and there is no cloud, account,
  analytics, or tracking.
- **Session token.** Every session uses a fresh random token in the link;
  requests without it are rejected. Share the link only with the device you
  intend to transfer with, and stop the transfer when you are done.
- **User-controlled.** The server runs only after you explicitly tap SEND or
  RECEIVE, and stops when you tap Stop.
- **"Not Secure" browser warning:** The link uses plain HTTP on your local
  network, so browsers may show a "Not Secure" label. This is expected for
  local-network tools: traffic never leaves your Wi-Fi/hotspot, and the
  session token protects the session. A self-signed HTTPS certificate would
  produce an even stronger browser warning, so HTTP with a token is the
  practical choice here. Use Junaid Drop on networks you trust (your home
  Wi-Fi or your own hotspot).

## Limitations

- This is **not AirDrop**. Native AirDrop uses Apple's private AWDL protocol,
  which requires Wi-Fi driver/kernel support that ordinary Android apps cannot
  access. Junaid Drop achieves the same goal — fast local transfer — through
  the browser instead, with no kernel modification and no root.
- **No cable transfer to iPhone.** iOS does not allow Android devices to
  transfer files over a USB/Lightning cable; only photo import (PTP) is
  exposed. Wi-Fi transfer is the reliable route.
- **iOS format conversion:** If the iOS picker is set to "Format: Automatic",
  iPhone converts HEIC/HEVC before uploading, which is slow. Set
  **Format → Current** once for original files (see Usage Tips).
- **Save to Photos needs one tap:** iOS does not allow browsers to save
  directly into Photos silently; the Save to Photos button opens the share
  sheet where you confirm with Save Image/Video.

## Tech Stack

- **Language:** Kotlin
- **Platform:** Android (minSdk 26, targetSdk 36, compileSdk 36)
- **UI:** Native Android views, programmatic layout, custom gradient theme
- **Networking:** Hand-written HTTP server on raw sockets (no web framework),
  multipart upload streaming, keep-alive, 4-way parallel upload queue
- **Web client:** Single self-contained HTML/CSS/JS page served by the app
  (~5 KB, zero external dependencies)
- **Build:** Gradle (Android Gradle Plugin 8.13.2, Kotlin 2.2.21, Java 17)

## Project Structure

```
junaid-drop/
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── kotlin/org/openawdl/app/
│       │   │   ├── MainActivity.kt      # SHAREit-style UI, SEND/RECEIVE
│       │   │   ├── TransferService.kt   # Foreground service, notification
│       │   │   ├── WifiTransfer.kt      # HTTP server + web page
│       │   │   ├── AppState.kt          # App state model
│       │   │   ├── BackendClient.kt     # Experimental AWDL backend client
│       │   │   ├── Protocol.kt          # Backend line protocol
│       │   │   └── Saf.kt               # Storage Access Framework helpers
│       │   └── res/                     # Icons and resources
│       └── test/                        # Unit tests
├── shared/                              # BLE advertiser (experimental)
├── assets/icon.png                      # App icon artwork
├── build.gradle.kts
├── settings.gradle.kts
└── gradlew
```

## Building from Source

Requirements: JDK 17 and the Android SDK (platform 36, build-tools).

```bash
git clone <this-repository>
cd junaid-drop
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Roadmap

- QR code display for the transfer link (scan instead of typing)
- Transfer history screen
- Android-to-Android native discovery (no link typing)
- Optional HTTPS with a locally trusted certificate
- Play Store release

## Acknowledgements

Junaid Drop began as a fork of the experimental
[OpenAWDL](https://github.com/quanliew28/OpenAWDL) Android prototype (MIT
License), which explored native AirDrop/AWDL support on rooted devices. The
Wi-Fi browser transfer engine, foreground-service architecture, professional
UI, bulk upload queue, original-format handling, Save to Photos flow, and
bilingual interface were designed and built for Junaid Drop. The experimental
AWDL backend client and BLE advertiser code from the prototype remain in the
tree for research purposes and are not required for Wi-Fi transfer.

## Author

**Junaid** — concept, product design, testing, and direction.

## License

This project is licensed under the MIT License — see [LICENSE](LICENSE) for
details. Portions derived from OpenAWDL remain under their original MIT
copyright notice, included in the license file.
