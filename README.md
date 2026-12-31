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

## Uses

Junaid Drop is useful whenever files need to move between devices that cannot
talk to each other natively:

- **iPhone → Android** — move photos, videos, and documents from an iPhone to
  an Android phone, in original quality, without iCloud, cables, or
  messaging apps that compress media.
- **Android → iPhone** — send photos and videos from Android to an iPhone and
  save them straight into the iPhone Photos app.
- **Android → Android** — share files with another Android phone through its
  browser; the other phone does not need the app installed.
- **Android ↔ desktop/laptop** — back up phone media to a computer, or send
  documents and media from a computer to the phone, using any desktop browser.
- **Bulk photo/video transfer** — select 1,000–2,000 items at once, for
  example when switching phones or backing up a full camera roll. An upload
  queue sends files in parallel with live progress and speed.
- **Original quality** — HEIC photos and MOV videos stay exactly as they are:
  no conversion, no recompression, no quality loss.
- **No internet, cable, or cloud** — everything happens over your own Wi-Fi
  or hotspot. Works in places with no internet connection, and files never
  leave your local network.
- **Background transfers** — start a large transfer, switch apps, or turn the
  screen off; the transfer keeps running with a notification showing status.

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

## Instructions

### Before you start

- Install Junaid Drop on the **Android** phone (see Installation below). The
  other device — iPhone, Android, or desktop — needs only a web browser.
- Put both devices on the **same Wi-Fi network**. No Wi-Fi available? Turn on
  the Android phone's **hotspot** and connect the other device to it; the
  transfer works exactly the same way, with no internet needed.
- On first start, allow the **notification permission** so the background
  transfer notification can be shown.

### iPhone → Android (receive on Android)

1. Connect both phones to the same Wi-Fi, or connect the iPhone to the
   Android phone's hotspot.
2. Open Junaid Drop on Android and tap **RECEIVE**.
3. The app shows a link like `http://192.168.x.x:8765/?t=xxxxxx`.
4. Open that link in Safari (or Brave/Chrome) on the iPhone.
5. Tap **Choose Photos / Videos (Original)** for camera media, or
   **Choose Files** for documents and other files.
6. Select as many items as you like — 1,000 or more is fine — and confirm.
7. Upload starts automatically; progress percentage and speed are shown on
   both devices. You can switch apps or turn the Android screen off; the
   transfer continues in the background.
8. Received files are saved in `Downloads/JunaidDrop/` on the Android phone.
9. When finished, tap **Stop Transfer** in the app or its notification.

### Android → iPhone (send from Android)

1. Connect both phones to the same Wi-Fi, or connect the iPhone to the
   Android phone's hotspot.
2. Open Junaid Drop and tap **SEND**, then pick the files to share.
3. The transfer service starts automatically and shows the link.
4. Open the link in the iPhone browser.
5. For photos and videos, tap **Save to Photos** and choose **Save Image** or
   **Save Video** in the iOS share sheet — the file goes straight into the
   Photos app. (Long-pressing the preview also works.)
6. For other files, tap the file name to download it into the Files app.
7. When finished, tap **Stop Transfer** in the app or its notification.

### Android → Android

1. Connect both phones to the same Wi-Fi, or connect one phone to the other's
   hotspot.
2. On the phone with Junaid Drop, tap **RECEIVE** to get files, or **SEND**
   and pick files to share.
3. Open the displayed link in the other phone's browser.
4. Upload files from the browser, or download the shared files. Received
   files are saved in `Downloads/JunaidDrop/` on the Junaid Drop phone.

### Android ↔ desktop / laptop

1. Connect the computer and the Android phone to the same Wi-Fi network (or
   connect the computer to the phone's hotspot).
2. In Junaid Drop, tap **RECEIVE** or **SEND** and note the link.
3. Open the link in any desktop browser (Chrome, Edge, Firefox, Safari).
4. Drag in or select files to upload them to the phone, or click shared files
   to download them to the computer.

### Tips

- **Original HEIC/MOV from iPhone:** In the iOS photo picker, tap
  **options (…) → Format → Current → Done** once. iOS remembers this, and
  afterwards photos arrive as original HEIC and videos as original MOV with
  no conversion delay. Files sent through the Files app are always original.
- **Huge selections:** Selecting thousands of items is supported. Note that
  the iOS picker itself may take some time to prepare very large selections —
  that step is controlled by iOS, not by Junaid Drop.
- **Speed:** Transfer speed depends on your Wi-Fi/hotspot quality. On a good
  5 GHz network, large videos transfer in seconds.
- **Background transfer:** Transfers run in a foreground service with a
  notification, wake lock, and Wi-Fi lock. The app can be in the background
  and the screen can be off; use the notification's **Stop** button to end a
  session at any time.

### Troubleshooting

- **The link does not open / page keeps loading:** Make sure both devices are
  on the **same Wi-Fi network** (or the other device is connected to the
  Android phone's hotspot), the transfer is still running in Junaid Drop, and
  the link was typed exactly as shown, including the `?t=…` part. Some
  routers block device-to-device traffic ("AP/client isolation") — using the
  phone's hotspot avoids this.
- **Browser says "Not Secure":** This is expected. The link is plain HTTP on
  your local network, so browsers show the label; traffic never leaves your
  Wi-Fi/hotspot and the session token in the link protects the session. See
  Privacy & Security below.
- **iPhone picker is slow or shows a spinner:** iOS is converting HEIC/HEVC
  media before uploading. Set **options (…) → Format → Current** in the
  picker once (see Tips), and files will be sent in their original format
  without the conversion delay.
- **Transfer stops when the app is in the background:** Allow notifications
  for Junaid Drop, and on Xiaomi/HyperOS or similar ROMs set
  **Settings → Apps → Junaid Drop → Battery → No restrictions**.
- **Downloaded photo is in Files, not Photos (iPhone):** Use the
  **Save to Photos** button on the web page instead of a plain download; iOS
  sends browser downloads to Files, while Save to Photos uses the share sheet
  to put media into the Photos app.
- **403 / access denied:** The link is missing or has an old session token.
  Copy the current link from the app — a fresh token is generated for every
  session.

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
  **Format → Current** once for original files (see Instructions).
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
