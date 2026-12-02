import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join, dirname } from 'node:path';
import { parse } from 'yaml';
import { escape } from '../lib.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const languages = parse(readFileSync(join(root, '../docs/_data/languages.yml'), 'utf8'));
const html = (lang, slug = '') => readFileSync(join(root, 'dist', lang.path.slice(1), slug, 'index.html'), 'utf8');
const emoji = /\p{Extended_Pictographic}/u;

for (const language of languages) {
  test(`${language.lang}: home uses locale screenshots that exist, og-home-b and a reachable menu`, () => {
    // Oracle: a missing srcset target (a locale without derivatives), a stale og:image, a menu button
    // that does not control the menu, or a visible emoji used as an icon fails here; <img src> alone is
    // checked by the generic link test, srcset and <source> are not.
    const page = html(language);
    const lang = language.lang.toLowerCase();
    const urls = [...page.matchAll(/srcset="([^"]+)"/g)].flatMap(m => m[1].split(',').map(s => s.trim().split(/\s+/)[0]));
    assert.ok(urls.some(u => u.includes(`app-dashboard-${lang}-`)), 'dashboard derivatives for this locale');
    for (const url of urls) assert.ok(existsSync(join(root, 'dist', url.replace(/^\//, ''))), `${language.lang}: missing ${url}`);
    const t = parse(readFileSync(join(root, `../docs/_data/landing/${lang}.yml`), 'utf8'));
    const image = `https://audioblackbox.machado.cc/assets/og-home-b${lang === 'en' ? '' : '-' + lang}.png`;
    assert.ok(page.includes(`<meta property="og:image" content="${image}">`), `${language.lang}: og:image`);
    assert.ok(page.includes(`<meta name="twitter:image" content="${image}">`), `${language.lang}: twitter:image`);
    assert.ok(page.includes('<meta property="og:image:width" content="1200">') && page.includes('<meta property="og:image:height" content="630">'));
    assert.ok(page.includes(`<meta property="og:image:alt" content="${escape(t.og_image_alt)}">`), `${language.lang}: alt describes this locale's image`);
    assert.ok(existsSync(join(root, 'dist/assets', image.split('/').pop())), 'image file shipped');
    assert.match(page, /<button type="button" class="site-menu-toggle" aria-expanded="false" aria-controls="site-menu"/);
    assert.ok(page.includes('id="site-menu"'));
    assert.equal((page.match(/<h1\b/g) || []).length, 1);
    const main = page.match(/<main>([\s\S]*?)<\/main>/)[1].replace(/<script[\s\S]*?<\/script>/g, '');
    assert.ok(!emoji.test(main), `${language.lang}: emoji visible in main: ${main.match(emoji)}`);
    const header = page.match(/<header[^>]*data-site-header[\s\S]*?<\/header>/)[0];
    assert.ok(!emoji.test(header.replace(/<span class="emoji"[^>]*>[^<]*<\/span>/, '')), 'emoji only inside the hidden span');
  });
}
test('EN: slogan stays on the home; the Formats/limits/recovery details, #privacy link and JSON-LD featureList sit where their content moved', () => {
  const t = parse(readFileSync(join(root, '../docs/_data/landing/en.yml'), 'utf8'));
  const page = html(languages[0]);
  const features = html(languages[0], 'features/');
  assert.ok(page.includes(`<p class="slogan">${t.slogan}</p>`));
  assert.match(features, /<details class="more">\s*<summary>Formats, limits and recovery<\/summary>/);
  assert.ok(features.includes('<a href="#privacy">'), 'card links to the privacy block on the same page');
  assert.ok(features.includes('<section id="privacy">'), 'the target of that link exists on the same page');
  const ld = [...page.matchAll(/<script type="application\/ld\+json">([\s\S]*?)<\/script>/g)].map(m => JSON.parse(m[1])).find(d => d['@type'] === 'MobileApplication');
  const first = ld.featureList[0];
  assert.ok(first.includes('Just played a riff') && first.includes('Opus may be unavailable on some devices'), 'featureList[0] concatenates visible + details');
});

for (const language of languages) {
  test(`${language.lang}: approved texts render (slogan on home; details, #privacy link and full privacy block on /features/; JSON-LD keeps both lookback parts)`, () => {
    // Oracle: a locale whose YAML lost a key, a card that links nowhere, a privacy block without the Billing
    // text, or a featureList that drops the details part fails here.
    const lang = language.lang.toLowerCase();
    const t = parse(readFileSync(join(root, `../docs/_data/landing/${lang}.yml`), 'utf8'));
    const page = html(language);
    const features = html(language, 'features/');
    const strip = v => v.replace(/<[^>]*>/g, '');
    assert.ok(page.includes(`<p class="slogan">${t.slogan}</p>`));
    assert.match(features, new RegExp(`<details class="more">\\s*<summary>${t.feature_lookback_details_summary}</summary>`));
    assert.ok(features.includes(escape(t.feature_lookback_details) ) || features.includes(t.feature_lookback_details), 'details body');
    assert.ok(features.includes(`<a href="#privacy">${t.feature_network_short}</a>`));
    assert.ok(features.includes(`<p>${t.privacy_desc}</p>`), 'block D shown in full');
    assert.ok(!('overview_privacy' in t));
    const ld = [...page.matchAll(/<script type="application\/ld\+json">([\s\S]*?)<\/script>/g)].map(m => JSON.parse(m[1])).find(d => d['@type'] === 'MobileApplication');
    assert.equal(ld.featureList[0], strip(t.feature_lookback_desc + ' ' + t.feature_lookback_details));
    assert.equal(ld.featureList[1], strip(t.feature_network_desc));
  });
}
