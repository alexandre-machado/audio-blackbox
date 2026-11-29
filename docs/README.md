# Documentation

## MVP feature specification

The full feature breakdown, one document per module:

| Module | Document | Tracking |
| --- | --- | --- |
| 1 — Capture & Memory Core | [features/01-capture-and-memory-core.md](features/01-capture-and-memory-core.md) | [#2](https://github.com/alexandre-machado/audio-blackbox/issues/2) |
| 2 — Android Integration & Background Survival | [features/02-android-integration.md](features/02-android-integration.md) | [#3](https://github.com/alexandre-machado/audio-blackbox/issues/3), [#4](https://github.com/alexandre-machado/audio-blackbox/issues/4) |
| 3 — Export Engine | [features/03-export-engine.md](features/03-export-engine.md) | [#5](https://github.com/alexandre-machado/audio-blackbox/issues/5) |
| 4 — User Interface | [features/04-user-interface.md](features/04-user-interface.md) | [#6](https://github.com/alexandre-machado/audio-blackbox/issues/6), [#7](https://github.com/alexandre-machado/audio-blackbox/issues/7) |

## Testing

[testing/tiers.md](testing/tiers.md) — the three test tiers (JVM unit, emulator-based
instrumented, scripted S25 smoke), what each covers, and the single command to run each one.
See also [development/running-on-device.md](development/running-on-device.md) for connecting to
the S25 in the first place.

## Search & AI discoverability

- **Stage (b) canonical site (owner-gated cutover):** https://audioblackbox.machado.cc/
- **Sitemap:** https://audioblackbox.machado.cc/sitemap.xml, emitted from `docs/sitemap.xml`.
- **Robots:** `docs/robots.txt` is now served at the new host root and advertises that sitemap.
  The personal host's `https://alexandre.machado.cc/robots.txt` remains outside this repository's route.
- **Legacy links:** `https://alexandre.machado.cc/audio-blackbox/` and descendants permanently
  redirect to new canonical equivalents. Keep the old Worker route indefinitely.
- See [the stage (b) inventory and activation gates](development/cloudflare-hotsite.md#stage-b-inventory).
- Search Console / Bing Webmaster verification and backlink work are tracked in the companion
  discoverability issue, not here.

## Decisions

- **Design system** — Material 3 (stable 1.4.0 line) themed with the US
  aviation/cockpit-avionics brand palette. Originally decided as stock-Material-3-only
  in [#9](https://github.com/alexandre-machado/audio-blackbox/issues/9); superseded by
  [#220](https://github.com/alexandre-machado/audio-blackbox/issues/220) once PR
  [#186](https://github.com/alexandre-machado/audio-blackbox/pull/186) shipped the
  avionics theme and the owner ratified it as the system of record.
  [`docs/design/index.html`](design/index.html) is the **spec of record** for this
  theme (its `:root` tokens are canonical); `ui/theme/Color.kt` is the Compose
  implementation of that spec and currently diverges from it on several tokens — see
  `AGENTS.md` §5 for the known gaps.
