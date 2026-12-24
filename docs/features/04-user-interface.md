# Module 4 — User Interface

*The user-facing screens to operate the dashcam.*

Tracked in [#6](https://github.com/alexandre-machado/audio-blackbox/issues/6)
(dashboard) and [#7](https://github.com/alexandre-machado/audio-blackbox/issues/7)
(gallery, player, share).

The design system is Material 3 (stable 1.4.0 line, no alpha-only Material 3
Expressive components) themed with a US aviation/cockpit-avionics brand palette
(`FlightOrange`, annunciator green/amber/red, cockpit dark base), per
[#220](https://github.com/alexandre-machado/audio-blackbox/issues/220). This
supersedes the original stock-Material-3-only decision in
[#9](https://github.com/alexandre-machado/audio-blackbox/issues/9), which PR
[#186](https://github.com/alexandre-machado/audio-blackbox/pull/186) shipped without
updating this document. The design-system spec of record is the living prototype at
[`docs/design/index.html`](../design/index.html); [`ui/theme/Color.kt`](../../app/src/main/java/cc/machado/audioblackbox/ui/theme/Color.kt)
is its Compose implementation, not the other way around, and it does not yet match
the spec on every token (see `AGENTS.md` §5 for the known divergences). See `AGENTS.md` §5 for the semantic colour-role rules (green = OK/recording, amber =
paused/caution, red = error/warning, orange = brand CTA). Per
[#225](https://github.com/alexandre-machado/audio-blackbox/issues/225), the app is permanently dark on
the fixed cockpit ground (`CockpitSlate` / `CockpitPanel`), with dynamic wallpaper color disabled.

## Main Dashboard
The Cockpit dashboard shows the continuous-recording switch, a warning that switching it off discards
unsaved audio, the "REMOVE BEFORE FLIGHT" standby tag (which can be dragged off or activated to arm
the recorder, `#284`), a live segmented VU meter in dBFS, and a large elapsed-time readout above the
segmented circular-buffer bar. Paused
(microphone in use, such as during a phone call) and error states are visually and semantically distinct
from recording and standby.

## Main Action Buttons (`Save` & `Live`)
Below the engine panel, the large orange `Save` button is the primary action. A smaller dark `Live`
button follows it (`#543`, superseding the side-by-side placement from `#335`):
- **`Save` (Lookback):** shows the actual audio duration held in memory and writes the buffered audio since the last save (or the full buffer on the first save) to a local `.m4a` (AAC, default) or `.ogg` (Opus) file. It advances the export floor (`#121`, `#410`) so consecutive saves never overlap. It has a neutral face and a clear "No audio yet" caption when nothing new is buffered.
- **`Live` (Continuous forward recording):** opens a single file that preserves the buffered past (`.aac` ADTS with AAC, playable while recording, or `.ogg` with Opus, to be played after recording ends) and keeps recording until the user taps `Save & end` (or `Stop`, which also saves it). Live recording time is limited to 2 hours on the free plan, then the file is saved automatically. The file can exceed 2 hours because it includes the buffered past. A one-time Pro unlock removes the live time limit.

## Success notices and retained outcomes (AB-2412-01)

A successful Save or user-ended Live recording shows a floating cockpit notice instead of a card.
It uses CockpitSlate, a fine frame, RADIUS_SM corners and a green mark. The existing localized
filename text is limited to two ellipsized lines; TalkBack receives the complete success title
and filename through a polite live region. The notice sits above pinned Save, or above the tabs
when Save scrolls. It takes no layout space, does not scroll content and intercepts no touches.
The newest result replaces the previous notice. Its default lifetime is four seconds, extended
by the system accessibility recommendation. Consumption happens when shown, so switching tabs
or restoring the screen never replays it.

Errors keep their cards, retry/copy/share actions and one-time auto-scroll. A Live success with
the engine's `freeLimitReached` flag keeps its card and Pro offer, also with auto-scroll.

## Shared cockpit v3 surfaces

Dashboard, Recordings and Avionics share the same badge-free `ScreenHeader`: ExtraBold 24sp title,
orange monospace subtitle and dashed rule. Refresh has its own 48dp slot, stacked below the subtitle
at large text. Cards, introduction and `AvionicsModal` share `ChassisPlate` (8dp corners, frame and
four rivets); internal options, retention controls and specifications share `InstrumentWell`.
Selected options retain an orange frame. Buttons use RADIUS_SM corners, with one filled orange
primary action per card; playback is a 48dp orange key. The dashboard's striped Save is unchanged
and remains exclusive to that screen. Ordinary orange buttons use dark ink for 4.5:1 text contrast.

`SCREEN_GUTTER = 16.dp` supplies all four outer insets, including compact height and introduction.
Compact dashboard layouts reduce internal spacing to keep the complete memory readout and tape
above Save on 360×780 and 411×731 phone viewports. Large text can move controls into the scroll
area, whose viewport always stops above pinned controls and tabs. Labels, specifications and
confirmations wrap/scroll at 200% text in all six locales; legal wording and purchase behavior
are unchanged.

## Save audio format

Save audio format is free, with no Pro unlock required: AAC (default) saves .m4a files with Save, or choose Opus (.ogg) for both Save and Live. AAC (.m4a): wider compatibility. Opus (.ogg): smaller voice files. Some players and messaging apps may not open them. With AAC selected: Live stays AAC (.aac), playable while recording. Wait until recording ends to play Opus audio. If the app closes unexpectedly, saved audio may be recoverable, but the ending may be lost and some players may not open the file. On reopening after an unexpected close, Opus audio already written is recovered; the incomplete final Ogg page is discarded, so the ending may be lost. Opus may be unavailable on some devices; the option is disabled with the reason shown.

## Local Gallery
A list view of previously saved audio files (`blackbox_*`), sorted by date and time, sourced from
MediaStore (`MediaStoreSink.queryRecordings`) so it cannot drift from what is actually on disk.
Filenames occupy one line with middle ellipsis; expanded specifications retain the complete name.
Playback, share and delete each have a 48dp target.

## Embedded Player
In-app playback of saved files, with play/pause, a scrub bar and elapsed/total time. Playback
requests audio focus and does not interfere with a recording still running in the background.

## Share Action
Integration with the Android Share `Intent` to send an exported file to messaging apps or
email, using the recording row's MIME type (`audio/mp4` for `.m4a` AAC exports) and granting temporary read permission to the receiver.

## Validation for AB-2412-01

Unit coverage exercises outcome routing, real ViewModel consumption across resubscription, and
the text/background contrast pairs. Instrumented coverage exercises notice replacement, expiry
with an accessibility timeout, no replay after restoration/tab return, unchanged layout/scroll
range, touch pass-through, retained error/free-limit cards, shared gutters, and Portuguese refresh
bounds at 100% and 200%, introduction gutters at both phone sizes in all six locales, and
confirmation title/actions at 200%. Tests declare production oracles. The diagnostic modal puts
its page entries and actions in one scroll viewport so enlarged controls remain reachable.

These changes were reviewed statically only: the task forbids Gradle, emulator and network use.
Compilation, lint, JVM/instrumented execution, TalkBack/device inspection and targeted mutation
verification remain pending CI/device access. Suggested mutations: put success back in the
scrollable outcome predicate; remove notice consumption or timeout; replace an outer gutter with
24dp/12dp; overlay refresh on the subtitle. Each corresponding test must fail before reverting.
