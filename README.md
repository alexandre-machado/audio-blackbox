# Audio Blackbox

**Audio Blackbox is an open-source Android app that records the last minutes of audio into RAM, so you can save something after it happened.** It is for anyone who realizes too late that a moment was worth keeping: musicians and songwriters, journalists and interviews, students and lectures, a memory aid for spoken instructions, a pocket audio dashcam, and ideas and family moments. The rolling buffer is at least 5 minutes, set in 5-minute steps, up to the app's safe memory limit for the selected quality; audio is written to storage when you tap Save or start Live, and recorded audio never leaves your phone. It is free to use, with an optional one-time Pro unlock for unlimited live recording (free sessions save automatically after 2 hours of live time; files also include the buffered past). It runs on Android 10 (API 29) and newer and is licensed under GPL-3.0. **[Get it on Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox)** · [Project site](https://audioblackbox.machado.cc/)

<p align="center">
  <img src="docs/design/store/feature_graphic_1024x500.png" alt="Audio Blackbox Banner" width="800">
</p>

<p align="center">
  <a href="https://github.com/alexandre-machado/audio-blackbox/actions/workflows/android.yml"><img src="https://github.com/alexandre-machado/audio-blackbox/actions/workflows/android.yml/badge.svg" alt="Android CI and Play Release status"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg" alt="License: GPL v3"></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Platform-Android%2010%2B%20(API%2029%2B)-3DDC84.svg?logo=android&logoColor=white" alt="Android Platform"></a>
  <a href="https://audioblackbox.machado.cc/release/privacy-policy"><img src="https://img.shields.io/badge/Privacy-Audio%20stays%20on%20device%20%7C%20No%20ads-success.svg" alt="Privacy: audio stays on device, no ads"></a>
  <a href="https://m3.material.io"><img src="https://img.shields.io/badge/Design-Material%203-6750A4.svg" alt="Material 3"></a>
  <a href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox"><img src="https://img.shields.io/badge/Google_Play-Get_it_on_Google_Play-01875F.svg?logo=googleplay&logoColor=white" alt="Get it on Google Play"></a>
  <a href="https://audioblackbox.machado.cc/"><img src="https://img.shields.io/badge/Project_Site-audioblackbox.machado.cc-FF5722.svg" alt="Project Site"></a>
</p>

<p align="center">
  <b><a href="https://audioblackbox.machado.cc/">audioblackbox.machado.cc</a></b>
</p>

---

