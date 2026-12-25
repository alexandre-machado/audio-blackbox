# AGENTS.md — Repository Conventions & Operational Invariants

This document records the hard-won conventions, testing principles, architecture invariants, and operational rules for `alexandre-machado/audio-blackbox`. Every convention here was established by a real incident, review cycle, or architectural decision in this repository.

For stack binding, project metadata, and canonical commands, see [`.agents/team.toml`](.agents/team.toml).

---

## 1. Stack Binding & Validation Command

- **Privacy supersession (#441/#440, 2026-10-15):** the former "zero network egress / no internet permission" rule is superseded by the owner-accepted Play Billing 9.x integration. The app declares `INTERNET` and `ACCESS_NETWORK_STATE` solely for Billing's transitive datatransport telemetry, and `com.android.vending.BILLING` for Play purchases. The guarded invariant is now **exact permission allowlist + audio never leaves the device**. No ads, analytics SDK, or AD_ID.

- **Stack Context**: Defined authoritatively in [`.agents/team.toml`](.agents/team.toml) (Kotlin, Jetpack Compose, Material 3 1.4.0, Gradle Kotlin DSL, `minSdk 29`, `targetSdk 36`).
- **Primary Validation Command**:
  ```bash
  ./gradlew testDebugUnitTest lintDebug
  ```
  Every PR whose diff triggers `android.yml` (anything outside its `paths-ignore`; see §10) must pass this gate before merge.

---

## 2. The Vacuous-Test Rule & Mutation-Verified Non-Vacuity

### The Vacuous-Test Rule
Every test must state its **oracle**: the exact production behavior that would have to break for the test to fail. A test that passes when production code is broken is worse than no test.

Three specific vacuous-test traps have shipped in this repository and been caught in review:
1. **Asserting a pure function of its own arguments ([#30](https://github.com/alexandre-machado/audio-blackbox/issues/30))**:
   Testing state updates by recalculating the expected value using the exact same formula in the test instead of asserting against real production state transitions or side-effects. In [`PeriodicNotificationRefresherTest`](app/src/test/java/cc/machado/audioblackbox/service/PeriodicNotificationRefresherTest.kt), tests explicitly drive monotonic clock advances and saturation limits against a real [`RingBuffer`](app/src/main/java/cc/machado/audioblackbox/audio/RingBuffer.kt).
2. **Saturation masking an undercount or concurrency bug (PR [#28](https://github.com/alexandre-machado/audio-blackbox/pull/28) review finding 3)**:
   In concurrency tests, writing past buffer capacity causes `bufferedBytes()` to clamp at `capacityBytes`, masking dropped writes or missing synchronization locks. In [`CaptureContinuesDuringSnapshotTest`](app/src/test/java/cc/machado/audioblackbox/export/CaptureContinuesDuringSnapshotTest.kt), total writes are kept strictly below `capacityBytes` so `bufferedBytes() == totalWritten` is exact and load-bearing, paired with chunk-by-chunk payload verification.
3. **The natural-window-size trap in UI layout tests ([#78](https://github.com/alexandre-machado/audio-blackbox/issues/78), PR [#87](https://github.com/alexandre-machado/audio-blackbox/pull/87))**:
   Asserting layout at the emulator's natural window size passes even when a floating bar covers content because all content happens to fit on screen. Fixed compact viewports (360x320dp in [`CompactHarnessApp`](app/src/androidTest/java/cc/machado/audioblackbox/ui/LayoutHarness.kt)) force content to exceed available space, validating that the scroll viewport and content area end strictly above floating components (see [`ScreenLayoutTest`](app/src/androidTest/java/cc/machado/audioblackbox/ui/ScreenLayoutTest.kt)).

### Non-Vacuity Verified by Mutation
- Non-vacuity is **verified by mutation, not asserted** ([#51](https://github.com/alexandre-machado/audio-blackbox/issues/51), PR [#86](https://github.com/alexandre-machado/audio-blackbox/pull/86)).
- When introducing or modifying tests for critical logic (such as buffer boundaries, locking, or layout bounds), apply a targeted mutation to production code (e.g. invert a condition, drop a lock, or alter layout padding) and verify that the test fails with exactly the expected failure before reverting.

---

## 3. No Flaky-Test Escape Hatches

- **Zero Tolerance for Flaky Escapes ([#51](https://github.com/alexandre-machado/audio-blackbox/issues/51), [#78](https://github.com/alexandre-machado/audio-blackbox/issues/78), [#27](https://github.com/alexandre-machado/audio-blackbox/pull/27), PR [#28](https://github.com/alexandre-machado/audio-blackbox/pull/28))**:
  - No `Thread.sleep` or delay-based synchronization in tests.
  - No test retry runners or loops.
  - No `@FlakyTest` annotations.
- **Synchronization**:
  - Use explicit synchronization primitives (e.g. `CountDownLatch` handshakes between producer and consumer threads, such as `firstSnapshotLatch` in [`CaptureContinuesDuringSnapshotTest`](app/src/test/java/cc/machado/audioblackbox/export/CaptureContinuesDuringSnapshotTest.kt)).
  - Use framework-level idle synchronization in Compose tests (`createAndroidComposeRule` auto-sync and `waitForIdle`).
  - Poll bounded state changes with generous timeout guards that fail loudly with explicit assertion messages rather than hanging indefinitely.
- **Widening Race Windows**:
  - To widen race windows during concurrency testing, perform real work (e.g. `Arrays.fill` or repeated operations over large memory buffers), never inject artificial sleeps into production code.

---

## 4. Localization Lint Rules & String Constraints

- **Strict Two-Way Lint Enforcement ([#44](https://github.com/alexandre-machado/audio-blackbox/issues/44), [#65](https://github.com/alexandre-machado/audio-blackbox/pull/65))**:
  - `MissingTranslation` and `ExtraTranslation` are configured as fatal errors in `app/build.gradle.kts`.
  - Default English strings in `app/src/main/res/values/strings.xml` and every translated locale (`values-pt-rBR`, `values-es`, `values-fr`, `values-de`, `values-it`) must remain 1:1 in sync.
- **String Length Awareness ([#89](https://github.com/alexandre-machado/audio-blackbox/issues/89))**:
  - Portuguese translations are typically 20% to 50% longer than English strings; the other locales can run just as long, so size layouts for the longest translation, not for English.
  - UI layouts must accommodate expanded text without unexpected multi-line wrapping, clipping, or pushing action controls off screen (e.g. the engine control switch wrap defect in [#89](https://github.com/alexandre-machado/audio-blackbox/issues/89)).

---

## 5. Design System Invariants

- **Avionics design system is the system of record ([#220](https://github.com/alexandre-machado/audio-blackbox/issues/220), superseding [#9](https://github.com/alexandre-machado/audio-blackbox/issues/9)/[#15](https://github.com/alexandre-machado/audio-blackbox/pull/15))**:
  - The "Stock Material 3 Only" rule recorded for [#9](https://github.com/alexandre-machado/audio-blackbox/issues/9)/[#15](https://github.com/alexandre-machado/audio-blackbox/pull/15) is **superseded, not deleted**. PR [#186](https://github.com/alexandre-machado/audio-blackbox/pull/186) ("apply US aviation and cockpit avionics styling to Dashboard, Gallery, and Settings", commit `7aea781`) shipped a themed brand palette across all three main screens without a doc update, and PR [#196](https://github.com/alexandre-machado/audio-blackbox/pull/196) (commit `eda6161`) retokenized the landing page against it. The owner ratified the code as the intended direction on 2026-08-29 (see [#220](https://github.com/alexandre-machado/audio-blackbox/issues/220)): the app is an **avionics/cockpit-instrument themed** design language (FED-STD-595 aviation orange, Korry annunciator colors, cockpit dark base), not a stock native-Android look.
  - **[`docs/design/index.html`](docs/design/index.html) is the design-system spec of record** — the living prototype's `:root` CSS custom properties are the canonical token definitions (colors, radii, text scale). **[`ui/theme/Color.kt`](app/src/main/java/cc/machado/audioblackbox/ui/theme/Color.kt) is the Compose implementation of that spec**, expected to match it, not the reference other code is reconciled against. Any new UI surface pulls its brand colors from `Color.kt`, and any new token in `Color.kt` should trace back to (or be added to) `index.html` first.
  - Material 3 (stable 1.4.0 line, see `[stack]` in [`.agents/team.toml`](.agents/team.toml)) remains the component library and interaction model underneath the theme — this supersession is about color/branding, not about swapping frameworks or adopting Material 3 Expressive.
- **Known token divergences between `index.html` and `Color.kt` ([#220](https://github.com/alexandre-machado/audio-blackbox/issues/220)), recorded honestly rather than glossed over:**
  - **Corner radius scale: reconciled by PR [#226](https://github.com/alexandre-machado/audio-blackbox/pull/226) (commit `4b70fbf`, 2026-08-29).** `ui/theme/ScreenLayout.kt` now defines `RADIUS_RIVET`/`RADIUS_SM`/`RADIUS_MD`/`RADIUS_LG`/`RADIUS_FULL` (4/8/14/14/4 dp) matching the spec, and the top-level cards in `DashboardScreen.kt`, `SettingsScreen.kt` and `GalleryScreen.kt` use `CARD_SHAPE = RoundedCornerShape(RADIUS_LG)`. Still off the scale: `BottomBar.kt`'s 28.dp floating bar, `HEADER_BADGE_SHAPE` (12.dp) and the 2.dp level-meter segments in `DashboardScreen.kt`. Compose has no named `--radius-pill` token; true capsule/circular shapes use `CircleShape`, which plays that role. Historical record of the spec scale and the gap it closed: `index.html`'s `:root` defines `--radius-rivet: 4px`, `--radius-sm: 8px`, `--radius-md: 14px`, `--radius-lg: 14px`, `--radius-full: 4px`, `--radius-pill: 9999px` (per PR [#200](https://github.com/alexandre-machado/audio-blackbox/pull/200)/[#198](https://github.com/alexandre-machado/audio-blackbox/issues/198): `--radius-pill` is the dedicated token for true capsule/circular shapes — physical hardware cutouts like the toggle track and VU capsule — while `--radius-lg`/`--radius-full` were deliberately capped down from `20px`/`9999px` to `14px`/`4px` for a squarer, rivet-hardware look, not a soft Material "fully rounded" corner). Before #226 the three screens used `RoundedCornerShape(16.dp)`/`(20.dp)` for top-level cards, above the spec's 14px ceiling; the Compose side was shrunk to the spec, not the other way round.
  - **Text-color scale: closed by [#225](https://github.com/alexandre-machado/audio-blackbox/issues/225)** (the "no text-color-scale constants" gap that `Color.kt`'s text-scale comment refers to). The gap was that `Color.kt` had no equivalents of `index.html`'s `--color-text-stencil: #F8FAFC`, `--color-text-muted: #94A3B8`, `--color-text-dim: #64748B`, so text fell back to dynamic-color-derived `onSurface`/`onSurfaceVariant`. `Color.kt` now defines `TextStencil`/`TextMuted`/`TextDim` matching those tokens exactly, and `Theme.kt` maps `onBackground`/`onSurface` to `TextStencil` and `onSurfaceVariant` to `TextMuted` — since the `ColorScheme` is now fixed (no dynamic color), those roles are the spec's fixed values, not a wallpaper-derived approximation of them.
  - **The base ground/colour scheme is decided: the app is permanently dark, on the `index.html` cockpit ground ([#225](https://github.com/alexandre-machado/audio-blackbox/issues/225)).** `index.html`'s `:root` defines a fixed dark cockpit ground (`--color-cockpit-bg: #0A0E17`, `--color-cockpit-panel: #111827`, plus `--color-cockpit-panel-raised: #1A2234` and translucent `--color-cockpit-border(-strong)`) — the living prototype is always-dark by design. The owner has ratified this as the target: no light scheme, no dynamic (wallpaper-derived) color; the app always renders the fixed cockpit ground and brand palette. **Implemented by [#225](https://github.com/alexandre-machado/audio-blackbox/issues/225).** `ui/theme/Theme.kt` now builds a single fixed `darkColorScheme(...)` from these tokens (`background` = `CockpitSlate`, `surface`/`surfaceVariant` = `CockpitPanel`, `surfaceContainerHigh`/`surfaceContainerHighest` = `CockpitPanelRaised`, `outline`/`outlineVariant` = `CockpitBorderStrong`) — no `dynamicLightColorScheme`/`dynamicDarkColorScheme`, no `isSystemInDarkTheme()` branch, no light scheme.
  - **Other color-token deltas found by direct comparison** (values checked field-by-field, re-checked 2026-12-02): the `-hover`/`-glow` variants, `--color-cockpit-panel-raised` and the translucent `--color-cockpit-border`/`-strong` were added to `Color.kt` by PR [#227](https://github.com/alexandre-machado/audio-blackbox/pull/227) (commit `294eb46`) as `FlightOrangeHover`, `*Glow`, `CockpitPanelRaised`, `CockpitBorder`/`CockpitBorderStrong`, each commented with its spec token. What still has no spec counterpart: `FlightOrangeContainer` (`0x33FF5722`, ~20% alpha, not derived from `--color-flight-orange-glow`'s 0.35), `CautionAmberDim` (`0xFF78350F`), and `CockpitRivetBorder` (`0xFF334155`, opaque slate; `index.html` uses `#334155` only inside its Compose code sample, not as a `:root` token). All other flat brand colors that do exist in both (`FlightOrange`/`--color-flight-orange`, `FlightOrangeLight`/`-light`, `FlightOrangeDark`/`-dark`, `AvionicsGreen`/`--color-nvis-green`, `AvionicsGreenDim`/`-dim`, `CautionAmber`/`--color-caution-amber`, `WarningRed`/`--color-warning-red`, `TelemetryCyan`/`--color-telemetry-cyan`, `CockpitSlate`/`--color-cockpit-bg`, `CockpitPanel`/`--color-cockpit-panel`, `SafetyRedTag` `0xFFB91C1C`/the hardcoded `#B91C1C` "Remove Before Flight" tag fill) match exactly.
- **Semantic colour-role rules (new, [#220](https://github.com/alexandre-machado/audio-blackbox/issues/220))**:
  - The palette encodes a de-facto annunciator progression already used across Dashboard/Gallery/Settings. It is now a documented rule, not an implicit convention:
    - **Green (`AvionicsGreen`)** — OK / actively recording.
    - **Amber (`CautionAmber`)** — paused / caution state (e.g. phone-call interruption).
    - **Red (`WarningRed`)** — error / warning state.
    - **Orange (`FlightOrange`)** — brand color, reserved for the card-level primary call-to-action (the "salvar o passado" action and equivalent primary buttons). On the dashboard only Save has it: Live is the secondary key, neutral with an orange lamp (owner-approved v3 screen, [#543](https://github.com/alexandre-machado/audio-blackbox/issues/543)).
  - **A card-level primary action must use `FlightOrange`, never a state color or the dynamic-theme accent.** This ambiguity — a primary CTA rendering in the wallpaper-derived dynamic color instead of the brand orange — is exactly what let the forward-recording button drift off-brand (see [#221](https://github.com/alexandre-machado/audio-blackbox/issues/221)). State colors (green/amber/red) are reserved for signalling engine/session state, never for a plain navigational or CTA button.
- **Dynamic color is superseded, not deleted — the app goes permanently dark instead ([#225](https://github.com/alexandre-machado/audio-blackbox/issues/225), superseding the "Dynamic Color" rule previously recorded at `AGENTS.md:70-71`)**:
  - The old rule read: dynamic color is enabled on Android 12+ (`Build.VERSION.SDK_INT >= Build.VERSION_CODES.S`) in `AudioBlackboxTheme`, and all UI components must render legibly across wallpaper-derived system color schemes. That rule is superseded by the owner's [#225](https://github.com/alexandre-machado/audio-blackbox/issues/225) decision: the app is dark-always on the fixed `index.html` cockpit ground, with no dynamic color and no light scheme.
  - **Why this closes, rather than merely relocates, the previously-recorded contrast debt**: the earlier finding — that `FlightOrange`/`Color.White` and the fixed `surfaceVariant`-based card fills were not proven legible against an unpredictable wallpaper-derived scheme — was a risk specifically because a fixed brand palette was being painted over a variable dynamic scheme. Once dynamic color is dropped and the fixed cockpit ground/brand palette is the only scheme that ever renders, that specific hazard no longer exists; contrast only needs to be proven once, against a scheme that is now fixed and known, not against arbitrary wallpapers. **Implemented by [#225](https://github.com/alexandre-machado/audio-blackbox/issues/225):** `Theme.kt` no longer has a `dynamicColor`/`darkTheme` parameter at all — `AudioBlackboxTheme` takes only a `content` slot and always applies the same fixed `ColorScheme`, so this is resolved in the running code, not merely recorded as a target.
- **Iconography ([#220](https://github.com/alexandre-machado/audio-blackbox/issues/220), supersedes the strict reading of PR [#74](https://github.com/alexandre-machado/audio-blackbox/pull/74))**:
  - The repo ships custom local vector drawables using stock Material glyph shapes (`ic_waveform_mic`, `ic_ram_memory`, `ic_settings_gear`, `ic_pause`, `ic_audio_specs`, `ic_privacy_shield`) instead of, or alongside, `androidx.compose.material:material-icons-core`. This is a real divergence from PR [#74](https://github.com/alexandre-machado/audio-blackbox/pull/74)'s literal "library artifact only" wording, which this rule now blesses: bundled local vector drawables using stock Material glyph designs are permitted (e.g. to control tint/size for notification-bar rules, or to avoid pulling in icon-font sets not needed elsewhere). Third-party icon packs and genuinely novel (non-Material-derived) glyphs are still out of scope.

### Rules carried forward unchanged

The following predate the avionics rewrite and remain in force; they are layout/architecture/behavioral invariants, not color rules, so [#220](https://github.com/alexandre-machado/audio-blackbox/issues/220) does not touch them:

- **One Scaffold / single `innerPadding`** ([#73](https://github.com/alexandre-machado/audio-blackbox/issues/73), [#78](https://github.com/alexandre-machado/audio-blackbox/issues/78)): each screen owns exactly one `Scaffold`, and content consumes the single `innerPadding` it provides.
- **Route/Screen purity seam**: `*Route` composables own state/ViewModel wiring; `*Screen` composables are pure functions of their parameters, testable without a ViewModel.
- **Translated-string expansion** ([#89](https://github.com/alexandre-machado/audio-blackbox/issues/89)): stated once, in §4 (String Length Awareness); it applies to every screen here.
- **No fixed heights on action buttons** (PR [#192](https://github.com/alexandre-machado/audio-blackbox/pull/192)): action buttons size to content/padding, not a hardcoded `height()`, so they survive text-length and font-scale variation.
- **Never fake a signal in the UI** ([#175](https://github.com/alexandre-machado/audio-blackbox/issues/175)): displayed state (recording/paused/error, buffered duration, etc.) must reflect real production state, never a placeholder or optimistic guess.
- **Live-region semantics** ([#66](https://github.com/alexandre-machado/audio-blackbox/issues/66), [#73](https://github.com/alexandre-machado/audio-blackbox/issues/73)): state changes that matter for accessibility are exposed via Compose semantics live regions, not silently updated visuals only.
  - **Closed, negatively: the home-screen widget's proactive-announcement route is VERIFIED FAILING, not merely unverified ([#291](https://github.com/alexandre-machado/audio-blackbox/issues/291), superseding the "attempted but UNVERIFIED" entry this replaces, which itself corrected PR [#289](https://github.com/alexandre-machado/audio-blackbox/pull/289)'s `@rev`-flagged finding on issue [#279](https://github.com/alexandre-machado/audio-blackbox/issues/279)).** `RecordingWidgetRenderer.render` used to call `views.setInt(R.id.widget_root, "setAccessibilityLiveRegion", View.ACCESSIBILITY_LIVE_REGION_POLITE)`, reasoning that `RemoteViews.setInt(viewId, methodName, value)` is a generic by-name reflective dispatcher that would reach `View.setAccessibilityLiveRegion(int)` the same way it already reaches `ImageView.setColorFilter` (`views.setInt(R.id.widget_annunciator, "setColorFilter", ...)`, see `widget_annunciator_dot.xml`). That reasoning missed one fact that only shows up at apply time, not at compile time or in a mocked `RemoteViews`: `RemoteViews.getMethod` enforces an allowlist — it only permits methods carrying the `@RemotableViewMethod` annotation. `ImageView.setColorFilter` carries that annotation; `View.setAccessibilityLiveRegion(int)` does not.
    - **Device evidence, dated 2026-09-02, Samsung S25 (SM-S931B)**: the real launcher rejected the entire `RemoteViews` tree at inflate time — `android.widget.RemoteViews$ActionException: view: android.widget.LinearLayout can't use method with RemoteViews: setAccessibilityLiveRegion(int)`, thrown from `RemoteViews.getMethod` via `RemoteViews$BaseReflectionAction.initActionAsync` — and the launcher showed "Couldn't add widget." The widget did not merely fail to announce; it failed to render at all, because a single rejected reflective call takes down every other view property on the same tree.
    - **The durable lesson, worth more than this specific bug**: a widget cannot be given a live region from this app's own process — `RemoteViews` has no API for it, and the reflective `setInt` escape hatch is gated by `@RemotableViewMethod` on the target method, not by the method's shape (public, single `int` argument). `setInt` is only safe to use for methods that carry that annotation; `ImageView.setColorFilter` does, `View.setAccessibilityLiveRegion` does not, and there is no way to tell which is which except checking the framework source/docs for the annotation before adding a new `setInt`-reflected call. The call has been removed from `RecordingWidgetRenderer.render`.
    - A JVM/mocked-`RemoteViews` test cannot catch this class of defect by construction — a mock has no `@RemotableViewMethod` allowlist to reject against, so it proves a call was *issued*, never that a real host would *accept* it (this is exactly how the original defect passed CI on PR [#289](https://github.com/alexandre-machado/audio-blackbox/pull/289)). The regression coverage is instrumented instead: `RecordingWidgetRendererInstrumentedTest#render_appliesCleanlyToRealHostView` (Tier 1, `connectedDebugAndroidTest`) builds the widget's `RemoteViews` through the real production renderer and applies it to a real `AppWidgetHostView`, so a non-remotable method throws `ActionException` and fails the test.
    - Do not treat any of the above as license to skip the existing per-state `contentDescription`s — those remain the *only* affordance a TalkBack user has for this widget (see [`RecordingWidgetStateMapperTest`](app/src/test/java/cc/machado/audioblackbox/widget/RecordingWidgetStateMapperTest.kt) for the regression coverage that each `CaptureState` maps to its own correct, distinct root and action-button description).

---

## 6. Test Tier Blind Spots

- **Runner split trial ([#480](https://github.com/alexandre-machado/audio-blackbox/issues/480), owner AB-2411-47):** Android `build`/`custom-listing-diff` and Site `build`/`deploy` use GitHub-hosted `ubuntu-latest`; Cloudflare jobs stay hosted. `instrumented-tests` and `deploy-playstore` stay self-hosted. Never run the removed toolchain deletion/Docker image prune step on the shared host. Observe for one week: warm-cache hosted Android build ≤12 min and instrumented queue ≤10 min after the #383 fix. If a hosted job fails due to minutes, quota, billing or Actions policy (including “not allowed”, “spending limit”, or no runner assigned for >10 min), the owner authorizes opening and merging a revert PR through §10 immediately, then notifying the owner.

The repository uses three distinct test tiers. Cheaper tiers serve as the primary pre-merge gate; more expensive tiers cover what cheaper tiers structurally cannot see (see [`docs/testing/tiers.md`](docs/testing/tiers.md)).

| Test Tier | Execution Environment | What It Covers | What It Cannot See / Blind Spots |
| :--- | :--- | :--- | :--- |
| **Tier 0: JVM Unit Tests**<br>`testDebugUnitTest` | GitHub-hosted `ubuntu-latest` JVM (x86_64), large heap (`maxHeapSize = "4g"`) | Fast deterministic coverage: [`RingBuffer`](app/src/main/java/cc/machado/audioblackbox/audio/RingBuffer.kt) math and concurrency, [`BoundedExportPlanner`](app/src/main/java/cc/machado/audioblackbox/export/BoundedExportPlan.kt)'s gap-window arithmetic (the AAC round trip itself is Tier 1, via `InterruptionSpliceTest`), WAV/AAC encoders, ViewModels, permission resolvers. Also, as of [#272](https://github.com/alexandre-machado/audio-blackbox/issues/272): the *refusal logic* of `RingBuffer.resize`'s memory-budget check, via an injected `MemoryBudget` fake the test fully controls -- this is genuinely non-vacuous here because the question ("given these exact heap numbers, does the guard fire?") does not depend on how big the host JVM's own heap actually is. | **Cannot reproduce Dalvik OOM limits** ([#72](https://github.com/alexandre-machado/audio-blackbox/issues/72): real devices enforce a 256MB Dalvik heap growth limit; JVM heap masks this). No Android framework runtime, no real `AudioRecord`, no telephony interruptions, no real layout bounds. Verifying that the real 256 MB ceiling is what production actually hits (as opposed to the refusal logic being correct in the abstract) is out of reach for every tier below Tier 2 -- confirmed on-device for [#272](https://github.com/alexandre-machado/audio-blackbox/issues/272) via `dumpsys dropbox --print`, not any automated tier. |
| **Tier 1: Instrumented Tests**<br>`connectedDebugAndroidTest` | Self-hosted CI-only headless emulator (API 30 `google_apis` x86_64, pinned in `scripts/ci/avd.env`). No fixed port: the `instrumented-tests` job picks the highest even console port in 5554–5584 whose port pair is free and never evicts another owner ([#462](https://github.com/alexandre-machado/audio-blackbox/issues/462), PR [#463](https://github.com/alexandre-machado/audio-blackbox/pull/463); a fixed 5600 was tried and rejected by the emulator action's 5554–5584 validator), so `emulator-5554` is not necessarily CI's. | Real framework integration: telephony interruption handling ([#34](https://github.com/alexandre-machado/audio-blackbox/issues/34), [#35](https://github.com/alexandre-machado/audio-blackbox/pull/35)), real `MediaStoreSink`, foreground service lifecycle, edge-to-edge layout bounds ([#78](https://github.com/alexandre-machado/audio-blackbox/issues/78), [#87](https://github.com/alexandre-machado/audio-blackbox/pull/87)). | **CI-only in local dev environment** (no local emulator available). Headless emulator has no virtual mic host audio backend. Measures synthetic x86 copy throughput rather than ARM performance ([#22](https://github.com/alexandre-machado/audio-blackbox/issues/22)). Does not simulate physical hardware cutouts or OEM system insets ([#78](https://github.com/alexandre-machado/audio-blackbox/issues/78), [#80](https://github.com/alexandre-machado/audio-blackbox/issues/80)). |
| **Tier 2: Physical Device Smoke**<br>`scripts/device-smoke.sh` | Real hardware (Samsung S25 / SM-S931B, arm64-v8a, Android 16) | True end-to-end device validation: real microphone arbitration, OEM background battery killer behavior, real storage layout, hardware insets. | Manual and on-demand only. Cannot run automated destructive force-stops safely without user presence. |

---

## 7. Concurrency & Audio Capture Thread Rules

- **Single-Writer Invariant ([#20](https://github.com/alexandre-machado/audio-blackbox/pull/20), [#51](https://github.com/alexandre-machado/audio-blackbox/issues/51))**:
  - [`AudioCaptureEngine`](app/src/main/java/cc/machado/audioblackbox/audio/AudioCaptureEngine.kt)'s dedicated capture thread is the **sole writer** to [`RingBuffer`](app/src/main/java/cc/machado/audioblackbox/audio/RingBuffer.kt).
  - Exporters, ViewModels, and UI drain loops are strictly readers.
- **Zero Disk / Zero IPC on Capture Thread**:
  - The capture loop hot path must never perform disk I/O, IPC calls, or runtime memory allocations that trigger GC pauses.
- **Allocation & Locking Model ([#20](https://github.com/alexandre-machado/audio-blackbox/pull/20), [#22](https://github.com/alexandre-machado/audio-blackbox/issues/22)), amended by [#223](https://github.com/alexandre-machado/audio-blackbox/issues/223) and [#272](https://github.com/alexandre-machado/audio-blackbox/issues/272)**:
  - [`RingBuffer`](app/src/main/java/cc/machado/audioblackbox/audio/RingBuffer.kt) allocates its backing byte array and marker rings at construction, **and can subsequently be resized in-place** via `RingBuffer.resize` (issue #223) without discarding buffered audio -- "once at construction" no longer holds literally as of #223 and this line was stale until #272 caught the mismatch (the resize path itself had no OOM guard, and shipped a fatal crash to production three times before this was corrected).
  - (corrected per [#295](https://github.com/alexandre-machado/audio-blackbox/pull/295)/[#277](https://github.com/alexandre-machado/audio-blackbox/issues/277)) The backing store is a list of 1 MiB chunks (`RingBuffer.DEFAULT_CHUNK_SIZE_BYTES`), all allocated at construction. `resize` no longer allocates a second full-size array: it copies chunk by chunk and drops each old chunk as soon as it has been drained, so the transient peak is at most `max(oldCapacityBytes, newCapacityBytes) + chunkSizeBytes`, never old plus new (see the `resize` KDoc in `RingBuffer.kt`). Before #277 it did allocate a second full-size array, and that old-plus-new peak is what crashed production and motivated #272. `resize` still samples an injectable `MemoryBudget` (real source: `Runtime.getRuntime()`) before allocating anything and refuses (`ResizeOutcome.Refused`, no allocation, capacity and buffered audio completely unchanged) unless `usedHeapBytes + max(0, newCapacityBytes - oldCapacityBytes) + 2 * chunkSizeBytes` fits inside `DeviceMemoryBudget.SAFE_HEAP_UTILISATION` of the reported heap ceiling: the real net growth plus two boundary chunks that can stay resident during the copy. `AudioCaptureEngine.switchConfig` propagates a refusal as `SwitchConfigResult.BufferResizeRefused` rather than letting an `OutOfMemoryError` escape, and `RecorderService.switchSettings`/`SettingsViewModel` only commit the new setting when the switch actually applied, surfacing a refusal as a real, visible error instead of drifting the committed setting out of sync with the engine's actual capacity.
  - All state mutations and reads are protected by a single intrinsic `lock`. No nested or cross-locking exists, eliminating deadlock by construction.
  - Incremental drain reads via `RingBuffer.readSince(cursor, maxBytes)` must specify an explicit `maxBytes` bound to avoid capacity-sized allocations under the lock, and consumers must explicitly handle [`ReadSinceResult.Lapped`](app/src/main/java/cc/machado/audioblackbox/audio/RingBuffer.kt) and [`ReadSinceResult.StreamReset`](app/src/main/java/cc/machado/audioblackbox/audio/RingBuffer.kt) ([#51](https://github.com/alexandre-machado/audio-blackbox/issues/51), PR [#86](https://github.com/alexandre-machado/audio-blackbox/pull/86)).

---

## 8. Git & Worktree Conventions

- **Explicit-Path Staging**: `git add <file1> <file2>`, never `git add -A` / `git add .` (kept here because Codex `@dev` runs read AGENTS.md, not the mARC persona; worktree isolation and the general rule live in the mARC plugin, `skills/tech-lead/references/principles.md`).
- **Local SDK Configuration (`local.properties`)**:
  - Fresh git worktrees do not inherit `local.properties`. A `local.properties` file with `sdk.dir=<path-to-sdk>` must be present locally for Gradle builds (gitignored, never committed).
- **Tool Discipline**:
  - Maintainer environments filter file dump commands (`cat`, `head`, `sed`). Inspect file contents using structured read/view/grep tools; execute shell commands only for build, testing, and git operations.
- **Closing Keywords Are Checked Across Every Commit Body, Not Just the PR Body**:
  - This repository squash-merges, and the squash commit body **concatenates the body of every
    commit on the branch**. A `Fixes #NNN` left in an early commit therefore closes that issue on
    merge even when the PR body was deliberately repointed elsewhere.
  - Before merging, grep the whole branch, not the PR description:
    `git log origin/main..HEAD --format='%B' | grep -inE '\b(close[sd]?|fix(e[sd])?|resolve[sd]?)\b[[:space:]]*#[0-9]+'`
  - The regex is a **heuristic, not an exhaustive gate**: it misses colon-separated forms
    (`Closes: #123`) and cross-repo references (`Resolves org/repo#12`). Read the branch's commit
    list too; a clean grep is not proof.
  - When repointing a PR at a different issue, rewrite the offending **commit messages** too;
    editing the PR body alone is not enough. Verify issue states immediately after any merge.
  - Origin: [#270](https://github.com/alexandre-machado/audio-blackbox/pull/270) closed the
    still-live [#267](https://github.com/alexandre-machado/audio-blackbox/issues/267) this way
    on 2026-09-01, after a reviewer had correctly verified the PR body and nothing else.

---

## 9. Committed Screenshots Are CI-Generated

- **Never hand-edit or hand-update the Play Store listing images or hotsite screenshots** ([#228](https://github.com/alexandre-machado/audio-blackbox/issues/228), [#231](https://github.com/alexandre-machado/audio-blackbox/issues/231)):
  - `distribution/metadata/android/{en-US,pt-BR,es-ES,fr-FR,de-DE,it-IT}/images/phoneScreenshots/*.png` and `docs/assets/screenshot_*.png` are produced by `ScreenshotCaptureTest` on the CI emulator and copied onto their committed destinations by [`scripts/ci/refresh-store-captures.sh`](scripts/ci/refresh-store-captures.sh), not authored or retouched by hand.
  - The hotsite that shows `docs/assets/screenshot_*.png` is https://audioblackbox.machado.cc, served by a Cloudflare Worker (`cloudflare/`) from the Node generator in `site/`, which reads its sources from `docs/`. The old `alexandre.machado.cc/audio-blackbox` host 301-redirects there. The Jekyll build of `docs/` still runs and still deploys to GitHub Pages on `main` (`site.yml`) until Pages is retired ([#466](https://github.com/alexandre-machado/audio-blackbox/issues/466), open).
  - The `Android / Instrumented tests and screenshots` CI job (id `instrumented-tests`) runs that script every build, diffs the 21 destinations (18 store images across six locales plus 3 hotsite images) byte-for-byte against this run's captures, and auto-commits any drift onto a pull request's own branch (failing instead on a direct push to `main`, where auto-committing has nowhere safe to land). Twice before ([#227](https://github.com/alexandre-machado/audio-blackbox/pull/227), [#228](https://github.com/alexandre-machado/audio-blackbox/issues/228)) these images silently fell out of sync with the UI they claim to show because nothing checked them; this gate is what closes that gap.

- **CI concurrency: only PR runs are cancellable** (owner decision 2026-11-24, AB-2411-34):
  - `android.yml` and `infrastructure.yml` use `concurrency.group: ${{ github.workflow }}-${{ github.event_name == 'pull_request' && github.ref || github.run_id }}` with `cancel-in-progress: ${{ github.event_name == 'pull_request' }}`. A newer push to a PR branch cancels that branch's older run, so hosted builds and self-hosted instrumented tests do not spend time on obsolete SHAs.
  - Push to `main`, `v*` tags and `workflow_dispatch` (every Play upload, listing sync and deploy) get a group keyed by their own `run_id`, so they are **never cancelled or superseded**. Do not "simplify" the group to workflow + ref: GitHub replaces a *pending* run in the same group even with `cancel-in-progress: false`, so a shared `main` group would silently drop a middle merge's deploy. Job-level deploy group: `playstore-release-internal` for branch pushes (main → internal), `playstore-release-<run_id>` for `v*` tags (alpha) and `workflow_dispatch` (track/sync_only), always `cancel-in-progress: false`. An in-flight Play deploy is never cancelled. Only a *pending* main deploy can be superseded, and only by a newer main deploy to the same internal track, whose AAB has a higher versionCode and includes the older commit. Tag/dispatch deploys can never be superseded; if one overlaps a main deploy, the Play API rejects the second edit loudly (re-run it), never silently. `pages` and `custom-listing-diff-<PR>` are unchanged.
  - The bot's screenshot auto-commit on a PR is itself a push that does not trigger workflows (`action_required`); a human push on top (an empty commit is fine) re-runs CI for that SHA.
- **Play deploy kill switch** (owner order 2026-11-24, AB-2411-37): **currently `true`** by owner order (last set 2026-12-24; re-check with `gh variable list` before relying on it). The repository variable `PLAY_ENABLED` gates the `deploy-playstore` job in `android.yml` (`if: vars.PLAY_ENABLED != 'false' && ...`). The job is the only path that talks to Play (AAB upload, R8 mapping, listing sync, `sync_only`). With `PLAY_ENABLED=false`, merges to `main`, `v*` tags and `workflow_dispatch` still build and test, but the deploy job is **skipped**, so nothing reaches Play and no review restarts. It lives in Settings → Secrets and variables → Actions → Variables; see below for who flips it. While it is `false`, do not re-run a skipped deploy, and verify on each `main` run that `deploy-playstore` shows **skipped**. **Timing (observed 2026-11-25, run 45541569106):** the variable is read when a run or attempt is *created*. A run created before a flip keeps the old value: attempt 1 of that run, created while it was `false`, skipped the deploy after the flip to `true`. A re-run attempt created after the flip uses the new value: attempt 2 deployed versionCode 2021 to internal. To apply an unpause to a run created before the flip, re-run it once it has finished or been cancelled (GitHub only re-runs completed runs), and only if it is an `android.yml` run, which has the guard. Never re-run a pre-rename `ci.yml` run; see the permanent rule below. To make a pause stick, cancel every `main`/tag/dispatch run created before the flip, both queued and in progress: those runs keep the old value and would otherwise go on to deploy.
  - **Accepted risk (owner, 2026-11-24, AB-2411-41):** a run that uses an older workflow file (a `workflow_dispatch` on an old ref, a `v*` tag on an old commit, or a rerun of an old `main` run) runs the older `deploy-playstore`, which has no `PLAY_ENABLED` guard. The only effect is a Play deploy (AAB, R8 mapping, listing sync); no other job uses the Play secrets. **Rule while `PLAY_ENABLED=false`:** no `workflow_dispatch` on an old ref, no `v*` tag, and no rerun of an old `main` run that contains `deploy-playstore`. **Permanent rule after the `ci.yml` → `android.yml` rename (#473):** never push a `v*` tag on, dispatch on, or rerun a commit/run that predates `android.yml`. It would run the old `ci.yml` with versionCode `100 + old run number` (about 78x), below the `2000 + run` codes, and break the never-decreasing versionCode rule regardless of `PLAY_ENABLED`.
  - **Test version and final version (owner, 2026-12-24):** every merge to `main` that starts `android.yml` sends the bundle to the internal track by itself. That is a test version and it leaves the public store listing alone. The final version is a `workflow_dispatch` on `main` with `track=production`: it sends the bundle to production and syncs the listing, screenshots included. Only the owner orders a final version. Release notes and listing text need the owner's word before the merge that carries them. The engineering director may set `PLAY_ENABLED=false` to hold Play, for example during a review, and restores only a pause the director set. Only the owner releases a pause the owner set.
  - **Do not rerun `main` runs created before this rule** (up to `android.yml` run number 157), **push `v*` tags on commits preceding the rule, or use `workflow_dispatch` on those commits**: these actions use the older workflow, which can sync the public listing outside the owner-ordered final release (including when an old main push changed `distribution/metadata/`). This prohibition remains in force regardless of `PLAY_ENABLED`.
- **Outside contributors need approval for every run** (owner, 2026-11-24, AB-2411-39): the repository setting `fork-pr-contributor-approval` is `all_external_contributors`. Workflows from any outside contributor's fork PR wait for a maintainer to approve them, so they cannot reach the shared concurrency groups unreviewed (this mitigates the deploy-cancellation vector in #473's `@sec` SEC-1).

---

## 10. Pre-Merge Gate: `marc:sec` and `marc:rev` Markers

The process (dual `marc:sec` + `marc:rev` review, posted grep-verifiable markers, `reviewed-sha:`
at the current HEAD, `merge_gate.py`) comes from the mARC plugin: `skills/tech-lead/references/review-release.md`
and `agents/review.md` / `agents/security.md`. Every PR here must pass it before merge. What follows is
only what this repository adds or learned the hard way.

- **Repo review focus:** `marc:sec` checks the §1 permission allowlist, IPC surface and that audio
  never leaves the device; `marc:rev` checks §2/§3 non-vacuous tests, §7 concurrency invariants and
  performance contracts.
- **Legacy `@` markers:** `## @sec review` / `## @rev review` comments posted up to and including
  PR #525 stay valid; nothing needs reposting. Run the gate from mARC 26.11.25 or later: 26.11.14
  and earlier only read the `@` form and report a `marc:` marker as missing. (Owner question
  2026-12-02, AB-0212-07.) Dual-accept and handle escaping: mARC `scripts/merge_gate.py`, and
  `agents/review.md` "GitHub-bound text: escape team handles".
- **#207 merged before its markers existed.**
  [#207](https://github.com/alexandre-machado/audio-blackbox/pull/207) merged at `14:26:35Z`;
  the `@sec` marker landed 13 seconds later and the `@rev` one two minutes later, as an
  explicit **BLOCK**. **Absence of a marker is not a pass; it means the gate has not run** (general
  rule: mARC `skills/tech-lead/references/invariants-card.md`, "no inferring approval from silence").

### Every marker names the SHA it reviewed, and the CI conclusion for that SHA

The mARC gate does not check CI ("check CI separately"), so this repository adds four requirements:

- **State the CI conclusion for the reviewed SHA, checked with `gh pr checks`, not assumed.**
  On [#278](https://github.com/alexandre-machado/audio-blackbox/pull/278) (2026-09-02) both
  reviewers issued PASS at a SHA whose `Android / Instrumented tests and screenshots` job (then
  `instrumented-tests`) was failing; neither had looked. That failure turned out to be
  environmental, but nothing in the process would have distinguished it from a real regression.
  A green suite is not sufficient for a
  PASS, but a red one forbids issuing one silently.
- **Cite the run ID.** `gh pr checks` shows only the latest attempt: the #278 failure was attempt 1
  of run `33637986231`, attempt 2 went green, and the same command now shows nothing wrong. Re-check
  immediately before merging.
- **Wait for CI on the reviewed SHA, then post only the final verdict** (owner decision,
  2026-12-02, superseding the "post a marker that withholds the verdict" option left open by PR
  #526). Do not post a marker while any check for that SHA is queued or running, and never post a
  provisional or "withheld" marker: the one marker for a SHA carries exactly one
  `verdict: PASS|ADVISE|BLOCK` line, which is what `merge_gate.py` parses. If CI is still running
  when the review is otherwise done, wait; if the head moves meanwhile, review the new SHA.
- **A partial check list is expected on a docs-only PR; a missing workflow is not.**
  `android.yml` (renamed from `ci.yml` by #471/#473) has `paths-ignore` on both `push` and
  `pull_request`: `docs/**`, `**.md`, `.github/ISSUE_TEMPLATE/**`,
  `.github/pull_request_template.md`, `.gitignore`, `.gitattributes`, `.agents/**`, `LICENSE`.
  When every changed file matches that list (`gh pr diff <N> --name-only`), no `Android /` or
  `Play /` check appears, and that is correct. `site.yml` and `infrastructure.yml` have no
  `pull_request` path filter, so `Site / PR build, tests and dry-run` and
  `Infrastructure / Validate Cloudflare token plan` still run on every PR, and
  `gh run list --commit <sha>` lists those two workflows and no Android run (PR #526, head
  `f15b167`, 2026-12-02, is a real example). CI failed to run, rather than being skipped, when a
  changed file falls outside that list and there is still no Android run; when
  `gh run list --commit <sha>` shows no runs at all or runs in `action_required` (the screenshot
  bot's own push and outside-contributor fork PRs, see §9); or when a check stays queued with no
  runner. In those cases there is no CI conclusion yet, so no verdict.

Use the current display/check names from `gh pr checks` in the CI conclusion, not job ids.
For older PR markers, #471 renamed checks as follows (job ids remain unchanged):
`build` (CI) → `Android / Build, unit tests and lint`;
`instrumented-tests` → `Android / Instrumented tests and screenshots`;
`custom-listing-diff` → `Play / Custom listing diff`;
`deploy-playstore` → `Play / Publish bundle and sync listing`;
`build` (Pages) → `Site / Build and validate Jekyll`;
`deploy` → `Site / Deploy GitHub Pages`;
`validate-cloudflare` → `Site / Test and dry-run Cloudflare`;
`deploy-cloudflare` → `Site / Deploy Cloudflare`;
`cloudflare-ci-token` → `Infrastructure / Validate Cloudflare token plan`.

Workflow file migration (#471/#473): `ci.yml` → `android.yml`, `pages.yml` → `site.yml`,
`terraform.yml` → `infrastructure.yml` (all under `.github/workflows/`). Use new filenames
in dispatch commands, badges and filters; display names and job ids stay unchanged.
Renaming resets `GITHUB_RUN_NUMBER`. Android CI must set integer `VERSION_CODE_OFFSET=2000`;
versionCode = offset + run number (first run = 2001). Never lower the offset.
Absent-only fallback 100 preserves legacy numbering; malformed offsets fail. Play internal
already received 777, so CI release task graphs reject codes below `VERSION_CODE_FLOOR=778`.
Debug/test-only CI is exempt (normal PR runs still use 2000 + N). Local codes remain the
commit count. Names remain `v<UTC date>.<versionCode>-<sha7>` in CI and
`v<UTC date>.0-<sha7>-dev` locally.

### Verify the artifact, not the report

The general rule lives in mARC `skills/tech-lead/references/principles.md` ("Empirical verification
before the narrative", "No premature success on async flows"). The incidents behind it here: a
correct PR body while a stale commit body carried the closing keyword (#270, 2026-09-01; the rule
lives in §8); a merge that did not wait for the reviewers' marker comments, which were posted
after it and one of which was a BLOCK (#207, 2026-08-29; above in this section); a bundled `/security-review` skill run that came back scoped to the wrong
branch with an empty diff, a result that looks the same as "no findings" (PR #307, 2026-09-03,
recorded in #308; it was treated as inconclusive, which is the rule: that skill's output is never
an all-clear on its own); and a thorough review issued blind to a red pipeline (#278,
2026-09-02; above in this section).

A related trap is asserting **absence**. "I did not see X" is not "X is not there": a `Read` of
this very file once returned 156 of its 168 lines with no error and no truncation notice, and an
existing section was reported as missing (PR #278, 2026-09-02, `@rev` follow-up review).
Cross-check length (`wc -l`) before reporting anything absent — see §8's Tool Discipline for the general habit, and mARC
`skills/tech-lead/references/dispatch.md` for the `wc -l` check.

---

## 11. Foreground Service Start Eligibility Is Not the Same Gate as Background-Start Exemption

- **A `TileService` tap cannot start a `microphone`-type foreground service on Android 14+ (targetSdk 34+), and a Quick Settings tile was removed for exactly this reason ([#267](https://github.com/alexandre-machado/audio-blackbox/issues/267), [#273](https://github.com/alexandre-machado/audio-blackbox/issues/273) · 2026-09-01)**:
  - Android enforces **two distinct gates**, and a `TileService.onClick()` only clears the first:
    1. The Android 12+ *background FGS-start exemption* list includes generic UI-element interaction, so `startForegroundService()` called from `TileService.onClick()` succeeds at the call site.
    2. The separate, narrower *while-in-use permission eligibility* list (targetSdk 34+, required for a `microphone`-typed FGS's `startForeground()` call) covers only: system-component start, app-widget interaction, notification interaction, a `PendingIntent` from another visible app, device-policy-controller, `VoiceInteractionService`, and `START_ACTIVITIES_FROM_BACKGROUND`. **`TileService` is absent from this second list.**
  - The result: the tile's `startForegroundService()` call succeeds, then the service's own `startForeground(..., FOREGROUND_SERVICE_TYPE_MICROPHONE)` a moment later throws `SecurityException` — confirmed 14 times in production crash data. Because the crash happened before the process-static capture state could transition away from `Idle`, every subsequent tap re-entered the same start branch and crashed again; the tile's stop path was never reachable.
  - **[#79](https://github.com/alexandre-machado/audio-blackbox/issues/79) recorded the analogous lesson for the boot-completed path** (a `BroadcastReceiver`-initiated restart cannot reopen the mic from the background either) but that lesson was never generalized to the tile, and the tile shipped with the same defect. Treat this as one rule with two instances: **any caller that starts a `microphone`-typed foreground service on Android 14+ must be on the while-in-use eligibility list above, not merely on the broader background-start exemption list.** Before wiring a new trigger (tile, app widget, broadcast receiver, `PendingIntent`) to start recording, check it against the eligibility list first, not just "does `startForegroundService()` not throw."
  - The Quick Settings tile (`AudioBlackboxTileService`) was removed rather than repaired: its stop path was unreachable and it delivered zero working function, so nothing was lost. An app widget is a valid replacement trigger (app-widget interaction *is* on the eligibility list) and is tracked separately.
