import { createHash } from 'node:crypto';
import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { readFileSync, existsSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join, dirname } from 'node:path';
import { parse } from 'yaml';
import { metadata, sitemap, attrs, decode } from './html.mjs';

// Multi-page hotsite (#528). Every expectation below is written out by hand: nothing is imported from the build's
// own page map, so a page that disappears from the generator cannot also disappear from its test.
const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const dist = join(root, 'dist');
const origin = 'https://audioblackbox.machado.cc';
const locales = [['en', ''], ['pt-BR', 'pt-br/'], ['es', 'es/'], ['fr', 'fr/'], ['de', 'de/'], ['it', 'it/']];
const slugs = ['', 'how-it-works/', 'use-cases/', 'use-cases/musicians/', 'use-cases/journalists/', 'features/', 'specs/', 'pro/', 'faq/', 'download/'];
const read = path => readFileSync(join(dist, path, 'index.html'), 'utf8');
const data = lang => parse(readFileSync(join(root, `../docs/_data/landing/${lang.toLowerCase()}.yml`), 'utf8'));
const everyPage = locales.flatMap(([lang, prefix]) => slugs.map(slug => ({lang, prefix, slug, path: prefix + slug, url: `${origin}/${prefix}${slug}`})));
const scripts = html => [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(m => m[1]);

test('all ten pages exist in all six locales (60 pages), each with the right html lang', () => {
  // Oracle: a page missing from any locale, or rendered in the wrong language, fails.
  assert.equal(everyPage.length, 60);
  for (const p of everyPage) {
    assert.ok(existsSync(join(dist, p.path, 'index.html')), `missing ${p.path}`);
    assert.ok(read(p.path).includes(`<html lang="${p.lang}">`), p.path);
  }
});

test('expired Pro offer is absent from every sales page and LLM file, while the legal entitlement remains', () => {
  // Oracle: restoring the promotion with or without its date in any locale, including FAQ JSON-LD or the home Offer, fails.
  const expired = /Early[- ]bird Pro|Pro grátis para quem chega cedo|Pro gratis para quienes llegan pronto|Pro gratuit pour les premiers arrivés|Pro kostenlos für Frühentschlossene|Pro gratis per chi arriva prima|December 19|19 de (?:dezembro|diciembre)|19 décembre|19\. Dezember|19 dicembre/i;
  for (const p of everyPage) assert.doesNotMatch(read(p.path), expired, p.path);
  for (const name of ['llms.txt', 'llms-full.txt']) {
    assert.doesNotMatch(readFileSync(join(dist, name), 'utf8'), expired, name);
  }
  const terms = readFileSync(join(dist, 'release/terms.html'), 'utf8');
  assert.match(terms, /Installs before December 20, 2026/);
  assert.match(terms, /Instalações anteriores a 20 de dezembro de 2026/);
});

test('each Pro page still links to the Google Play listing', () => {
  // Oracle: removing the promotion must not strand Pro visitors without the install action.
  for (const [lang, prefix] of locales) {
    assert.match(read(`${prefix}pro/`), /<a href="https:\/\/play\.google\.com\/store\/apps\/details\?id=cc\.machado\.audioblackbox"/, lang);
  }
});

test('every page: one h1, self canonical, og:url/title/description/image, hreflang for all six languages and x-default', () => {
  // Oracle: a second h1, a canonical pointing elsewhere or an og tag left out of one page fails.
  for (const p of everyPage) {
    const html = read(p.path);
    assert.equal((html.match(/<h1\b/g) || []).length, 1, `${p.path}: h1`);
    const m = metadata(html);
    assert.equal(m.canonical, p.url, `${p.path}: canonical`);
    assert.deepEqual(m.hreflang, locales.map(([lang, prefix]) => ({lang, href: `${origin}/${prefix}${p.slug}`})).concat([{lang: 'x-default', href: `${origin}/${p.slug}`}]).sort((a, b) => a.lang.localeCompare(b.lang)), `${p.path}: hreflang`);
    const prop = key => m.social.filter(s => (s.property ?? s.name) === key).map(s => s.content);
    assert.deepEqual(prop('og:url'), [p.url], `${p.path}: og:url`);
    for (const key of ['og:title', 'og:description', 'twitter:title', 'twitter:description']) assert.ok(prop(key).length === 1 && prop(key)[0].length > 10, `${p.path}: ${key}`);
    assert.deepEqual(prop('og:image'), [`${origin}/assets/og-home-b${p.lang === 'en' ? '' : '-' + p.lang.toLowerCase()}.png`], `${p.path}: og:image`);
    assert.ok(m.description && m.description.length > 20, `${p.path}: description`);
    assert.equal(m.robots, 'index,follow,max-image-preview:large');
  }
});

test('hreflang is reciprocal: every alternate page lists the same set, and each locale page links back', () => {
  // Oracle: one page declaring an alternate that does not point back (or at a different slug) fails.
  for (const p of everyPage) {
    const mine = metadata(read(p.path)).hreflang;
    for (const alt of mine) {
      const path = new URL(alt.href).pathname.slice(1);
      assert.ok(existsSync(join(dist, path, 'index.html')), `${p.path} -> ${alt.href} does not exist`);
      const theirs = metadata(read(path));
      assert.deepEqual(theirs.hreflang, mine, `${p.path} <-> ${path}`);
      assert.ok(theirs.hreflang.some(h => h.href === p.url && h.lang === p.lang), `${path} does not link back to ${p.url}`);
    }
  }
});

test('analytics loaders (GTM and Clarity) appear exactly once on all 60 pages', () => {
  // Oracle: a page built without the production analytics block, or with it twice, fails.
  for (const p of everyPage) {
    const html = read(p.path);
    for (const loader of ['googletagmanager.com/gtm.js', 'clarity.ms/tag']) assert.equal(html.split(loader).length - 1, 1, `${p.path}: ${loader}`);
  }
});

test('sitemap lists the 60 localized pages, six comparison pages, and 7 pages without translation', () => {
  // Oracle: a page left out of the sitemap, an alternate missing from one entry or a stale hreflang fails.
  const entries = sitemap(readFileSync(join(dist, 'sitemap.xml'), 'utf8'));
  const expectedUrls = everyPage.map(p => p.url).concat([...locales.map(([, prefix]) => `${prefix}comparison/`), 'design/', 'features/01-capture-and-memory-core.html', 'features/02-android-integration.html', 'features/03-export-engine.html', 'features/04-user-interface.html', 'release/privacy-policy', 'release/terms'].map(x => `${origin}/${x}`)).sort();
  assert.deepEqual(entries.map(e => e.url), expectedUrls);
  for (const p of everyPage) {
    const entry = entries.find(e => e.url === p.url);
    assert.deepEqual(entry.alternates.map(a => [a.hreflang, a.href]), locales.map(([lang, prefix]) => [lang, `${origin}/${prefix}${p.slug}`]).concat([['x-default', `${origin}/${p.slug}`]]).sort((a, b) => a[0].localeCompare(b[0])), p.url);
  }
});

test('seven-app comparison exists in all six languages with reciprocal metadata, identical links and facts', () => {
  // Oracle: a missing translation, app, source, number, language route or corrected fact fails.
  const alternates = locales.map(([lang, prefix]) => [lang, `${origin}/${prefix}comparison/`]).concat([['x-default', `${origin}/comparison/`]]).sort((a, b) => a[0].localeCompare(b[0]));
  const labelsByLanguage = {
    en: ['Recent audio', 'History window', 'Saved files', 'Ads', 'License', 'Price and purchases', 'Minimum Android', 'Install', 'Version and date'],
    'pt-BR': ['Áudio recente', 'Janela de histórico', 'Arquivos salvos', 'Anúncios', 'Licença', 'Preço e compras', 'Android mínimo', 'Onde instalar', 'Versão e data'],
    es: ['Audio reciente', 'Ventana de historial', 'Archivos guardados', 'Anuncios', 'Licencia', 'Precio y compras', 'Android mínimo', 'Instalación', 'Versión y fecha'],
    fr: ['Audio récent', "Durée d'historique", 'Fichiers sauvegardés', 'Publicités', 'Licence', 'Prix et achats', 'Android minimum', 'Installation', 'Version et date'],
    de: ['Jüngstes Audio', 'Verlaufsdauer', 'Gespeicherte Dateien', 'Werbung', 'Lizenz', 'Preis und Käufe', 'Android-Mindestversion', 'Installation', 'Version und Datum'],
    it: ['Audio recente', 'Durata della cronologia', 'File salvati', 'Pubblicità', 'Licenza', 'Prezzo e acquisti', 'Android minimo', 'Installazione', 'Versione e data']
  };
  const entries = sitemap(readFileSync(join(dist, 'sitemap.xml'), 'utf8'));
  let sourceLinks, contentLinks, numericFacts;
  for (const [lang, prefix] of locales) {
    const comparisonPath = `${prefix}comparison/`;
    const html = read(comparisonPath);
    const pageUrl = `${origin}/${comparisonPath}`;
    const meta = metadata(html);
    assert.equal(meta.canonical, pageUrl);
    assert.deepEqual(meta.hreflang.map(a => [a.lang, a.href]), alternates);
    assert.ok(meta.jsonLdTypes.includes('BreadcrumbList'));
    assert.deepEqual(entries.find(e => e.url === pageUrl).alternates.map(a => [a.hreflang, a.href]), alternates);
    assert.match(read(`${prefix}faq/`), new RegExp(`href="/${comparisonPath}"`));
    assert.doesNotMatch(read(prefix), /href="[^"]*comparison\//);
    for (const [otherLang, otherPrefix] of locales) assert.match(html, new RegExp(`href="/${otherPrefix}comparison/" lang="${otherLang}"`), `${lang}: ${otherLang} language switch`);
    const table = html.match(/<table>[\s\S]*?<\/table>/)[0];
    const rows = [...table.matchAll(/<tr>[\s\S]*?<\/tr>/g)].slice(1);
    assert.equal(rows.length, 7);
    const names = ['Audio Blackbox', 'Reverb', 'Echo', 'Gecko', 'good-echo', 'Alibi', 'Life Recorder'];
    const ids = ['audio-blackbox', 'reverb', 'echo', 'gecko', 'good-echo', 'alibi', 'life-recorder'];
    assert.equal((table.match(/<a\b/g) || []).length, names.length, `${lang}: only app names are linked`);
    for (const [i, row] of rows.entries()) assert.match(row[0], new RegExp(`<td><a href="#${ids[i]}">${names[i]}</a></td>`), `${lang}: ${names[i]} links to its block`);
    const blocks = [...html.matchAll(/<section class="comparison-app" id="[^"]+">([\s\S]*?)<\/section>/g)].map(m => m[1]);
    assert.equal(blocks.length, names.length, `${lang}: one block per app`);
    for (const id of ids) assert.ok(html.includes(`<section class="comparison-app" id="${id}">`), `${lang}: #${id} target`);
    const comparisonContent = html.match(/<main class="container markdown-body comparison-body">([\s\S]*?)<\/main>/)[1];
    const allLinks = [...comparisonContent.matchAll(/href="([^"]+)"/g)].map(m => m[1]).sort();
    if (contentLinks) assert.deepEqual(allLinks, contentLinks, `${lang}: same destinations throughout the page`);
    else contentLinks = allLinks;
    const numbers = [...rows.map(row => row[0]), ...blocks].map(part => {
      const plain = part.replace(/<[^>]*>/g, ' ').replace(/&#39;|&#x27;/gi, "'").replace(/\b(December|November|September|July)\b/g, month => ({December:'12',November:'11',September:'09',July:'07'})[month]);
      return [...plain.matchAll(/\d+/g)].map(m => Number(m[0])).sort((a, b) => a - b);
    });
    if (numericFacts) assert.deepEqual(numbers, numericFacts, `${lang}: same numeric facts in table and blocks`);
    else numericFacts = numbers;
    const labels = labelsByLanguage[lang];
    for (const [i, block] of blocks.entries()) {
      assert.match(block, new RegExp(`<h3>${names[i]}</h3>`));
      const fields = [...block.matchAll(/<dt>(.*?)<\/dt>/g)].map(m => m[1]);
      assert.deepEqual(fields, labels, `${lang}: ${names[i]} fields`);
    }
    const sourceHeading = {en:'Sources','pt-BR':'Fontes',es:'Fuentes',fr:'Sources',de:'Quellen',it:'Fonti'}[lang];
    const sources = html.match(new RegExp(`<h2>${sourceHeading}</h2>([\\s\\S]*?)</main>`))[1];
    const links = [...sources.matchAll(/href="([^"]+)"/g)].map(m => m[1]).sort();
    if (sourceLinks) assert.deepEqual(links, sourceLinks, `${lang}: same source links`);
    else sourceLinks = links;
    for (const url of ['app.smallthingz.reverb', 'eu.mrogalski.saidit', 'com.anant.gecko', 'com.goodecho.app', 'app.myzel394.alibi', 'com.record.liferecorder', 'cc.machado.audioblackbox']) assert.ok(sources.includes(url), `${lang}: ${url} source`);
    assert.match(sources, lang === 'en' ? /December 29, 2026/ : lang === 'de' ? /29\.12\.2026/ : /29\/12\/2026/);
    assert.match(sources, /actions\/runs\/51996817523/);
    assert.match(blocks[0], /2222/);
    assert.match(blocks[0], lang === 'en' ? /December 26, 2026/ : lang === 'de' ? /26\.12\.2026/ : /26\/12\/2026/);
    assert.doesNotMatch(blocks[0], /December 10, 2026|10\/12\/2026|Version not reported|Versão não informada/);
    // Oracle: the corrected comparison must expose the published limits and formats in every view.
    assert.match(rows[2][0], /WAV/);
    assert.match(blocks[2], /WAV/);
    assert.match(blocks[2], /2 (?:or|ou|oder|o) 6 (?:hours|horas|heures|Stunden|ore)/);
    assert.match(rows[5][0], /AAC/);
    assert.match(blocks[5], /23 (?:hours|horas|heures|Stunden|ore) (?:and |e |et |und |y )?59 (?:minutes|minutos|Minuten|minuti)/);
    assert.match(blocks[5], /MP4/);
    assert.match(blocks[6], /2\.1\.21/);
    assert.match(blocks[6], /Android 8\.0/);
    assert.match(blocks[6], /liferecorderapp\.com\/terms\.html/);
    assert.match(blocks[0], /2 (?:hours|horas|heures|Stunden|ore)/);
    assert.match(html, /class="comparison-play" href="https:\/\/play\.google\.com\/store\/apps\/details\?id=cc\.machado\.audioblackbox"/);
  }
});

test('the home is a summary: one card per page, each linking to its page and keeping the old section id', () => {
  // Oracle: a card without its link (the no-JS route), or one that lost the old anchor id, fails.
  for (const [lang, prefix] of locales) {
    const html = read(prefix);
    for (const [id, slug] of [['what-is', 'how-it-works/'], ['use-cases', 'use-cases/'], ['features', 'features/'], ['specs', 'specs/'], ['pricing', 'pro/'], ['faq', 'faq/']]) {
      const card = html.match(new RegExp(`<li class="card" id="${id}">([\\s\\S]*?)</li>`));
      assert.ok(card, `${lang}: card #${id}`);
      assert.ok(card[1].includes(`<a class="card-link" href="/${prefix}${slug}">`), `${lang}: card #${id} links to ${slug}`);
    }
    const download = html.match(/<section id="download">[\s\S]*?<\/section>/)[0];
    assert.ok(download.includes(`href="/${prefix}download/"`) && download.includes('https://play.google.com/store/apps/details?id=cc.machado.audioblackbox'), `${lang}: download CTA`);
    assert.ok(!html.includes('<section id="faq">') && !html.includes('class="calc-card'), `${lang}: sections moved off the home`);
  }
});

// --- Old anchors -----------------------------------------------------------------------------------------------
function runHash(source, hash, {abGo = false} = {}) {
  const replaced = [];
  vm.runInNewContext(source, {document: {abGo}, location: {hash, replace: u => replaced.push(u)}});
  return replaced;
}
const mapper = html => scripts(html).find(s => s.includes('location.replace') && !s.includes('navigator.languages'));
test('old fragments on every locale home go to the new page, and only known fragments do', () => {
  // Oracle: a fragment sent to the wrong page, an unknown fragment redirected, or a locale sent to the English page fails.
  const expected = {'what-is': 'how-it-works/', 'how-to-use': 'how-it-works/#how-to-use', 'use-cases': 'use-cases/', features: 'features/', screenshots: 'features/#screenshots', privacy: 'features/#privacy', specs: 'specs/', pricing: 'pro/', download: 'download/', faq: 'faq/'};
  for (const [lang, prefix] of locales) {
    const source = mapper(read(prefix));
    assert.ok(source, `${lang}: mapper present`);
    for (const [hash, target] of Object.entries(expected)) assert.deepEqual(runHash(source, `#${hash}`), [`/${prefix}${target}`], `${lang} #${hash}`);
    for (const hash of ['', '#', '#unknown', '#constructor', '#__proto__', '#faq-extra']) assert.deepEqual(runHash(source, hash), [], `${lang} "${hash}" stays`);
  }
});
test('the fragment mapper does not fight the language detection: "/#faq" from a Portuguese browser ends on /pt-br/faq/', () => {
  // Oracle: both scripts calling location.replace in the same turn (the later wins) would land a Portuguese visitor on /faq/.
  const home = read('');
  const detect = scripts(home).find(s => s.includes('navigator.languages'));
  const map = mapper(home);
  const doc = {referrer: '', cookie: ''};
  const replaced = [];
  const location = {origin, search: '', hash: '#faq', replace: u => replaced.push(u)};
  vm.runInNewContext(detect, {document: doc, location, navigator: {languages: ['pt-BR']}});
  vm.runInNewContext(map, {document: doc, location});
  assert.deepEqual(replaced, ['/pt-br/#faq'], 'only the detection redirect happens on the English home');
  assert.deepEqual(runHash(mapper(read('pt-br/')), '#faq'), ['/pt-br/faq/']);
  // An English visitor (no redirect from detection) is mapped on the English home itself.
  const english = [];
  const doc2 = {referrer: '', cookie: ''};
  vm.runInNewContext(detect, {document: doc2, location: {origin, search: '', hash: '#faq', replace: u => english.push(u)}, navigator: {languages: ['en-US']}});
  vm.runInNewContext(map, {document: doc2, location: {hash: '#faq', replace: u => english.push(u)}});
  assert.deepEqual(english, ['/faq/']);
});

// --- Language selector -----------------------------------------------------------------------------------------
test('the selector (header and footer) points to the same page in every locale, on all 60 pages', () => {
  // Oracle: a selector that always links to the locale home (the pre-#528 behaviour) fails.
  for (const p of everyPage) {
    const html = read(p.path);
    const links = [...html.matchAll(/<a href="([^"]*)" lang="([^"]+)" hreflang="[^"]+" data-lang="([^"]+)">/g)];
    assert.equal(links.length, 12, `${p.path}: six links in header and six in footer`);
    for (const [, href, lang, dataLang] of links) {
      const prefix = locales.find(l => l[0] === lang)[1];
      assert.equal(dataLang, lang);
      assert.equal(href, `/${prefix}${p.slug}`, `${p.path}: ${lang}`);
    }
  }
});
test('pages without a translation (legal, design, 404) keep selector links to each locale home', () => {
  for (const file of ['release/terms.html', 'release/privacy-policy.html', 'design/index.html', '404.html']) {
    const html = readFileSync(join(dist, file), 'utf8');
    const hrefs = [...html.matchAll(/<a href="([^"]*)" lang="[^"]+" hreflang="[^"]+" data-lang="[^"]+">/g)].map(m => m[1]);
    assert.deepEqual(hrefs, [...locales.map(l => `/${l[1]}`), ...locales.map(l => `/${l[1]}`)], file);
  }
});
test('the ab_lang selector script is on every generated page and detection stays on the English home only', () => {
  for (const p of everyPage) {
    const found = scripts(read(p.path));
    assert.ok(found.some(s => s.includes('ab_lang') && s.includes("addEventListener('click'")), `${p.path}: selector script`);
    assert.equal(found.filter(s => s.includes('navigator.languages')).length, p.path === '' ? 1 : 0, `${p.path}: detection`);
  }
});

// --- Structured data -------------------------------------------------------------------------------------------
test('JSON-LD only where meaningful: FAQPage only on /faq/, WebSite only on the home, MobileApplication on the home and use-case pages, a breadcrumb on inner pages', () => {
  // Oracle: FAQ markup left on the home (where no FAQ is visible any more) or missing from /faq/ fails.
  for (const p of everyPage) {
    const types = metadata(read(p.path)).jsonLdTypes;
    assert.equal(types.includes('FAQPage'), p.slug === 'faq/', `${p.path}: FAQPage`);
    assert.equal(types.includes('MobileApplication'), p.slug === '' || /^use-cases\/./.test(p.slug), `${p.path}: MobileApplication`);
    assert.equal(types.includes('WebSite'), p.slug === '', `${p.path}: WebSite`);
    assert.equal(types.includes('BreadcrumbList'), p.slug !== '', `${p.path}: BreadcrumbList`);
  }
});
test('breadcrumb JSON-LD items are real pages of the same locale', () => {
  for (const p of everyPage.filter(x => x.slug !== '')) {
    const crumb = metadata(read(p.path)).jsonLd.find(d => d['@type'] === 'BreadcrumbList');
    const urls = crumb.itemListElement.map(i => i.item);
    assert.equal(urls[0], `${origin}/${p.prefix}`);
    assert.equal(urls.at(-1), p.url);
    for (const u of urls) assert.ok(existsSync(join(dist, new URL(u).pathname.slice(1), 'index.html')), u);
  }
});

// --- Use cases and the musicians page ---------------------------------------------------------------------------
test('/use-cases/ lists all six cases; Musicians and Journalists link to their pages, the other four are plain cards', () => {
  // Oracle: a link added to one of the four cases that have no page yet (#530-#533), or an existing link dropped, fails.
  for (const [lang, prefix] of locales) {
    const t = data(lang);
    const ledger = read(prefix + 'use-cases/').match(/<ul class="ledger">([\s\S]*?)<\/ul>/)[1];
    const items = [...ledger.matchAll(/<li>([\s\S]*?)<\/li>/g)].map(m => m[1]);
    assert.equal(items.length, 6, lang);
    items.forEach((item, i) => {
      assert.ok(item.includes(t.usecases[i].title) && item.includes(t.usecases[i].desc), `${lang}: case ${i}`);
      assert.equal(item.includes('<a '), i < 2, `${lang}: only the first two cases link`);
    });
    assert.ok(items[0].includes(`href="/${prefix}use-cases/musicians/"`));
    assert.ok(items[1].includes(`href="/${prefix}use-cases/journalists/"`));
  }
});

const shortIds = ['LyyYbeI01yU', '2JM_S5PlY8k', 'ypFO01qHvQ8'];
const mus = prefix => read(prefix + 'use-cases/musicians/');
const player = id => `https://www.youtube-nocookie.com/embed/${id}`;
const slotScript = html => scripts(html).find(s => s.includes('short-stage'));
// Runs the production inline script against a minimal DOM: Math.random forced to `draw`, matchMedia faked.
const runPick = (html, draw, reduced) => {
  const created = [], elements = {'short-stage': {children: [], textContent: 'noscript', appendChild(c) { this.children.push(c); }}, 'short-caption': {textContent: ''}};
  const document = {getElementById: id => elements[id], createElement: tag => { const el = {tag, attrs: {}, setAttribute(k, v) { this.attrs[k] = v; }}; created.push(el); return el; }};
  vm.runInNewContext(slotScript(html), {document, window: {matchMedia: q => ({matches: reduced && /prefers-reduced-motion: reduce/.test(q)})}, Math: {random: () => draw, floor: Math.floor}});
  return {created, stage: elements['short-stage'], caption: elements['short-caption']};
};
test('musicians page: the featured Short is a real nocookie player slot with one noscript fallback to Short 1, no poster, no other riffs', () => {
  // Oracle: a poster/thumbnail/link tile, a second player in the static HTML, a leftover "more riffs" block, or a
  // fallback that is not Short 1 fails.
  for (const [lang, prefix] of locales) {
    const html = mus(prefix);
    const t = data(lang);
    assert.ok(!/short-poster|poster-art|short-tag|data-short|more-riffs|more-shorts|ytimg/.test(html), `${lang}: no poster / link tile / more riffs`);
    assert.ok(!('mus_more_title' in t) && !('mus_poster_label' in t), `${lang}: orphan keys gone`);
    const noscripts = [...html.matchAll(/<noscript>([\s\S]*?)<\/noscript>/g)].map(m => m[1]).filter(n => n.includes('<iframe'));
    assert.equal(noscripts.length, 1, `${lang}: one noscript player`);
    const f = attrs(noscripts[0].match(/<iframe[^>]*>/)[0]);
    assert.equal(f.src, `${player(shortIds[0])}?playsinline=1&loop=1&playlist=${shortIds[0]}`, lang);
    assert.equal(f.title, t.mus_play_label.replace('{n}', 1).replace('{caption}', t.mus_short_captions[0]), `${lang}: localized title`);
    assert.match(f.allow, /autoplay; encrypted-media; picture-in-picture; fullscreen/);
    assert.equal(f.referrerpolicy, 'strict-origin-when-cross-origin');
    assert.match(noscripts[0], /<iframe[^>]* allowfullscreen[ >]/, `${lang}: fullscreen`);
    assert.ok(f.width && f.height, `${lang}: reserved size`);
    // Outside the noscript fallback and the pick script no tag attribute points at YouTube.
    const bare = html.replace(/<noscript>[\s\S]*?<\/noscript>/g, '').replace(/<script[\s\S]*?<\/script>/g, '');
    for (const tag of bare.matchAll(/<[a-z][^>]*>/gi)) assert.ok(!/youtube|youtu\.be|googlevideo|ggpht|ytimg/i.test(tag[0]), `${lang}: ${tag[0].slice(0, 80)}`);
    assert.equal((html.match(/<iframe/g) || []).length, 1, `${lang}: one literal iframe (the noscript fallback); the script builds the live one`);
  }
});
test('musicians page: the featured slot sits beside the opening text in the head, with one h1 and one #shorts', () => {
  // Oracle: the slot moved out of the head, or a second h1/#shorts, fails.
  for (const [lang, prefix] of locales) {
    const html = mus(prefix);
    const t = data(lang);
    const head = html.match(/<header class="page-head">([\s\S]*?)<\/header>/)[1];
    const split = head.match(/<div class="head-split"><div class="head-text">([\s\S]*?)<\/div>\s*<div class="head-aside" id="shorts">([\s\S]*)<\/div>\s*<\/div>/);
    assert.ok(split, `${lang}: head-split with text then aside`);
    assert.equal((split[1].match(/<h1\b/g) || []).length, 1, `${lang}: one h1 in the text column`);
    assert.ok(split[1].includes(`<p class="privacy-line">${t.mus_privacy}</p>`), `${lang}: privacy line sits in the opening block`);
    assert.match(split[2], /<ul class="shorts" id="shorts-slot">/);
    assert.ok(split[2].includes(t.mus_shorts_intro), `${lang}: truthful note`);
    assert.ok(!/until you press play|nothing is requested/i.test(t.mus_shorts_intro), lang);
    assert.equal((html.match(/id="shorts"/g) || []).length, 1, `${lang}: one #shorts`);
    assert.equal((html.match(/<h1\b/g) || []).length, 1, `${lang}: one h1`);
  }
});
test('musicians page: each draw shows exactly one player; every Short can be the one shown; muted autoplay loop; no storage', () => {
  // Oracle: the production inline script itself runs for Math.random forced into each third. A pick stuck on Short 1,
  // a second iframe, a missing mute/loop/playlist, or storage use fails.
  for (const [lang, prefix] of locales) {
    const html = mus(prefix), t = data(lang);
    assert.ok(!/localStorage|sessionStorage|document\.cookie/.test(slotScript(html)), `${lang}: no storage`);
    const shown = [];
    for (const [draw, k] of [[0, 0], [0.34, 1], [0.99, 2]]) {
      const {created, stage, caption} = runPick(html, draw, false);
      assert.equal(created.length, 1, `${lang} draw ${draw}: exactly one iframe created`);
      assert.deepEqual(stage.children, created, `${lang}: placed in the slot, noscript content cleared`);
      const f = created[0].attrs;
      assert.equal(f.src, `${player(shortIds[k])}?autoplay=1&mute=1&playsinline=1&loop=1&playlist=${shortIds[k]}`, `${lang} draw ${draw}`);
      assert.equal(f.title, t.mus_play_label.replace('{n}', k + 1).replace('{caption}', t.mus_short_captions[k]), `${lang}: localized title`);
      assert.equal(caption.textContent.toLowerCase(), t.mus_short_captions[k].toLowerCase(), `${lang}: caption follows the pick`);
      assert.match(f.allow, /autoplay; encrypted-media; picture-in-picture; fullscreen/);
      assert.ok('allowfullscreen' in f && f.referrerpolicy === 'strict-origin-when-cross-origin' && f.width && f.height);
      shown.push(shortIds.find(id => f.src.includes(`/embed/${id}?`)));
    }
    assert.deepEqual(shown, shortIds, `${lang}: each Short can be the one shown`);
  }
});
test('musicians page: prefers-reduced-motion keeps the same player but drops autoplay (and mute)', () => {
  // Oracle: a reduced-motion visitor still getting autoplay=1 fails.
  const html = mus('');
  for (const [draw, k] of [[0, 0], [0.34, 1], [0.99, 2]]) {
    const {created} = runPick(html, draw, true);
    assert.equal(created.length, 1);
    assert.equal(created[0].attrs.src, `${player(shortIds[k])}?playsinline=1&loop=1&playlist=${shortIds[k]}`);
  }
});
test('musicians page: a 9:16 stage is reserved in CSS, the click-to-load script and posters are gone', () => {
  const css = readFileSync(join(dist, 'assets/css/home.css'), 'utf8');
  assert.match(css, /\.short-stage \{[^}]*aspect-ratio: 9 \/ 16/);
  assert.match(css, /\.short-frame \{[^}]*position: absolute; inset: 0/);
  assert.ok(!/short-poster|poster-art|poster-play|short-tag|more-riffs/.test(css), 'no dead poster CSS');
  const html = mus('');
  assert.ok(!scripts(html).some(s => s.includes("addEventListener('click'") && s.includes('data-short')), 'no click-to-load script');
  assert.equal((html.match(/<img\b/g) || []).length, 1, 'only the header brand icon');
});
test('breadcrumb separators are silent for screen readers (empty alt text)', () => {
  // PR #536 review REV-1: the visual "/" must not be announced.
  const css = readFileSync(join(dist, 'assets/css/home.css'), 'utf8');
  assert.match(css, /\.crumbs li:not\(:last-child\)::after\s*\{\s*content:\s*"\/";\s*content:\s*"\/"\s*\/\s*""/);
});
test('breadcrumb: items and separators share one flex row centred on the cross axis, with identical item boxes', () => {
  // Oracle: dropping flex/align-items:center from the breadcrumb, or padding only the links (the old 8px link vs bare current
  // span that put separators and the last item off the links' centre line), fails. The measured pixels are in the PR notes.
  const css = readFileSync(join(dist, 'assets/css/home.css'), 'utf8');
  assert.match(css, /\.crumbs ol \{[^}]*display: flex; flex-wrap: wrap; align-items: center;/);
  assert.match(css, /\.crumbs li \{[^}]*display: flex; align-items: center;/);
  assert.match(css, /\.crumbs a, \.crumbs \[aria-current\] \{[^}]*display: block; padding: 8px 0;/);
  assert.match(css, /\.crumbs li:not\(:last-child\)::after \{ content: "\/"; content: "\/" \/ ""; color: var\(--reg\); \}/, 'trailing separator: a wrapped line never starts with one');
  assert.doesNotMatch(css, /\.crumbs li[^{]*::(before|after) \{[^}]*(position|top|vertical-align|transform)/);
  for (const {path} of everyPage.filter(p => p.slug)) {
    const html = read(path);
    const nav = html.match(/<nav class="crumbs" aria-label="([^"]+)"><ol>([\s\S]*?)<\/ol><\/nav>/);
    assert.ok(nav && nav[1], `${path}: labelled nav`);
    const items = [...nav[2].matchAll(/<li>([\s\S]*?)<\/li>/g)].map(m => m[1]);
    assert.ok(items.length >= 2, path);
    assert.equal((nav[2].match(/aria-current="page"/g) || []).length, 1, `${path}: one current item`);
    assert.ok(items.at(-1).startsWith('<span aria-current="page">'), `${path}: current item is last`);
  }
});

const NAME_HASHES = new Set(['70b5bdb210f523e8','1c5e35abd829553d','bd3dae5fb91f88a4','ea0118d1085db8c9','5a9674034a04b1b0']);
test('musicians page: no credits, names, handles or channel mentions in any locale', () => {
  // Oracle (owner): captions, labels, alt text and copy never name the people or channels behind the videos.
  for (const [lang, prefix] of locales) {
    const main = mus(prefix).match(/<main>([\s\S]*?)<\/main>/)[1].replace(/<script[\s\S]*?<\/script>/g, '');
    const text = decode(main);
    assert.ok(!/instagram|@|channel|canal|chaîne|kanal|credit|crédit|kredit/i.test(text), `${lang}: ${text.match(/instagram|@|channel|canal|chaîne|kanal|credit|crédit|kredit/i)}`);
    // The performers' names are checked by hash so this public repo never spells them out (PR #534 SEC-1).
    const named = text.toLowerCase().split(/[^\p{L}]+/u).filter(w => NAME_HASHES.has(createHash('sha256').update(w).digest('hex').slice(0, 16)));
    assert.deepEqual(named, [], `${lang}: a performer's name appears`);
  }
});
test('journalists page: all copy is rendered, and the button names match the app in every locale', () => {
  // Oracle: a section dropped from the template or a button name the app does not use, fails.
  const res = {en: 'values', 'pt-br': 'values-pt-rBR', es: 'values-es', fr: 'values-fr', de: 'values-de', it: 'values-it'};
  for (const [lang, prefix] of locales) {
    const t = data(lang), html = read(prefix + 'use-cases/journalists/');
    const strings = readFileSync(new URL(`../../app/src/main/res/${res[lang.toLowerCase()]}/strings.xml`, import.meta.url), 'utf8');
    const label = name => strings.match(new RegExp(`name="${name}">([^<]+)<`))[1];
    for (const text of [t.jour_title, t.jour_lead, t.jour_idea_title, t.jour_idea, t.jour_how_title, t.jour_source_title, t.jour_good_title, t.mus_calc_link, t.jour_privacy, ...t.jour_steps, ...t.jour_source, ...t.jour_good]) assert.ok(html.includes(text), `${lang}: ${text}`);
    assert.ok(t.jour_steps[2].includes(`<strong>${label('dashboard_panel_save_label')}</strong>`), `${lang}: Save`);
    assert.ok(t.jour_steps[3].includes(`<strong>${label('dashboard_panel_live_label')}</strong>`), `${lang}: Live`);
  }
});
test('journalists page: one of its own two Shorts, drawn at random, sits beside the opening text, with the same player rules as the musicians page', () => {
  // Oracle: a musicians Short on this page, a draw stuck on one Short, a second player, autoplay under reduced motion, or an untranslated caption fails.
  const ids = ['PHiiprfjoZg', 'vUEhqYSKt7k'];
  for (const [lang, prefix] of locales) {
    const html = read(prefix + 'use-cases/journalists/'), t = data(lang);
    const aside = html.match(/<header class="page-head">[\s\S]*?<div class="head-aside" id="shorts">([\s\S]*?)<\/header>/);
    assert.ok(aside && aside[1].includes(t.mus_shorts_intro), `${lang}: slot and note in the head`);
    assert.ok(!shortIds.some(other => html.includes(other)), `${lang}: no musicians Short`);
    assert.equal((html.match(/<iframe/g) || []).length, 1, `${lang}: one noscript player`);
    const title = t.jour_short_label;
    assert.ok(title.endsWith(t.jour_short_caption) && !/[{}]/.test(title), `${lang}: label carries the caption and no placeholder`);
    assert.equal(decode(html.match(/id="short-caption">([^<]*)</)[1]).toLowerCase(), t.jour_short_caption.toLowerCase(), `${lang}: caption without JS`);
    const f = attrs(html.match(/<noscript>(<iframe[^>]*>)/)[1]);
    assert.equal(f.src, `${player(ids[0])}?playsinline=1&loop=1&playlist=${ids[0]}`, lang);
    assert.equal(f.title, title, lang);
    for (const [draw, id] of [[0, ids[0]], [0.49, ids[0]], [0.5, ids[1]], [0.99, ids[1]]]) for (const reduced of [false, true]) {
      const {created, stage, caption} = runPick(html, draw, reduced);
      assert.equal(created.length, 1, `${lang}: one iframe`);
      assert.deepEqual(stage.children, created, lang);
      assert.equal(created[0].attrs.src, `${player(id)}?${reduced ? '' : 'autoplay=1&mute=1&'}playsinline=1&loop=1&playlist=${id}`, lang);
      assert.equal(created[0].attrs.title, title, lang);
      assert.equal(caption.textContent.toLowerCase(), t.jour_short_caption.toLowerCase(), lang);
    }
  }
  assert.equal(new Set(locales.map(([lang]) => data(lang).jour_short_caption)).size, locales.length, 'caption translated in every locale');
});
test('use-case pages are self-contained for search and answer engines: intent title, app line, visible questions, app data, sibling link', () => {
  // Oracle: a page that never says what the app is, hides the questions from the visible text, or drops the link to the other use case fails.
  for (const [lang, prefix] of locales) {
    const t = data(lang);
    for (const [slug, key, sibling] of [['journalists', 'jour', 'musicians'], ['musicians', 'mus', 'journalists']]) {
      const html = read(`${prefix}use-cases/${slug}/`), main = html.match(/<main>([\s\S]*?)<\/main>/)[1], text = decode(main), m = metadata(html);
      const title = decode(html.match(/<title>([^<]*)/)[1]);
      assert.equal(title, `${t[`page_${slug}_title`]} | Audio Blackbox`, lang);
      assert.ok(title.length <= 65 && decode(m.description).length <= 165, `${lang}/${slug}: snippet length`);
      assert.ok(/Android/.test(decode(m.description)), `${lang}/${slug}: platform in the description`);
      assert.ok(main.includes(t.usecase_app_line) && main.includes(`>${t.usecase_get}</a>`), `${lang}/${slug}: app line`);
      for (const f of t[`${key}_faq`]) assert.ok(text.includes(f.q) && text.includes(f.a), `${lang}/${slug}: ${f.q}`);
      assert.ok(main.includes(`href="/${prefix}use-cases/${sibling}/"`), `${lang}/${slug}: sibling`);
      const web = m.jsonLd.find(d => d['@type'] === 'WebPage');
      assert.equal(web.about.installUrl, 'https://play.google.com/store/apps/details?id=cc.machado.audioblackbox');
      assert.equal(web.url, `${origin}/${prefix}use-cases/${slug}/`);
    }
  }
});
test('copy keys: every new key exists in all six locales with the same list lengths', () => {
  // Oracle: a key added in English only (a rendered "undefined" in another language) fails.
  const en = data('en');
  const keys = ['site_pages', 'home_pages_tag', 'home_pages_title', 'page_how_desc', 'page_usecases_desc', 'page_features_desc', 'page_specs_desc', 'home_specs_title', 'home_specs_desc', 'page_pro_desc', 'page_faq_desc', 'page_download_desc', 'page_musicians_desc', 'page_journalists_desc', 'jour_title', 'jour_lead', 'jour_idea_title', 'jour_idea', 'jour_how_title', 'jour_steps', 'jour_source_title', 'jour_source', 'jour_good_title', 'jour_good', 'jour_privacy', 'jour_short_caption', 'jour_short_label', 'jour_faq', 'mus_faq', 'page_journalists_title', 'page_musicians_title', 'usecase_app_line', 'usecase_get', 'usecase_faq_title', 'usecase_more_title', 'usecase_all', 'breadcrumb_label', 'home_label', 'pro_title', 'pro_intro', 'pro_free_title', 'pro_free', 'pro_unlock_title', 'pro_unlock', 'pro_note', 'mus_title', 'mus_lead', 'mus_idea_title', 'mus_idea', 'mus_how_title', 'mus_steps', 'mus_good_title', 'mus_good', 'mus_calc_link', 'mus_privacy', 'mus_shorts_intro', 'mus_play_label', 'mus_short_captions'];
  for (const [lang] of locales) {
    const t = data(lang);
    for (const key of keys) {
      assert.ok(t[key] && t[key].length > 0, `${lang}: ${key}`);
      assert.equal(typeof t[key], typeof en[key], `${lang}: ${key} type`);
      if (Array.isArray(en[key])) assert.equal(t[key].length, en[key].length, `${lang}: ${key} length`);
    }
    assert.ok(t.mus_play_label.includes('{n}') && t.mus_play_label.includes('{caption}'), lang);
    assert.deepEqual(Object.keys(t).sort(), Object.keys(en).sort(), `${lang}: key set`);
  }
});

// --- Review follow-ups (#534) ------------------------------------------------------------------------------------
test('the old-fragment mapper script is on the six locale homes only, never on another built page', () => {
  // Oracle: a mapper copied onto an inner page, legal page or the 404 would redirect visitors there on a matching hash.
  const files = [];
  const walk = d => { for (const e of readdirSync(d, {withFileTypes: true})) e.isDirectory() ? walk(join(d, e.name)) : e.name.endsWith('.html') && files.push(join(d, e.name)); };
  walk(dist);
  const isMapper = s => s.includes('location.replace') && s.includes('document.abGo') && !s.includes('navigator.languages');
  const withMapper = files.filter(f => scripts(readFileSync(f, 'utf8')).some(isMapper)).map(f => f.slice(dist.length)).sort();
  assert.deepEqual(withMapper, locales.map(l => `/${l[1]}index.html`).sort());
});
test('without JS every old fragment has exactly one target on the home: the card that links to the page it moved to', () => {
  // Oracle: an old id with no element on the home (no-JS visitors land at the top), a duplicate id, or an id on the wrong card.
  const target = {'what-is': 'how-it-works/', 'how-to-use': 'how-it-works/', 'use-cases': 'use-cases/', features: 'features/', screenshots: 'features/', privacy: 'features/', specs: 'specs/', pricing: 'pro/', download: 'download/', faq: 'faq/'};
  for (const [lang, prefix] of locales) {
    const html = read(prefix);
    const ids = [...html.matchAll(/\bid="([^"]+)"/g)].map(m => m[1]);
    assert.equal(new Set(ids).size, ids.length, `${lang}: duplicate ids`);
    for (const [id, slug] of Object.entries(target)) {
      assert.equal(ids.filter(x => x === id).length, 1, `${lang}: #${id}`);
      const block = html.match(new RegExp(`id="${id}"[\\s\\S]*?(?=<li class="card"|</ul>|</section>)`))[0];
      assert.ok(block.includes(`href="/${prefix}${slug}"`), `${lang}: #${id} sits on the card linking to ${slug}`);
    }
  }
});
test('Pro copy that claims Opus carries the approved "unavailable without an Opus encoder" caveat in every locale', () => {
  for (const [lang] of locales) {
    const t = data(lang);
    const opusItem = t.pro_free.find(x => x.includes('Opus'));
    assert.ok(opusItem.includes(t.opus_availability_note), lang);
  }
});

test('home summary cards use plain language: no "RAM" in any locale (owner order, plain-language pass)', () => {
  // Oracle: putting memory_title / page_specs_desc (which say RAM) back on the home specs card fails.
  for (const [lang, prefix] of locales) {
    const html = readFileSync(join(dist, prefix, 'index.html'), 'utf8');
    const cards = [...html.matchAll(/<h3><a class="card-link"[^>]*>([\s\S]*?)<\/a><\/h3>\s*<p>([\s\S]*?)<\/p>/g)].map(m => m[1] + ' ' + m[2]);
    assert.ok(cards.length >= 6, `${lang}: summary cards found`);
    assert.ok(!cards.some(c => /\bRAM\b/.test(c)), `${lang}: ${cards.find(c => /\bRAM\b/.test(c))}`);
  }
});
