---
layout: default
permalink: /comparison/
lang: en
comparison: true
title: Retroactive Android recorders
description: Compare seven retroactive Android recorders by storage, history window, saved formats, cost and installation, using official sources.
---

# Retroactive Android recorders

These seven apps let you save recent audio after it happened. The details come from each app's published sources, checked on December 29, 2026. “Not reported” means those sources did not establish the answer. This page is published by the maker of Audio Blackbox.

## At a glance

| App | Recent audio | History window | Saved files |
| --- | --- | --- | --- |
| [Audio Blackbox](#audio-blackbox) | RAM until saved | Five-minute steps; device and quality limit | AAC (.aac) or Opus (.ogg) |
| [Reverb](#reverb) | On-device storage | Time or size limit | WAV; FLAC for compatible 16-bit PCM |
| [Echo](#echo) | RAM | Memory setting; exact duration not reported | Opus (.ogg); other formats not reported |
| [Gecko](#gecko) | RAM | 1, 5 or 30 min; 2 or 6 h; custom or full buffer | WAV |
| [good-echo](#good-echo) | Compressed audio in RAM | RAM setting; exact duration not reported | Opus (.opus) |
| [Alibi](#alibi) | Not reported | Last 30 min; configurable | Audio and video; file formats not reported |
| [Life Recorder](#life-recorder) | App-private storage on the phone | Up to 60 min; custom save length | Not reported |

## App details

Each app uses the same field order. A window is a published save choice or buffer setting, not a promise that every device will hold that amount of audio.

<section class="comparison-app" id="audio-blackbox">
<h3>Audio Blackbox</h3>
<p>Fits people who want recent audio in volatile memory until they choose to save it, with AAC or Opus output and an optional forward recording mode.</p>
<dl>
<div><dt>Recent audio</dt><dd>Rolling RAM buffer; unsaved audio is lost if the app restarts. Save and Live write to phone storage.</dd></div>
<div><dt>History window</dt><dd>Starts at five minutes, adjustable in five-minute steps up to the safe memory limit for the device and quality.</dd></div>
<div><dt>Saved files</dt><dd>AAC (.aac) or Opus (.ogg), when an Opus encoder is available.</dd></div>
<div><dt>Ads</dt><dd>No ads.</dd></div>
<div><dt>License</dt><dd>GPL-3.0.</dd></div>
<div><dt>Price and purchases</dt><dd>Free to install and use; optional one-time Pro unlock for unlimited Live recording time.</dd></div>
<div><dt>Minimum Android</dt><dd>Android 10.</dd></div>
<div><dt>Install</dt><dd><a href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Google Play</a>.</dd></div>
<div><dt>Version and date</dt><dd>2222; sent to Google Play on December 26, 2026.</dd></div>
</dl>
<p><a class="comparison-play" href="https://play.google.com/store/apps/details?id=cc.machado.audioblackbox">Get Audio Blackbox on Google Play</a></p>
</section>

<section class="comparison-app" id="reverb">
<h3>Reverb</h3>
<p>Fits people who want a disk-backed history that returns after an app restart, with waveform selection and WAV or compatible FLAC export.</p>
<dl>
<div><dt>Recent audio</dt><dd>Disk-backed buffer on the device; the history restores across app restarts.</dd></div>
<div><dt>History window</dt><dd>Configurable retention by time or size; a fixed maximum is not reported.</dd></div>
<div><dt>Saved files</dt><dd>WAV, or FLAC for compatible 16-bit PCM.</dd></div>
<div><dt>Ads</dt><dd>No ads.</dd></div>
<div><dt>License</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Price and purchases</dt><dd>Free F-Droid download; purchases not reported.</dd></div>
<div><dt>Minimum Android</dt><dd>Android 9.</dd></div>
<div><dt>Install</dt><dd><a href="https://f-droid.org/en/packages/app.smallthingz.reverb/">F-Droid</a>.</dd></div>
<div><dt>Version and date</dt><dd>0.1.3; added to F-Droid December 4, 2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="echo">
<h3>Echo</h3>
<p>Fits people who prefer a free, open-source memory buffer and want to choose a point in the recent past to save.</p>
<dl>
<div><dt>Recent audio</dt><dd>In-memory ring buffer.</dd></div>
<div><dt>History window</dt><dd>Adjustable by memory setting; exact duration not reported.</dd></div>
<div><dt>Saved files</dt><dd>Opus (.ogg) is documented for version 2.1.0; other formats not reported there.</dd></div>
<div><dt>Ads</dt><dd>Not reported.</dd></div>
<div><dt>License</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Price and purchases</dt><dd>Free, according to its source repository; purchases not reported.</dd></div>
<div><dt>Minimum Android</dt><dd>Android 11 for version 2.1.0.</dd></div>
<div><dt>Install</dt><dd><a href="https://f-droid.org/en/packages/eu.mrogalski.saidit/">F-Droid</a>.</dd></div>
<div><dt>Version and date</dt><dd>2.1.0; added to F-Droid December 2, 2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="gecko">
<h3>Gecko</h3>
<p>Fits people who want a RAM buffer with preset or custom save lengths and an option to continue recording forward.</p>
<dl>
<div><dt>Recent audio</dt><dd>In-memory ring buffer.</dd></div>
<div><dt>History window</dt><dd>Save the last 1, 5 or 30 minutes, 2 or 6 hours, a custom span or everything held; RAM budget and sample rate are adjustable.</dd></div>
<div><dt>Saved files</dt><dd>WAV.</dd></div>
<div><dt>Ads</dt><dd>No ads.</dd></div>
<div><dt>License</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Price and purchases</dt><dd>Free F-Droid download; purchases not reported.</dd></div>
<div><dt>Minimum Android</dt><dd>Android 10.</dd></div>
<div><dt>Install</dt><dd><a href="https://f-droid.org/en/packages/com.anant.gecko/">F-Droid</a> or <a href="https://github.com/anantdark/Gecko/releases">GitHub Releases</a>.</dd></div>
<div><dt>Version and date</dt><dd>1.0.5; added to F-Droid November 20, 2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="good-echo">
<h3>good-echo</h3>
<p>Fits people who want a free Echo fork that keeps compressed Opus audio in a configurable RAM buffer.</p>
<dl>
<div><dt>Recent audio</dt><dd>Compressed Opus frames in RAM.</dd></div>
<div><dt>History window</dt><dd>Adjustable by RAM budget; exact duration not reported.</dd></div>
<div><dt>Saved files</dt><dd>Opus in an Ogg container (.opus).</dd></div>
<div><dt>Ads</dt><dd>No ads.</dd></div>
<div><dt>License</dt><dd>GPL-3.0-or-later.</dd></div>
<div><dt>Price and purchases</dt><dd>Free; the project says it removed Google Play purchases.</dd></div>
<div><dt>Minimum Android</dt><dd>Android 11.</dd></div>
<div><dt>Install</dt><dd><a href="https://f-droid.org/en/packages/com.goodecho.app/">F-Droid</a>.</dd></div>
<div><dt>Version and date</dt><dd>2.0.0; added to F-Droid July 10, 2026.</dd></div>
</dl>
</section>

<section class="comparison-app" id="alibi">
<h3>Alibi</h3>
<p>Fits people who want to save recent audio and video together, including a dashcam-style use case.</p>
<dl>
<div><dt>Recent audio</dt><dd>Not reported.</dd></div>
<div><dt>History window</dt><dd>Save the last 30 minutes; the project says settings are configurable without specifying the adjustment here.</dd></div>
<div><dt>Saved files</dt><dd>Audio and video; file formats not reported.</dd></div>
<div><dt>Ads</dt><dd>Not reported.</dd></div>
<div><dt>License</dt><dd>GPL-3.0-only.</dd></div>
<div><dt>Price and purchases</dt><dd>Free download on Google Play; purchases not reported.</dd></div>
<div><dt>Minimum Android</dt><dd>Android 7.</dd></div>
<div><dt>Install</dt><dd><a href="https://f-droid.org/en/packages/app.myzel394.alibi/">F-Droid</a> or <a href="https://play.google.com/store/apps/details?id=app.myzel394.alibi">Google Play</a>.</dd></div>
<div><dt>Version and date</dt><dd>0.5.3; added to F-Droid September 16, 2024.</dd></div>
</dl>
</section>

<section class="comparison-app" id="life-recorder">
<h3>Life Recorder</h3>
<p>Fits people who want a one-hour rolling buffer on Android or iPhone, with optional on-device transcription through PRO.</p>
<dl>
<div><dt>Recent audio</dt><dd>App-private storage on the phone.</dd></div>
<div><dt>History window</dt><dd>Rolling 60-minute buffer; save the last 5, 10 or a custom number of minutes up to an hour.</dd></div>
<div><dt>Saved files</dt><dd>Not reported.</dd></div>
<div><dt>Ads</dt><dd>Not reported.</dd></div>
<div><dt>License</dt><dd>Not reported.</dd></div>
<div><dt>Price and purchases</dt><dd>Free listening, saving, trimming and sharing; PRO subscription is US $2.49/month or $14.99/year, with country-dependent prices.</dd></div>
<div><dt>Minimum Android</dt><dd>Not reported.</dd></div>
<div><dt>Install</dt><dd><a href="https://play.google.com/store/apps/details?id=com.record.liferecorder">Google Play</a>; also available for iPhone via the <a href="https://liferecorderapp.com/">author's site</a>.</dd></div>
<div><dt>Version and date</dt><dd>Version not reported on Google Play; listing updated December 22, 2026.</dd></div>
</dl>
</section>

## Sources

Official pages checked December 29, 2026. The version dates below are the sources' published dates.

- **Audio Blackbox 2222:** [production release run](https://github.com/alexandre-machado/audio-blackbox/actions/runs/51996817523), sent to Google Play on December 26, 2026, for the released version and date; [Google Play listing](https://play.google.com/store/apps/details?id=cc.machado.audioblackbox) for storage, window, formats, ads, license and purchases; [capture and memory specification](https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/features/01-capture-and-memory-core.md) for volatile history; [Android build settings](https://github.com/alexandre-machado/audio-blackbox/blob/main/app/build.gradle.kts) for the minimum SDK.
- **Reverb 0.1.3:** [F-Droid listing](https://f-droid.org/en/packages/app.smallthingz.reverb/), added December 4, 2026, for storage, retention, formats, ads, license and Android minimum; [source repository](https://github.com/SmallThingz/reverb) for the disk-backed buffer.
- **Echo 2.1.0:** [F-Droid listing](https://f-droid.org/en/packages/eu.mrogalski.saidit/), added December 2, 2026, for Opus, license and Android minimum; [source repository](https://github.com/mafik/echo) for the in-memory buffer and free availability.
- **Gecko 1.0.5:** [F-Droid listing](https://f-droid.org/en/packages/com.anant.gecko/), added November 20, 2026, for the memory buffer, save lengths, WAV, ads, license and Android minimum; [source repository](https://github.com/anantdark/Gecko) for install channels.
- **good-echo 2.0.0:** [F-Droid listing](https://f-droid.org/en/packages/com.goodecho.app/), added July 10, 2026, for license and Android minimum; [source repository](https://github.com/shkarlsson/good-echo) for compressed RAM history, Opus files, configurable memory, ads and purchases.
- **Alibi 0.5.3:** [F-Droid listing](https://f-droid.org/en/packages/app.myzel394.alibi/), added September 16, 2024, for the 30-minute window, license and Android minimum; [source repository](https://github.com/Myzel394/Alibi) for audio and video; [Google Play listing](https://play.google.com/store/apps/details?id=app.myzel394.alibi) for installation.
- **Life Recorder:** [author's site](https://liferecorderapp.com/) for the private on-device buffer, 60-minute window, iPhone availability and PRO prices; [Google Play listing](https://play.google.com/store/apps/details?id=com.record.liferecorder), updated December 22, 2026, for Android installation. Neither page states a version number.
