<div align="center">

<img src="preview/chatbuddy-banner.png" alt="ChatBuddy — Local-First Offline AI Travel Companion for Android" width="100%" />

<br/><br/>

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-7BC7AD?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin & Compose](https://img.shields.io/badge/Kotlin%202.0-Jetpack%20Compose-8FAEF5?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Releases](https://img.shields.io/badge/GitHub-Releases-B59EF0?style=for-the-badge&logo=github&logoColor=white)](https://github.com/Adrian463588/ChatBuddy/releases)
[![License](https://img.shields.io/badge/License-Apache%202.0-F2B59B?style=for-the-badge)](https://www.apache.org/licenses/LICENSE-2.0)

**A local-first offline AI travel companion for Android.**<br/>
Private LLM chat, document Q&A (RAG), two-way live voice & text translation, and camera OCR — running right on your phone.

[Features](#what-you-can-do) · [Screenshots](#screenshots) · [Quick Start](#quick-start-for-users) · [AI Models](#on-device-models--storage) · [Build & Test](#build--test-for-developers)

</div>

---

## What You Can Do

ChatBuddy is built for privacy and offline reliability. After initial model setup, AI chat, document retrieval, voice transcription, translation, and text recognition run **on-device** without sending your documents or conversations to cloud AI servers.

### Private AI Chat & Document Q&A (Local RAG)
- **On-Device LLM**: Chat offline with **Gemma 4 E2B IT** via `llama.cpp` JNI with token-by-token streaming, mid-stream **Stop** control, and **Clear chat**.
- **Ask Your Own Documents**: Index **PDF, DOCX, and TXT** files (up to 200 MB per file via bounded streaming) using **all-MiniLM-L6-v2** ONNX embeddings and **sqlite-vec** (with automatic Room exact-cosine fallback), complete with source citations.
- **Customizable Personas**: Choose from 4 ready-to-use templates (**Sunny Companion**, **Study Buddy**, **Practical Guide**, **Translation Helper**) or create your own system prompt, temperature, top-P, and token limit.
- **Optional Web Fallback (Opt-In)**: Off by default or toggleable per session — when local documents don't have the answer and you explicitly enable web fallback, only your question is sent over HTTPS (via Wikipedia or an optional user-supplied Brave Search key).

### Two-Way Live Voice & Text Translation
- **Manual & Automatic Conversation Modes**:
  - **Manual**: One microphone per language for clear turn-taking.
  - **Automatic**: Continuous listening where Whisper detects which of your two selected languages was spoken (no blind alternating turns).
- **Silero Neural VAD v6.2 + Whisper**: Uses complete neural VAD frames with pre-roll, hysteresis, and a 1.6s sentence-end pause so brief thinking pauses don't cut off sentences and silence never triggers fake translations.
- **Offline Text Translation & Voice Playback**: Powered by **Google ML Kit** offline language packs (50+ languages), searchable dropdowns, Room dialogue history, and single-owner **offline Android TTS** with echo/self-transcription suppression.
- **Works With Ordinary Hardware**: Designed for your phone's mic or standard Android Bluetooth headsets — no proprietary translator earbuds required.

### Camera & Photo OCR + Live Translation
- **Scan Real-World Text Offline**: Extract **Latin, Chinese, Japanese, and Korean** text via **CameraX** or your photo gallery using bundled ML Kit recognizers.
- **Live AR & Freeze Frame**: Preview detected bounding boxes or inline translated text overlays, freeze a frame to read comfortably, copy text, speak translations aloud, or send extracted text straight to **Chat** or **Translate**.

### Persistent Storage (Android SAF)
- **Keep Multi-GB Models Outside App Private Storage**: Pick your own folder via Android's Storage Access Framework (SAF).
- **Resumable Verified Downloads**: WorkManager downloads support pause/resume via HTTP `Range`, `.tmp` atomic writes, and SHA-256 checksum verification before activation.

---

## Screenshots

Captured on a physical **Samsung Galaxy S20 Ultra (`SM-G988B`, Android 13)** from the live application (with no private dialogue content shown):

<div align="center">

| Live Translation (Portrait) | Active Listening Mode | Live Translation (Landscape) |
|:---:|:---:|:---:|
| <img src="preview/chatbuddy-voice-portrait-20261007.png" width="230" alt="Two-way voice translation screen in portrait mode" /> | <img src="preview/chatbuddy-voice-listening-20261007.png" width="230" alt="Active Indonesian microphone listening state" /> | <img src="preview/chatbuddy-voice-landscape-20261007.png" width="320" alt="Adaptive landscape layout with navigation rail" /> |
| *Two-way manual/automatic controls with saved history placed at the end.* | *Live speech capture indicator with stop control.* | *Responsive wide layout with NavigationRail.* |

</div>

<br/>

<div align="center">

| Camera & Photo OCR | Settings & SAF Model Manager |
|:---:|:---:|
| <img src="preview/chatbuddy-ocr-device.png" width="240" alt="OCR camera and gallery screen" /> | <img src="preview/chatbuddy-settings-device.png" width="240" alt="SAF storage and AI model download manager" /> |
| *On-device gallery and CameraX text extraction.* | *Persistent SAF storage and verified model downloads.* |

</div>

---

## Quick Start (For Users)

1. **Get the App**
   - Download the latest published APK from [GitHub Releases](https://github.com/Adrian463588/ChatBuddy/releases), or build the latest source from `main` using the [Build Guide](#build--test-for-developers) below.
2. **Choose a Storage Folder (SAF)**
   - Open **Settings** (or the onboarding prompt) and tap **Choose SAF folder**. ChatBuddy saves models and indexed collections inside this folder outside app-private storage.
   - *Reinstall tip:* If you reinstall ChatBuddy, re-select the same folder in Settings so Android re-grants read/write access to your existing model files.
3. **Download the On-Device Models**
   - In **Settings → AI model bundles**, download the models you want to use:
     - **Gemma 4 E2B IT Q4_0** (~2.84 GB) — required for local AI Chat.
     - **MiniLM L6 v2 INT8 + WordPiece vocab** (~23 MB) — required for local Document Q&A (RAG).
     - **Whisper Base Q5_1** (~59.7 MB) or optional **Whisper Small Q5_1** (~190.1 MB) — required for live voice translation.
4. **Download Translation Language Packs**
   - Open **Translate**, pick your two languages, and tap **Download language packs**. Once finished, text and voice translation work offline.
5. **Allow Permissions & Check Offline Voices**
   - Grant **Microphone** access for voice translation and **Camera** access for live OCR.
   - If voice playback says an offline voice is missing, tap **Open offline voice settings** and install offline voices (for example, English and Indonesian) in Android's Text-to-Speech settings.

---

## On-Device Models & Storage

All downloadable model manifests, revisions, sizes, and SHA-256 checksums are pinned in [`model-manifest.json`](app/src/main/assets/model-manifest.json).

| Component | Model / Runtime | Format & Size | Storage Location | License |
|---|---|---|---|---|
| **LLM (Chat)** | Gemma 4 E2B IT `Q4_0` | GGUF (~2.84 GB) | `SAF_PERSISTENT` | Apache-2.0 |
| **Embeddings (RAG)** | all-MiniLM-L6-v2 INT8 ARM64 + Vocab | ONNX (~23.2 MB) | `SAF_PERSISTENT` | Apache-2.0 |
| **Vector Store** | `sqlite-vec` (+ Room exact fallback) | Native C++ `.so` | Bundled in APK | MIT |
| **Speech-to-Text** | Whisper Base `Q5_1` (optional Small `Q5_1`) | GGML (~59.7 / 190.1 MB) | `SAF_PERSISTENT` | MIT |
| **Voice Activity (VAD)** | Silero VAD v6.2 | ONNX (~2.3 MB) | `APK_BUNDLED` | MIT |
| **Translation** | Google ML Kit Translate | Language Packs | Play Services Managed | Apache-2.0 |
| **Text Recognition (OCR)** | Google ML Kit (Latin / CJK) | On-Device Models | `APK_BUNDLED` | Apache-2.0 |
| **Text-to-Speech (TTS)** | Installed offline Android TTS voices | System Engine | Engine-Managed | System / Engine |

> `cacheDir` is used strictly as an optional verified runtime speed-up for native file loading; your SAF folder remains the durable source of truth.

---

## Architecture Overview

ChatBuddy follows **Clean Architecture + MVVM** with **Dagger Hilt** dependency injection:

```text
app/src/main/java/com/chatbuddy/
├── presentation/   # Jetpack Compose UI (Material 3), ViewModels (StateFlow / SharedFlow)
├── domain/         # Pure Kotlin models, repository interfaces, and single-purpose UseCases
├── data/           # Room DB, SAF store, WorkManager downloader, Android audio/TTS, web boundary
├── ai/             # llama.cpp JNI, whisper.cpp JNI, Silero ONNX VAD, MiniLM ONNX embedder
├── di/             # Hilt dependency bindings & SQLite/sqlite-vec initialization
└── utils/          # Formatting and async task helpers
```

Key design documents:
- Product Requirements: [`PRD.md`](PRD.md)
- Visual & Anti-Slop Design Spec: [`DESIGN.md`](DESIGN.md)
- Voice Translation Spec & Provenance: [`TECH-SPEC-VOICE-TRANSLATION.md`](architecture/TECH-SPEC-VOICE-TRANSLATION.md) · [`VOICE-MODEL-PROVENANCE.md`](architecture/VOICE-MODEL-PROVENANCE.md)
- Verification & Traceability: [`VOICE-TRANSLATION-ACCEPTANCE.md`](architecture/VOICE-TRANSLATION-ACCEPTANCE.md) · [`TRACEABILITY.md`](architecture/TRACEABILITY.md)

---

## Current Scope & Honest Limitations

- **Single-Handset & Standard Headset Audio**: Ordinary TWS earbuds do **not** provide independent left/right microphone channels; ChatBuddy uses standard Android audio routing.
- **Language Direction ≠ Speaker Diarization**: Automatic conversation mode detects spoken language per turn; acoustic speaker identity (`WeSpeaker` embeddings) is not yet shipped (`PENDING`).
- **OCR vs. Scene Understanding**: Camera OCR extracts and translates text; general object detection (YOLO/MediaPipe) and scene description (Moondream) are not implemented (`PENDING`).
- **Offline TTS Voices**: ChatBuddy uses installed non-network Android TTS voices rather than a bundled Indonesian Piper voice (blocked on upstream dataset redistribution licensing).
- **Releases vs. `main`**: Published APKs on [GitHub Releases](https://github.com/Adrian463588/ChatBuddy/releases) correspond to tagged releases and may lag behind the newest commits on `main`.

---

## Build & Test (For Developers)

### Requirements
- **JDK**: 17 (Temurin / Adoptium recommended)
- **Android SDK**: `compileSdk 35`, `targetSdk 35`, `minSdk 26` (Android 8.0+)
- **Android NDK**: `27.0.12077973` & **CMake**: `3.22.1` (for `llama.cpp`, `whisper.cpp`, and `sqlite-vec`)
- Local `local.properties` pointing to your Android SDK (gitignored)

### Commands

**Windows (PowerShell):**
```powershell
# Run unit tests, Android lint, and build debug + instrumentation APKs
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
```

**macOS / Linux:**
```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
```

Debug APKs are output to:
- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`

---

## Privacy & License

- **Zero Telemetry**: No analytics SDKs, no cloud LLM inference, and no raw microphone audio or transcript logging.
- **Application License**: Licensed under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0). Third-party models and native libraries keep their respective upstream licenses.
- **Author**: Built by **Adrian Syah Abidin**.
