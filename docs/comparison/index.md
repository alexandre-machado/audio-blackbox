---
layout: default
permalink: /comparison/
lang: en
comparison: true
title: Audio Blackbox and Reverb
description: A sourced comparison of two retroactive audio recorders for Android, including storage, restart recovery and export formats.
---

# Audio Blackbox and Reverb

Both Android apps keep recent audio so you can save something after it happened. They make different choices about where that history lives. This comparison uses each project's published documentation; features can change.

| Question | Audio Blackbox | Reverb |
| --- | --- | --- |
| Where is recent audio kept? | In a rolling RAM buffer, off storage until Save or Live. | On-device storage. |
| What happens after an app restart? | The unsaved RAM buffer is lost. | Stored history returns after restart. |
| How is retention set? | Five-minute steps up to the safe memory limit for the device and quality. | Limits by time or size. |
| Which files can be saved? | AAC or Opus. | WAV, or FLAC for compatible 16-bit PCM. |
| Ads and source code? | No ads; GPL-3.0 source. | No ads; GPL-3.0 source. |

## Sources

- [Audio Blackbox capture and memory core](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md) documents the RAM buffer and its volatility. The [Google Play listing](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) documents the safe retention limit, AAC and Opus, no ads and the GPL-3.0 source.
- [Reverb on F-Droid](https://f-droid.org/en/packages/app.smallthingz.reverb/), version 0.1.3, consulted December 29, 2026, documents on-device storage, restart recovery, retention by time or size, WAV and compatible 16-bit PCM FLAC, no ads and GPL-3.0 source. Its [source repository](https://github.com/SmallThingz/reverb) also describes the disk-backed buffer.

## When to choose Audio Blackbox

Choose it if you want recent audio held in volatile memory until you explicitly save or start Live, and AAC or Opus output suits your workflow. Its RAM window depends on the device and quality setting. Unsaved audio does not survive a restart.

<p><a class="comparison-play" href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox" target="_blank" rel="noopener noreferrer">Get it on Google Play</a></p>

## When to choose Reverb

Choose it if recovering recent history after an app restart matters more to you, or if you need to select a range on a waveform and export WAV or compatible 16-bit PCM as FLAC. Reverb also lets you preview a selection and trim a saved recording.
