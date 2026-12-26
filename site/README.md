# Standalone hotsite generator

Requires Node 20+ and npm. No Ruby/Jekyll or network access is needed during build/test after installation.

```sh
npm --prefix site ci --ignore-scripts
npm --prefix site run build
npm --prefix site test
```

`dist/` is a disposable, ignored asset tree, with the same unprefixed structure as Jekyll's `_site`. The Cloudflare workflow builds and deploys this tree; GitHub Pages retains its separate Jekyll build. Runtime dependencies: none. Pinned build-only dependencies: `yaml@2.9.1` (approved YAML data), `marked@15.0.12` (existing Markdown documentation). Playwright is a pinned development-only dependency for captures. All are locked in `package-lock.json`.

## Sources and templates

- `build.mjs` reads `docs/_data/landing/*.yml`, `docs/_data/languages.yml`, and `_config.yml`. Landing HTML/JSON-LD/interactive scripts are ported to ordinary JavaScript template modules under `templates/`; approved copy remains in YAML.
- `templates/layout.mjs` owns the only site header and footer. All six landings, the bilingual legal pages, 404, design prototype/legacy redirect, and public Markdown pages use this shell. Locale-specific approved labels and destinations vary; the structure stays identical. Legal translations remain EN/PT-BR at their existing shared URLs; no translations or locale-specific legal routes are invented.
- Legal body content and language-toggle scripts are read directly from `docs/release/{privacy-policy,terms}.html`. Existing design content/scripts and public Markdown documents also come directly from `docs/`.
- Landing CSS is extracted unchanged from the existing layout, documentation CSS is copied with front matter removed, and shared tokens come directly from `docs/design/index.html`. Only shell styling is new. The production analytics block (Google Tag Manager `gtm_id` and Clarity `clarity_id` from `docs/_config.yml`) is taken from the Jekyll sources, so both builds load the same tags.
- Sitemap, LLM files, IndexNow key and image assets are copied directly. Legal files stay `release/*.html` on disk: the Worker exposes their extensionless canonical URLs. README HTML routes remain absent, matching live 404 responses.

## Inventory and validation

`test/fixtures/live-inventory.json` records a serial curl GET capture: 55 URLs (25 successful responses, 22 redirects, 8 not-found responses), including all 15 sitemap entries, all locale variants, legal variants, 404 behavior, public documents and the legacy design redirect. Each record includes status, Location, canonical, hreflang, title, description, robots, full JSON-LD, types, social metadata and response SHA-256. URLs are percent-encoded before requests. This historical fixture is frozen. Stage (b) asserts each old URL redirects once to its new equivalent. `npm --prefix site run build && npm --prefix site run inventory` generates only `new-host-inventory.json` from local build output; review that fixture diff explicitly.

`npm --prefix site test` builds first, then runs offline `node --test`. Tests invoke the **actual Worker**, after invoking the production staging script, with a filesystem ASSETS adapter modeling `html_handling: none` and `not_found_handling: 404-page`. They compare response status/Location and full metadata, sitemap URLs/alternates, byte-identical source files, unified shell structure, links/assets/fragments, approved legal content, YAML/visible/structured FAQs and analytics loaders. This is not a real Cloudflare deployment test.

Optional non-vacuity check: `node site/scripts/check-mutations.mjs`. It mutates production templates to remove canonical metadata, omit the footer and break an image URL, requires the corresponding failing tests, then restores each source file in `finally` and rebuilds. No Git commands are used.

## Intentional differences

- One responsive, wrapping header/footer replaces the divergent navigation shells; all six language links appear in both. No hamburger interaction is required. The translated Pro-unlock link targets a new `#pricing` anchor at the existing approved download/pricing copy. Footer adds contact and language links. All approved landing navigation/footer text is retained (live comparison on 2026-11-25: zero missing labels in each of six locales). Existing links now open in the same tab; PT-BR terms retain their language anchor.
- The existing broken feature-document link to `app/src/.../Color.kt` now points to GitHub source. Store-listing asset links written relative to the repository root now resolve under the hosted site. Markdown document links use emitted `.html` destinations.
- Markdown is rendered with Marked instead of Kramdown; generated markup/typographic processing can differ. Metadata and source prose remain unchanged. Legal main content and approved product prose remain unchanged. Stage (b) intentionally migrates canonical/hreflang/social/schema identities to the new host, adds WebSite metadata and indexable robots, and keeps only HTML pages in the sitemap.
- The existing RAM calculator additionally estimates saved AAC/Opus sizes, with approximate-size, Opus-availability and binary-unit notes. These simulator strings remain the previously disclosed copy additions.
- New key in all six locales: `nav_pro`, whose value is “Pro” everywhere. It is the label the owner approved in the review captures; there was no existing Pro/pricing heading key to reuse.
- Static copying now omits Jekyll special/backup files, README.md and configured exclusions; `_config.yml` currently has no explicit exclude list.
- Browser visual review is deferred to the requested later impeccable pass; current validation covers generated content and routing, not rendered geometry.

## Cloudflare build and captures