**Audio Blackbox** is a continuous memory audio recorder for Android that functions like a flight recorder or dashcam for sound: it keeps a rolling window of recent audio in device RAM (**at least 5 minutes, in 5-minute steps, up to the app's safe memory limit for the selected quality**; no product-imposed duration cap) and writes to storage **only when you explicitly ask it to**.

Audio stays in RAM until you save or start Live, and your recordings are never uploaded; saved files go to your phone's `Recordings/Blackbox` folder, where you control them. It is made for the moments you only know mattered *after* they happened: the riff or melody you just improvised (musicians and songwriters), the quote before you hit record (journalists and interviews), the lecture explanation you just missed (students and lectures), spoken instructions or directions you need to replay (memory aid), unexpected incidents in traffic or on the street (pocket audio dashcam), and ideas, agreements in meetings you are part of, or family moments.

---

## 📸 Screenshots

| Cockpit (buffered audio and Save action) | Saved Recordings Gallery | Audio Engine & Privacy Specs |
| :---: | :---: | :---: |
| <img src="distribution/metadata/android/en-US/images/phoneScreenshots/1_dashboard.png" width="260" alt="Cockpit showing recording status, audio in memory and the Save button"> | <img src="distribution/metadata/android/en-US/images/phoneScreenshots/2_gallery.png" width="260" alt="Gallery Screen"> | <img src="distribution/metadata/android/en-US/images/phoneScreenshots/3_settings.png" width="260" alt="Settings Screen"> |

---

## ✨ Key Features

- 🎯 **Two Primary Capture Modes**:
  - **Save Recent Past (Lookback)**: Write the buffered audio since your last save (the whole buffer the first time) from the memory ring buffer into an AAC (`.m4a`, default) or Opus (`.ogg`) file. One action, no window to pick -- the old fixed-window selector was retired in #121 because it promised windows the buffer might not hold. Since #410 a successful save advances the buffer's export floor, so the next save starts where the previous file ended and consecutive saves never overlap.
  - **Continuous Live Recording**: Live saves the buffered audio from before the tap and continues in a single file: .aac (ADTS) with AAC (default), playable while recording, or .ogg with Opus, which you must wait until recording ends to play. Live recording time is limited to 2 hours on the free plan, then the file is saved automatically. The file can exceed 2 hours because it includes the buffered past. A one-time Pro unlock removes the live time limit. Early-bird Pro, free: install Audio Blackbox by December 19, 2026 (before December 20, 00:00 Brasília time, UTC−3) and Pro stays unlocked on that device at no cost, for good. The benefit belongs to that installation: uninstalling and reinstalling, or switching devices, does not keep it.
- 🎚️ **Selectable Audio Quality**: Three presets in Settings -- Voice (16 kHz mono), Balanced (32 kHz mono), and High Fidelity (44.1 kHz stereo) -- each trading sample rate/channels for its own app-memory retention ceiling.
- 📊 **Real-time Live VU Meter**: 20-capsule reactive microphone input level indicator built on Material 3 components, styled with the app's avionics/cockpit brand theme (see `AGENTS.md` §5).
- 💾 **Circular Buffer RAM Visualizer**: Live retention progress bar showing exact buffer saturation, duration, and memory utilization (at standard 16 kHz 16-bit PCM, 30 minutes uses just ~55 MB of RAM).
- 🏠 **Home-Screen Widget**: Start or stop capture straight from the launcher, no need to open the app first.
- 🛡️ **Local-First Privacy**:
  - [Privacy Policy](https://audioblackbox.machado.cc/release/privacy-policy) · [Terms of Service](https://audioblackbox.machado.cc/release/terms) (English and PT-BR).
  - **Recorded Audio Never Leaves the Device**: no account, no cloud, no upload path for audio anywhere in the app.
  - **Network Use Is Google Play Billing Only**: since the optional Pro unlock, the merged manifest declares `INTERNET`, `ACCESS_NETWORK_STATE` and `com.android.vending.BILLING`. They come from Google Play Billing, whose library sends its own usage telemetry from the app process (#441). The app itself sends no audio or usage analytics. Google Play Billing (Play services) communicates with Google to process the optional purchase and check entitlement; its library also sends its own usage and error diagnostics. No ads, account or cloud audio storage.
  - **No Ads or App Usage Analytics**: no ad SDK or `AD_ID`. Billing library diagnostics are described above.
  - **Local Persistence Only**: Files are saved directly to your device's standard music/recordings folder (`Recordings/Blackbox/` on Android 12+, `Music/Blackbox/` on Android 10-11).
- ⚡ **Interruption Handling**: When a phone call or another app takes the microphone, the service is designed to pause and resume once it is free. Saved files are designed to include silence for the paused stretch, but that silence may be shortened or missing, so timing in the file may differ from real time.
- 🔋 **Robust Background Survival**: Dedicated foreground capture service with persistent notifications and guided manufacturer battery-killer bypass.
- 🎵 **Integrated Audio Player**: Playback, seek, manage, and share your recordings directly inside the app with native Android sharesheets.

---

## Save audio format

Save audio format is free, with no Pro unlock required: AAC (default) saves .m4a files with Save, or choose Opus (.ogg) for both Save and Live. AAC (.m4a): wider compatibility. Opus (.ogg): smaller voice files. Some players and messaging apps may not open them. With AAC selected: Live stays AAC (.aac), playable while recording. Wait until recording ends to play Opus audio. If the app closes unexpectedly, saved audio may be recoverable, but the ending may be lost and some players may not open the file. On reopening after an unexpected close, Opus audio already written is recovered; the incomplete final Ogg page is discarded, so the ending may be lost. Opus may be unavailable on some devices; the option is disabled with the reason shown.

## 🔬 Audio Engine Specifications

| Parameter | Specification | Details |
| :--- | :--- | :--- |
| **Internal Buffer** | 16-bit Linear PCM | Pre-allocated circular ring buffer in RAM |
| **Sample Rate** | 16,000 Hz (Voice) / 32,000 Hz (Balanced) / 44,100 Hz (High Fidelity) | Optimized for voice clarity and low memory footprint |
| **Channel Config** | Mono (Voice / Balanced) or Stereo (High Fidelity) | Maximizes retention duration per megabyte |
| **Export Formats** | AAC LC (default: `.m4a` for Save, `.aac` ADTS for Live); Opus (`.ogg` for both) | Save audio format setting (free) |
| **Storage Destination** | `Recordings/Blackbox/` (Android 12+) or `Music/Blackbox/` (Android 10-11) | Standard Android `MediaStore` collection |
| **Thread Architecture** | Dedicated Single-Writer | Capture thread performs zero disk I/O and zero IPC |

---

## ⚡ Hardware Efficiency & Power Benchmarks (Samsung Galaxy S25)

Measured live on physical **Samsung Galaxy S25 (`SM-S931B`, Android 16 / API 36)** during continuous recording (16 kHz Mono, Voice Preset):

| Metric / Resource | Background Capture (Screen Off) | Active Foreground (Dashboard UI) | Operational Invariant |
| :--- | :--- | :--- | :--- |
| **Battery Drain Rate** | **~1.0% – 1.5% / hour** (~45–60 mA) | ~7.0% – 9.0% / hour (display-bound) | Over **65+ hours** continuous recording autonomy |
| **Volatile Audio Buffer RAM** | **54.9 MB** (30 min retention window) | **54.9 MB** (30 min retention window) | Pre-allocated up front; resized only on a settings change, behind a memory-budget check (#223, #272) |
| **JVM Heap Footprint** | **~7.3 MB resident** (256 MB max budget) | **~16.3 MB resident** (256 MB max budget) | Minimal GC pressure; ring buffer writer allocates zero objects |
| **Storage Disk I/O** | **0 KB/s** (Zero disk writes) | **0 KB/s** (Zero disk writes) | Pure volatile RAM; zero flash memory wear |
| **CPU Utilization** | **< 1.0% CPU** | ~3.5% – 4.5% CPU (60fps VU meter) | Blocking native `AudioRecord` thread with zero busy-waiting |

---


## 📚 Engineering Studies: Device-Derived Memory Limits

The buffer's ceiling is computed from the app's safe heap budget for the selected quality (also constrained by available system memory) rather than reacting to Android's memory-pressure callbacks (`onTrimMemory`), and the buffer is never grown behind the user's back. This is a deliberate engineering decision:

1. **Memory Warnings are Blind to Process Limits**: The OS broadcasts memory pressure warnings when the *entire system* is low on RAM. However, every Android application operates under a strict per-process limit (the Dalvik Heap Limit). If the app suddenly exceeds its own quota, the runtime immediately throws an `OutOfMemoryError` and crashes the app, without ever broadcasting an `onTrimMemory` warning.
2. **A Per-Device, Per-Preset Ceiling**: `DeviceMemoryBudget` (#298) caps total heap use at **85%** of `Runtime.getRuntime().maxMemory()`, subtracts the app's live heap footprint, also caps against 85% of the system's available memory, and divides what is left by a measured **1.15x** export peak-to-buffer ratio. The result, floored to 5-minute steps and never below 5 minutes, is the largest window the stepper offers for the chosen quality preset. It is recomputed on every read, so a heavier release or a tighter device clamps a stored value down (with a visible notice) instead of crashing.
3. **Chunked Store, Resized Chunk by Chunk**: Growing one flat array means allocating the new, larger array while the old one is still alive, so stretching a 100 MB buffer to 150 MB would briefly need 250 MB. `RingBuffer` avoids that by keeping its audio in 1 MiB chunks, all allocated when the buffer is built. When you change the window or preset during capture, `RingBuffer.resize` (#223) keeps the audio already buffered and copies it chunk by chunk, dropping each old chunk as soon as it has been copied out, so the peak is about the larger of the two sizes plus a chunk, not old plus new (#277). Before allocating anything it still checks an injected `MemoryBudget` against the real net growth (new minus old, plus two chunks of slack) and refuses (`ResizeOutcome.Refused`, nothing allocated, the current buffer untouched) when that would not fit (#272). A refusal surfaces as a visible "Setting not applied" error, never a crash and never a silently changed setting.
4. **No Allocation on the Capture Path**: Chunks are allocated up front (at construction, or inside an explicit resize), never on the capture hot path. Allocating while capturing would wake the Garbage Collector, causing unpredictable thread pauses that lead to hardware buffer overflows and permanently dropped audio frames.

The result: the capture loop itself never allocates, a reallocation only ever happens on an explicit settings change and only when the memory budget allows it, and the save path keeps the headroom it needs at the exact moment the user presses "Save".

## 📲 Download

Audio Blackbox is free on Google Play, with an optional one-time Pro unlock for unlimited live recording: **[Get it on Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox)**. It runs on Android 10 (API 29) and newer.

---

## 🛠️ Developer & Build Guide

### Stack Binding
- **Language**: Kotlin 2.1+
- **UI Framework**: Jetpack Compose with Material 3 (1.4.0 stable)
- **Minimum SDK**: Android 10 (API 29)
- **Target SDK**: Android 16 (API 36 / 37 compile)
- **Build System**: Gradle with Kotlin DSL (`build.gradle.kts`)

### Local Build & Testing

Prerequisites: JDK 17 and Android SDK 37.

```bash
# Clone the repository
git clone https://github.com/alexandre-machado/audio-blackbox.git
cd audio-blackbox

# Run JVM Unit Tests & Localization Lints (Primary Pre-Merge Gate)
./gradlew testDebugUnitTest lintDebug

# Assemble Debug APK
./gradlew assembleDebug
```

For testing principles, non-vacuous mutation rules, and architecture invariants, see [`AGENTS.md`](AGENTS.md).

---

## ⚖️ Legal & Recording Regulations

Use Audio Blackbox for your own conversations and ideas. Recording conversations may require one-party or all-party consent depending on your jurisdiction, so check your local recording laws before you record. Audio Blackbox is a tool; you are solely responsible for ensuring your use complies with local laws and privacy regulations.

---

## 📄 License

This project is licensed under the [GNU General Public License v3.0](LICENSE).
