import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { readFileSync, readdirSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const dist = join(dirname(fileURLToPath(import.meta.url)), '../dist');
const page = path => readFileSync(join(dist, path), 'utf8');
const scripts = html => [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(m => m[1]);
// Oracle: the scripts are pulled from the BUILT html, so editing the production script changes these tests.
// The detection script is the one reading the browser language; the fragment mapper also calls location.replace.
const detect = html => scripts(html).find(s => s.includes('location.replace') && s.includes('navigator.languages'));
const clicker = html => scripts(html).find(s => s.includes("addEventListener('click'") && s.includes('ab_lang'));

function run(source, {cookie = '', languages = [], language, search = '', hash = '', protocol = 'https:', throwingCookie = false, referrer = ''} = {}) {
  const calls = {replace: [], cookies: []};
  const listeners = {};
  const document = {
    referrer,
    addEventListener: (type, fn) => { listeners[type] = fn; },
    get cookie() { if (throwingCookie) throw new Error('blocked'); return cookie; },
    set cookie(v) { if (throwingCookie) throw new Error('blocked'); calls.cookies.push(v); cookie = `ab_lang=${v.split(';')[0].split('=')[1]}`; }
  };
  const location = {origin: 'https://audioblackbox.machado.cc', search, hash, protocol, replace: u => calls.replace.push(u)};
  const navigator = {languages, language};
  vm.runInNewContext(source, {document, location, navigator});
  return {calls, listeners, get cookie() { return cookie; }};
}
const home = page('index.html');
const script = detect(home);

for (const [languages, target] of [
  [['pt-BR'], '/pt-br/'], [['pt-PT'], '/pt-br/'], [['es-MX'], '/es/'], [['fr'], '/fr/'],
  [['de-AT'], '/de/'], [['it'], '/it/'], [['en-US'], undefined], [['ja'], undefined], [[], undefined]
]) test(`first visit ${JSON.stringify(languages)} -> ${target ?? 'stay'}`, () => {
  const r = run(script, {languages});
  assert.deepEqual(r.calls.replace, target ? [target] : []);
  // AB-0212-06: detection never writes the cookie; only an explicit selector choice does.
  assert.deepEqual(r.calls.cookies, []);
});
test('falls back to navigator.language when languages is empty', () => {
  assert.deepEqual(run(script, {languages: [], language: 'fr-CA'}).calls.replace, ['/fr/']);
});
test('only the first browser preference decides', () => {
  assert.deepEqual(run(script, {languages: ['ja', 'pt-BR']}).calls.replace, []);
});
test('Secure is omitted on plain http so local tests can read the cookie', () => {
  const r = run(clicker(page('pt-br/index.html')), {protocol: 'http:'});
  r.listeners.click({target: {closest: () => ({getAttribute: () => 'es'})}});
  assert.doesNotMatch(r.calls.cookies[0], /Secure/);
});
test('existing cookie is respected over the browser language', () => {
  const r = run(script, {cookie: 'ab_lang=es', languages: ['de']});
  assert.deepEqual(r.calls.replace, ['/es/']);
  assert.deepEqual(r.calls.cookies, []);
});
test('manual English choice beats detection', () => {
  const r = run(script, {cookie: 'x=1; ab_lang=en; y=2', languages: ['pt-BR']});
  assert.deepEqual(r.calls.replace, []);
  assert.deepEqual(r.calls.cookies, []);
});
for (const bad of ['xx', 'PT-br', '', 'constructor', '__proto__']) test(`invalid cookie value ${JSON.stringify(bad)} is treated as absent`, () => {
  const r = run(script, {cookie: `ab_lang=${bad}`, languages: ['de']});
  assert.deepEqual(r.calls.replace, ['/de/']);
  assert.deepEqual(r.calls.cookies, []);
});
test('search and hash survive the redirect', () => {
  assert.deepEqual(run(script, {languages: ['it'], search: '?utm=a', hash: '#faq'}).calls.replace, ['/it/?utm=a#faq']);
});
test('?hl=en stays on English without writing a cookie', () => {
  const r = run(script, {cookie: 'ab_lang=de', languages: ['de'], search: '?a=1&hl=en'});
  assert.deepEqual(r.calls.replace, []);
  assert.deepEqual(r.calls.cookies, []);
});
test('without a cookie, every outside visit is detected again (nothing was stored)', () => {
  const first = run(script, {languages: ['fr']});
  const second = run(script, {cookie: first.cookie, languages: ['fr']});
  assert.deepEqual([first.calls.replace, second.calls.replace], [['/fr/'], ['/fr/']]);
  assert.equal(second.cookie, '');
});
test('the selector cookie carries the documented attributes', () => {
  const r = run(clicker(page('index.html')));
  r.listeners.click({target: {closest: () => ({getAttribute: () => 'pt-BR'})}});
  assert.match(r.calls.cookies[0], /^ab_lang=pt-BR; Path=\/; Max-Age=31536000; SameSite=Lax; Secure$/);
});
test('blocked cookie access leaves the visitor on English without throwing', () => {
  const r = run(script, {languages: ['pt-BR'], throwingCookie: true});
  assert.deepEqual(r.calls.replace, []);
});
test('broken navigator leaves the visitor on English without throwing', () => {
  assert.deepEqual(run(script, {languages: null, language: null}).calls.replace, []);
});

test('only the English home carries the detection script (no redirect loop)', () => {
  const files = [];
  const walk = d => { for (const e of readdirSync(d, {withFileTypes: true})) e.isDirectory() ? walk(join(d, e.name)) : e.name.endsWith('.html') && files.push(join(d, e.name)); };
  walk(dist);
  const withDetect = files.filter(f => detect(readFileSync(f, 'utf8'))).map(f => f.slice(dist.length));
  assert.deepEqual(withDetect, ['/index.html']);
  for (const f of files) assert.ok(clicker(readFileSync(f, 'utf8')), `click script missing: ${f}`);
});
test('detection script runs before any stylesheet, analytics loader or body content', () => {
  const at = home.indexOf('location.replace');
  for (const marker of ['<link rel="stylesheet"', 'googletagmanager.com/gtm.js', 'clarity.ms/tag', '<body>']) {
    assert.ok(home.includes(marker), marker);
    assert.ok(at < home.indexOf(marker), `redirect must precede ${marker}`);
  }
});

test('server HTML at / stays English with unchanged hreflang and x-default', () => {
  assert.match(home, /<html lang="en">/);
  for (const [lang, path] of [['en', '/'], ['pt-BR', '/pt-br/'], ['es', '/es/'], ['fr', '/fr/'], ['de', '/de/'], ['it', '/it/'], ['x-default', '/']])
    assert.match(home, new RegExp(`<link rel="alternate" hreflang="${lang}" href="https://audioblackbox.machado.cc${path}">`));
  assert.doesNotMatch(home, /http-equiv="refresh"/);
});

for (const [path, lang] of [['index.html', 'en'], ['pt-br/index.html', 'pt-BR'], ['es/index.html', 'es'], ['release/terms.html', 'en']]) test(`selector click writes the cookie: ${path}`, () => {
  const html = page(path);
  const links = [...html.matchAll(/<a href="([^"]*)" lang="([^"]+)" hreflang="[^"]+" data-lang="([^"]+)">/g)];
  assert.equal(links.length, 12, 'six links in header and six in footer');
  for (const [, , l, dataLang] of links) assert.equal(l, dataLang);
  for (const [, , , chosen] of links) {
    const r = run(clicker(html), {cookie: 'ab_lang=pt-BR'});
    let prevented = false;
    r.listeners.click({target: {closest: s => s === 'a[data-lang]' ? {getAttribute: () => chosen} : null}, preventDefault() { prevented = true; }});
    assert.equal(r.cookie, `ab_lang=${chosen}`);
    assert.equal(prevented, false, 'navigation is not intercepted');
  }
  const r = run(clicker(html));
  r.listeners.click({target: {closest: () => null}});
  assert.deepEqual(r.calls.cookies, []);
});
test('choosing English on a locale page sticks: the home script then stays', () => {
  const r = run(clicker(page('pt-br/index.html')));
  r.listeners.click({target: {closest: () => ({getAttribute: () => 'en'})}});
  assert.deepEqual(run(script, {cookie: r.cookie, languages: ['pt-BR']}).calls.replace, []);
});

// PR #525 review REV-1: with cookies blocked, choosing English on another page of the site must not bounce back.
test('arriving from another page of the site without a cookie stays on English (no detection, no cookie)', () => {
  const r = run(script, {languages: ['pt-BR'], referrer: 'https://audioblackbox.machado.cc/pt-br/'});
  assert.deepEqual(r.calls.replace, []);
  assert.deepEqual(r.calls.cookies, []);
});
test('an external referrer still gets first-visit detection', () => {
  assert.deepEqual(run(script, {languages: ['pt-BR'], referrer: 'https://www.google.com/'}).calls.replace, ['/pt-br/']);
});
test('a look-alike origin is not treated as the site', () => {
  assert.deepEqual(run(script, {languages: ['de'], referrer: 'https://audioblackbox.machado.cc.example/'}).calls.replace, ['/de/']);
});
test('a same-site referrer does not override a stored cookie', () => {
  assert.deepEqual(run(script, {cookie: 'ab_lang=it', languages: ['en'], referrer: 'https://audioblackbox.machado.cc/'}).calls.replace, ['/it/']);
});
// PR #525 review SEC-1: the selector only stores known language codes.
test('the selector ignores a data-lang value that is not a site language', () => {
  const r = run(clicker(page('pt-br/index.html')));
  const link = {getAttribute: () => 'xx; Domain=evil'};
  r.listeners.click({target: {closest: () => link}});
  assert.deepEqual(r.calls.cookies, []);
});
