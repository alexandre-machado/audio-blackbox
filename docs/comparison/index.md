---
layout: default
permalink: /comparison/
lang: en
comparison: true
title: Audio Blackbox and Reverb
description: A sourced comparison of two retroactive audio recorders for Android, including storage, restart recovery and export formats.
---

# Audio Blackbox and Reverb

Both Android apps keep recent audio so you can save something after it happened. They make different choices about where that history lives. This comparison uses Reverb version 0.1.3 on [F-Droid](https://f-droid.org/en/packages/app.smallthingz.reverb/), consulted December 29, 2026, and the current [Audio Blackbox documentation](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md). Features can change after that date.

| Question | Audio Blackbox | Reverb 0.1.3 |
| --- | --- | --- |
| Where is recent audio kept? | In a rolling RAM buffer, without writing the buffered history to storage until Save or Live starts. [Capture and memory core](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md) | On disk. [F-Droid, v0.1.3, consulted 2026-12-29](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| What happens after an app restart? | The unsaved RAM buffer is lost. [Capture and memory core](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md) | Its disk-backed history restores across app restarts. [F-Droid, v0.1.3, consulted 2026-12-29](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| How is retention set? | Starts at five minutes, grows in five-minute steps, and stops at the safe memory limit for the selected quality and device. It is not unlimited. [Audio Blackbox on Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) | Configurable limits by time or size. [F-Droid, v0.1.3, consulted 2026-12-29](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| Which files can be saved? | AAC or Opus. [Audio Blackbox on Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) | WAV, or FLAC when the source is compatible 16-bit PCM. [F-Droid, v0.1.3, consulted 2026-12-29](https://f-droid.org/en/packages/app.smallthingz.reverb/) |
| Ads and source code? | No ads; source published under GPL-3.0. [Audio Blackbox on Google Play](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) | No ads; source published under GPL-3.0. [F-Droid, v0.1.3, consulted 2026-12-29](https://f-droid.org/en/packages/app.smallthingz.reverb/) |

## When to choose Audio Blackbox

Choose it if you want recent audio held in volatile memory until you explicitly save or start Live, and AAC or Opus output suits your workflow. Its RAM window depends on the device and quality setting. Unsaved audio does not survive a restart. [See how its buffer works](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md).

## When to choose Reverb

Choose it if recovering recent history after an app restart matters more to you, or if you need to select a range on a waveform and export WAV or compatible 16-bit PCM as FLAC. Reverb also lets you preview a selection and trim a saved recording. [F-Droid, Reverb v0.1.3, consulted 2026-12-29](https://f-droid.org/en/packages/app.smallthingz.reverb/).