The workflow runs a separate Node build/test job and uploads `site/dist` as
`cloudflare-site`. Both Cloudflare jobs stage it under `.staged/audio-blackbox/`
with a root 404 fallback. Push filters include site/** and the staging script. PRs run only a read-only Node build/test/stage/Wrangler dry-run job without secrets; all existing build/deploy jobs exclude pull_request. Both Cloudflare jobs invoke the tested staging script.
See [the runbook](../docs/development/cloudflare-hotsite.md) for validation and rollback.

Capture five representative pages at both requested viewports:

```sh
npm run build
npx playwright install chromium
node scripts/capture.mjs
```

Set `PLAYWRIGHT_BROWSERS_PATH` for a custom writable browser cache.
Captures go to ignored `site/captures/`; the local server closes after capture.
The saved-file calculator keeps the existing binary MB convention (1,048,576 bytes,
MiB), with a visible unit note. Rates follow the app's AAC and Opus encoders;
estimates exclude container overhead and codec variability.

## Redesign assets

All six landing pages use `home.css` and `templates/home{Body,Head,Script}.mjs` (the old `landing.css`/`landingBody.mjs` path is gone; Jekyll keeps its own `docs/_layouts/landing.html`). `shell.css` is the shared header/footer/menu for every generated page. The header menu collapses behind a button at <=900px only when JS has set the `js` class on `<html>`; without JS the menu is simply visible. New optional landing keys (`slogan`, `feature_lookback_details`, `feature_lookback_details_summary`, `feature_network_short`) are rendered only when a locale defines them, and `overview_privacy` only when present, so locales get the approved texts when their translations land. `featureList[0]` in the JSON-LD concatenates `feature_lookback_desc` and `feature_lookback_details` when the latter exists.

**The published app images follow the version in production.** When a production release succeeds, `site-after-release.yml` runs `site.yml`, which finds that release (`scripts/ci/site-production-release.sh`), rebuilds the app images from its store captures and writes its version on the design page (`scripts/ci/site-production-media.sh`). Every other deploy does the same, so a test version never shows on the site. **The committed images serve local and PR builds, which never install sharp.** `sharp` is pinned (0.35.5, Apache-2.0; its prebuilt libvips binaries are LGPL-3.0-or-later and only run on the maintainer's machine and in the deploy's build job, and are never distributed) in `tools/images/package.json`, outside `site/package.json`, so `npm ci` in `site/` does not fetch it.

```sh
npm --prefix site/tools/images ci            # tools/images/.npmrc sets ignore-scripts=true
node site/scripts/build-images.mjs        # writes docs/assets/img/* (all 6 locales) and manifest.json
```

The script only crops (rows 70..1790 of each store capture), downscales and compresses (AVIF q52, WebP q80, palette PNG); it never edits screen content. Sources: `docs/assets/icon.png` and `distribution/metadata/android/<locale>/images/phoneScreenshots/{1_dashboard,2_gallery}.png` for the six locales, which CI regenerates (AGENTS.md section 9). `docs/assets/img/manifest.json` stores the sha256 of every source and output; `test/images.test.mjs` (part of `npm test`) fails when the icon changed or a derivative was edited by hand. The store captures are owned by Android CI, which refreshes them on UI PRs: for those the test only prints a diagnostic. The published site does not need a commit; rerun `node site/scripts/build-images.mjs` and commit `docs/assets/img` only to refresh local and PR builds, or after changing the icon, crop or sizes. If a production run uploads the app but fails later (for example in the listing sync), run `site.yml` on main by hand: it finds the uploaded version.

`scripts/build-og.mjs` renders the 1200x630 share images with Playwright (Chromium; fonts come from fonts.googleapis.com at render time, so the PNGs are not byte-reproducible). The six PNGs in `docs/assets/` are approved fixed assets (AB-2911-38) and are not regenerated by CI or by tests; `og-home-b.png` is English and `og-home-b-<lang>.png` the others. They were produced with `node site/scripts/build-og.mjs --tagline "<text>" --out docs/assets/<file>` using the owner-approved slogan of each locale (`slogan` in `docs/_data/landing/<lang>.yml`) with a manual line break:

| File | `--tagline` | sha256 (first 16) |
|---|---|---|
| `og-home-b.png` | `Save the recent past,<br>on demand.` | e08dff5fe8ddda9e |
| `og-home-b-pt-br.png` | `Salve o passado recente,<br>quando quiser.` | e1996eb70c60f9cd |
| `og-home-b-es.png` | `Guarda el pasado reciente<br>cuando quieras.` | 6fec8cd44626403c |
| `og-home-b-fr.png` | `Sauvegardez le passé récent,<br>quand vous voulez.` | bd8dd59f1c139581 |
| `og-home-b-de.png` | `Speichere die jüngste<br>Vergangenheit, wann du willst.` | 95144d666175c544 |
| `og-home-b-it.png` | `Salva il passato recente,<br>quando vuoi.` | f666c16d28ec3f8a |

They are the `og:image`/`twitter:image` of the six home pages (other pages keep `feature_graphic.png`).
