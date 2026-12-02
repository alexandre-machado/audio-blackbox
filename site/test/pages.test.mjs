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
const slugs = ['', 'how-it-works/', 'use-cases/', 'use-cases/musicians/', 'features/', 'specs/', 'pro/', 'faq/', 'download/'];
const read = path => readFileSync(join(dist, path, 'index.html'), 'utf8');
const data = lang => parse(readFileSync(join(root, `../docs/_data/landing/${lang.toLowerCase()}.yml`), 'utf8'));
const everyPage = locales.flatMap(([lang, prefix]) => slugs.map(slug => ({lang, prefix, slug, path: prefix + slug, url: `${origin}/${prefix}${slug}`})));
const scripts = html => [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(m => m[1]);

test('all nine pages exist in all six locales (54 pages), each with the right html lang', () => {
  // Oracle: a page missing from any locale, or rendered in the wrong language, fails.
  assert.equal(everyPage.length, 54);
  for (const p of everyPage) {
    assert.ok(existsSync(join(dist, p.path, 'index.html')), `missing ${p.path}`);
    assert.ok(read(p.path).includes(`<html lang="${p.lang}">`), p.path);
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

test('analytics loaders (GTM and Clarity) appear exactly once on all 54 pages', () => {
  // Oracle: a page built without the production analytics block, or with it twice, fails.
  for (const p of everyPage) {
    const html = read(p.path);
    for (const loader of ['googletagmanager.com/gtm.js', 'clarity.ms/tag']) assert.equal(html.split(loader).length - 1, 1, `${p.path}: ${loader}`);
  }
});

test('sitemap lists the 54 localized pages, each with six alternates and x-default, plus the 7 pages that have no translation', () => {
  // Oracle: a page left out of the sitemap, an alternate missing from one entry or a stale hreflang fails.
  const entries = sitemap(readFileSync(join(dist, 'sitemap.xml'), 'utf8'));
  const expectedUrls = everyPage.map(p => p.url).concat(['design/', 'features/01-capture-and-memory-core.html', 'features/02-android-integration.html', 'features/03-export-engine.html', 'features/04-user-interface.html', 'release/privacy-policy', 'release/terms'].map(x => `${origin}/${x}`)).sort();
  assert.deepEqual(entries.map(e => e.url), expectedUrls);
  for (const p of everyPage) {
    const entry = entries.find(e => e.url === p.url);
    assert.deepEqual(entry.alternates.map(a => [a.hreflang, a.href]), locales.map(([lang, prefix]) => [lang, `${origin}/${prefix}${p.slug}`]).concat([['x-default', `${origin}/${p.slug}`]]).sort((a, b) => a[0].localeCompare(b[0])), p.url);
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
test('the selector (header and footer) points to the same page in every locale, on all 54 pages', () => {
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
test('JSON-LD only where meaningful: FAQPage only on /faq/, MobileApplication and WebSite only on the home, a breadcrumb on inner pages', () => {
  // Oracle: FAQ markup left on the home (where no FAQ is visible any more) or missing from /faq/ fails.
  for (const p of everyPage) {
    const types = metadata(read(p.path)).jsonLdTypes;
    assert.equal(types.includes('FAQPage'), p.slug === 'faq/', `${p.path}: FAQPage`);
    assert.equal(types.includes('MobileApplication'), p.slug === '', `${p.path}: MobileApplication`);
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
test('/use-cases/ lists all six cases; only Musicians and Songwriters links to a page, the other five are plain cards', () => {
  // Oracle: a link added to one of the five cases that have no page yet (#529-#533), or the musicians link dropped, fails.
  for (const [lang, prefix] of locales) {
    const t = data(lang);
    const ledger = read(prefix + 'use-cases/').match(/<ul class="ledger">([\s\S]*?)<\/ul>/)[1];
    const items = [...ledger.matchAll(/<li>([\s\S]*?)<\/li>/g)].map(m => m[1]);
    assert.equal(items.length, 6, lang);
    items.forEach((item, i) => {
      assert.ok(item.includes(t.usecases[i].title) && item.includes(t.usecases[i].desc), `${lang}: case ${i}`);
      assert.equal(item.includes('<a '), i === 0, `${lang}: only the first case links`);
    });
    assert.ok(items[0].includes(`href="/${prefix}use-cases/musicians/"`));
  }
});

const shortIds = ['LyyYbeI01yU', '2JM_S5PlY8k', 'ypFO01qHvQ8'];
const mus = prefix => read(prefix + 'use-cases/musicians/');
const youtubeHosts = /youtube(-nocookie)?\.com|youtu\.be|ytimg\.com|googlevideo\.com|ggpht\.com|google\.com\/youtube/i;
test('musicians page: three Shorts as plain links with a localized accessible name, no YouTube resource before the click', () => {
  // Oracle: an <iframe>, a thumbnail, a preload/preconnect or any src/srcset/poster pointing at YouTube or its
  // image/video hosts (a request before the click), or a Short without link and name, fails.
  for (const [lang, prefix] of locales) {
    const html = mus(prefix);
    const t = data(lang);
    assert.ok(!/<iframe/i.test(html), `${lang}: no iframe before the click`);
    const links = [...html.matchAll(/<a class="short-poster"[^>]*>/g)].map(m => attrs(m[0]));
    assert.deepEqual(links.map(a => a['data-short']), shortIds, lang);
    links.forEach((a, i) => {
      assert.equal(a.href, `https://www.youtube.com/shorts/${shortIds[i]}`);
      assert.equal(a['aria-label'], t.mus_play_label.replace('{n}', i + 1).replace('{caption}', t.mus_short_captions[i]), `${lang}: name ${i}`);
      assert.match(a.rel, /noopener/);
    });
    // Outside those three anchors' href, no tag may mention a YouTube/Google video host.
    for (const tag of html.matchAll(/<[a-z][^>]*>/gi)) {
      const a = attrs(tag[0]);
      for (const [name, value] of Object.entries(a)) {
        if (name === 'href' && /^<a class="short-poster"/.test(tag[0])) continue;
        assert.ok(!youtubeHosts.test(value), `${lang}: ${name}="${value}" in ${tag[0].slice(0, 80)}`);
      }
    }
    // The player host appears once, in the click script only.
    assert.equal(html.split('youtube-nocookie.com').length - 1, 1, `${lang}: nocookie host once`);
    assert.ok(scripts(html).find(s => s.includes('youtube-nocookie.com/embed/') && s.includes('autoplay=1&playsinline=1')), `${lang}: in the click script`);
  }
});
test('musicians page: one default Short in the head slot beside the opening text, the other two under "more", each exactly once', () => {
  // Oracle: a Short rendered twice (duplicate player/id), the slot moved out of the head, or a second h1/#shorts fails.
  for (const [lang, prefix] of locales) {
    const html = mus(prefix);
    const t = data(lang);
    const head = html.match(/<header class="page-head">([\s\S]*?)<\/header>/)[1];
    const split = head.match(/<div class="head-split"><div class="head-text">([\s\S]*?)<\/div>\s*<div class="head-aside" id="shorts">([\s\S]*)<\/div>\s*<\/div>/);
    assert.ok(split, `${lang}: head-split with text then aside`);
    assert.equal((split[1].match(/<h1\b/g) || []).length, 1, `${lang}: one h1 in the text column`);
    assert.ok(split[1].includes(`<p class="privacy-line">${t.mus_privacy}</p>`), `${lang}: privacy line sits in the opening block`);
    assert.deepEqual([...split[2].matchAll(/data-short="([^"]+)"/g)].map(m => m[1]), [shortIds[0]], `${lang}: default Short in the slot`);
    assert.match(split[2], /<ul class="shorts" id="shorts-slot">/);
    const more = html.match(/<section id="more-riffs">([\s\S]*?)<\/section>/)[1];
    assert.ok(more.includes(`<h2 class="section-title">${t.mus_more_title}</h2>`), `${lang}: localized heading`);
    assert.deepEqual([...more.matchAll(/data-short="([^"]+)"/g)].map(m => m[1]), shortIds.slice(1), `${lang}: no-JS shows the two others`);
    assert.equal((html.match(/data-short=/g) || []).length, 3);
    assert.equal((html.match(/id="shorts"/g) || []).length, 1, `${lang}: one #shorts`);
    assert.equal((html.match(/<h1\b/g) || []).length, 1, `${lang}: one h1`);
  }
});
test('musicians page: the random pick shows every Short exactly once for each possible draw, and uses no storage', () => {
  // Oracle: the production inline script itself runs against a minimal DOM for Math.random forced into each third. A pick
  // that clones instead of swapping, or leaves the drawn Short also in "more", leaves a duplicate or a missing ID and fails.
  const html = mus('');
  const src = scripts(html).find(s => s.includes('shorts-slot'));
  assert.ok(src && !/localStorage|sessionStorage|cookie/.test(src), 'script present, no storage');
  const node = id => ({id, parent: null});
  const list = ids => { const l = {children: ids.map(node)}; l.children.forEach(c => c.parent = l); return l; };
  for (const [draw, expectTop] of [[0, 0], [0.34, 1], [0.99, 2]]) {
    const slot = list([shortIds[0]]), moreList = list([shortIds[1], shortIds[2]]);
    const wrap = l => new Proxy(l, {get(o, k) {
      if (k === 'firstElementChild') return o.children[0];
      if (k === 'replaceChild') return (n, old) => { const i = o.children.indexOf(old); n.parent.children.splice(n.parent.children.indexOf(n), 1); o.children.splice(o.children.indexOf(old), 1, n); n.parent = o; old.parent = null; };
      if (k === 'insertBefore') return (n, ref) => { const i = ref ? o.children.indexOf(ref) : o.children.length; o.children.splice(i, 0, n); n.parent = o; };
      return o[k];
    }});
    // nextSibling is read off the node: give each child a getter over its current parent.
    for (const l of [slot, moreList]) l.children.forEach(c => Object.defineProperty(c, 'nextSibling', {get() { const k = c.parent.children; return k[k.indexOf(c) + 1] ?? null; }}));
    const els = {'shorts-slot': wrap(slot), 'more-shorts': wrap(moreList)};
    vm.runInNewContext(src, {document: {getElementById: id => els[id]}, Math: {random: () => draw, floor: Math.floor}});
    const all = [...slot.children, ...moreList.children].map(c => c.id);
    assert.deepEqual([...all].sort(), [...shortIds].sort(), `draw ${draw}: each ID exactly once`);
    assert.equal(slot.children.length, 1, `draw ${draw}: one in the slot`);
    assert.equal(slot.children[0].id, shortIds[expectTop], `draw ${draw}: slot shows Short ${expectTop + 1}`);
    assert.equal(moreList.children.length, 2);
    // PR #536 review REV-2: "more riffs" keeps ascending Short order whichever one was picked.
    const rest = moreList.children.map(c => shortIds.indexOf(c.id));
    assert.deepEqual(rest, [...rest].sort((x, y) => x - y), `draw ${draw}: more riffs in ascending order`);
  }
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
test('musicians page: click swaps the link for a nocookie iframe with the label as title and moves focus; modified clicks are left alone', () => {
  // Oracle: the production click script itself runs against a minimal DOM.
  const source = scripts(mus('')).find(s => s.includes('youtube-nocookie.com/embed/'));
  const make = () => {
    const state = {replaced: null, handlers: []};
    const anchor = {getAttribute: n => ({'data-short': shortIds[1], 'aria-label': 'Play short 2: x'})[n], addEventListener: (_, fn) => state.handlers.push(fn), parentNode: {replaceChild: (iframe, old) => { state.replaced = {iframe, old}; }}};
    const document = {querySelectorAll: sel => { assert.equal(sel, 'a[data-short]'); return [anchor]; }, createElement: tag => { const el = {tag, attrs: {}, setAttribute(k, v) { this.attrs[k] = v; }, focus() { this.focused = true; }}; return el; }};
    vm.runInNewContext(source, {document});
    return {state, anchor};
  };
  const {state, anchor} = make();
  let prevented = false;
  state.handlers[0]({button: 0, preventDefault() { prevented = true; }});
  assert.ok(prevented);
  const {iframe, old} = state.replaced;
  assert.equal(old, anchor);
  assert.equal(iframe.tag, 'iframe');
  assert.equal(iframe.attrs.src, `https://www.youtube-nocookie.com/embed/${shortIds[1]}?autoplay=1&playsinline=1`);
  assert.equal(iframe.attrs.title, 'Play short 2: x');
  assert.equal(iframe.attrs.allow, 'autoplay; encrypted-media; picture-in-picture');
  assert.equal(iframe.attrs.loading, 'lazy');
  assert.ok('allowfullscreen' in iframe.attrs);
  assert.equal(iframe.focused, true, 'focus moves to the player');
  for (const mod of [{metaKey: true}, {ctrlKey: true}, {shiftKey: true}, {button: 1}]) {
    const other = make();
    other.state.handlers[0]({preventDefault() { throw new Error('default must stay'); }, ...mod});
    assert.equal(other.state.replaced, null);
  }
});
test('musicians page: the 9:16 stage is reserved in CSS and the poster is local art, not an image request', () => {
  const css = readFileSync(join(dist, 'assets/css/home.css'), 'utf8');
  assert.match(css, /\.short-stage \{[^}]*aspect-ratio: 9 \/ 16/);
  assert.match(css, /\.short-frame \{[^}]*position: absolute; inset: 0/);
  const html = mus('');
  assert.equal((html.match(/class="poster-art"/g) || []).length, 3);
  assert.equal((html.match(/<img\b/g) || []).length, 1, 'only the header brand icon');
});

test('copy keys: every new key exists in all six locales with the same list lengths', () => {
  // Oracle: a key added in English only (a rendered "undefined" in another language) fails.
  const en = data('en');
  const keys = ['site_pages', 'home_pages_tag', 'home_pages_title', 'page_how_desc', 'page_usecases_desc', 'page_features_desc', 'page_specs_desc', 'page_pro_desc', 'page_faq_desc', 'page_download_desc', 'page_musicians_desc', 'breadcrumb_label', 'home_label', 'pro_title', 'pro_intro', 'pro_free_title', 'pro_free', 'pro_unlock_title', 'pro_unlock', 'pro_note', 'pro_early_title', 'pro_early', 'mus_title', 'mus_lead', 'mus_idea_title', 'mus_idea', 'mus_how_title', 'mus_steps', 'mus_good_title', 'mus_good', 'mus_calc_link', 'mus_more_title', 'mus_privacy', 'mus_shorts_intro', 'mus_play_label', 'mus_poster_label', 'mus_short_captions'];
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
