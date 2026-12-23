# SkydiveDroid v6 — Full Skydive Parity + Big-Task Master (Android)

Standalone native Kotlin + Jetpack Compose Android app (zero Termux, zero laptop required).

## Key Features
- **3 Live Modes on the Floating Pill**:
  - `ACT`: Full autonomous control across apps, browsers, and system settings with Set-of-Mark `[id]` vision + multi-window Accessibility tree.
  - `GUIDE`: Skydive-style teaching mode—never taps for you, draws persistent multi-shape annotations (circles, boxes, arrows, custom-colored text callouts), speaks hints, and auto-advances when you tap.
  - `GAME`: 0..1000 cyan coordinate grid with rapid gesture bursts (`tap_sequence`, `drag_hold`, `long_press`, `double_tap`, `pinch_zoom`).
- **Big-Task Long-Horizon Engine (Up to 200 Steps)**:
  - Structured milestone checklists (`set_checklist`) shown live on the floating pill (`[2/5] ...`).
  - Persistent 4,000-char cross-app scratchpad (`save_note`, `read_clipboard`, `set_clipboard`).
  - Automatic context compaction & step-by-step checkpoint persistence so you can tap **PAUSE / RESUME** (or yield by touching anywhere on screen) and resume right where you left off.
  - Resilient 3x network retry with exponential backoff on HTTP 429/5xx or mobile data drops.
- **Universal Custom Connector**: Paste any OpenAI-compatible Base URL + API key (DeepSeek-V4.1-Flash-1214, OpenRouter, Groq, etc.) and tap **Auto-Fetch Models**.
- **2-Tier Safety Monitor + Instant User Yield**: Tier-1 `<3 ms` local probes + Tier-2 fast LLM safety verifier + pause-for-review on payments/deletes + hard-block on passwords/OTP + double-press Volume Down kill switch.

## Install the APK
- **GitHub Releases**: Download the latest `SkydiveDroid-v6.0.0-debug.apk` from the [Releases](https://github.com/kakarot700/skydive-droid/releases) page.
- **GitHub Actions**: Open the **Actions** tab, select the latest `Build SkydiveDroid v6 Master APK` run, and download the `skydive-droid-v6-master-apk` artifact.
- On Vivo Funtouch OS: enable **Accessibility**, **Screen Vision**, **Microphone**, **Battery Unlimit**, and lock the app in **Recent Apps**.

## Build Locally
Requires JDK 17+ and Android SDK (API 34).

```bash
./gradlew assembleDebug
```

The installable APK is written to:
`app/build/outputs/apk/debug/app-debug.apk`

## Project Structure
```text
app/src/main/java/com/skydivedroid/app/
├── MainActivity.kt                          # Compose configuration UI, permissions, macros
├── data/
│   ├── AgentConfig.kt                       # Settings model & SharedPreferences store
│   └── MemoryStore.kt                       # App tips, quick macros, task checkpoints
├── network/
│   └── UniversalModelClient.kt              # OpenAI-compatible client & model discovery
├── overlay/
│   └── OverlayController.kt                 # Floating pill, cursor, teaching shapes
├── safety/
│   └── SafetyFirewall.kt                    # Tier-1 deterministic safety probes
└── service/
    ├── ScreenCaptureService.kt              # MediaProjection transient vision + SoM/grid
    ├── SkydiveAccessibilityService.kt       # Agent loop, gesture execution, yield
    └── VoiceController.kt                   # SpeechRecognizer & TextToSpeech steering
```

## Tech Stack
- Kotlin 1.9.24 & Jetpack Compose (BOM `2024.06.00`, Material 3)
- Android Gradle Plugin 8.5.2 & Gradle 8.8 wrapper
- OkHttp 4.12.0 & Kotlin Coroutines 1.8.1
- `minSdk` 29 (Android 10) · `targetSdk` / `compileSdk` 34 (Android 14)
