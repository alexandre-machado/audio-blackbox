import { publishable } from '../publishable.mjs';
import test, { after } from 'node:test';
import { mkdtempSync, rmSync, copyFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { execFileSync } from 'node:child_process';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, existsSync, statSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join, dirname } from 'node:path';
import { metadata, sitemap, attrs } from './html.mjs';
import { decode } from './html.mjs';
import { parse } from 'yaml';

const root=dirname(fileURLToPath(new URL('../build.mjs',import.meta.url)));
const dist=join(root,'dist');
const inventory=JSON.parse(readFileSync(new URL('./fixtures/live-inventory.json',import.meta.url)));
// Run the real Worker against a disk-backed ASSETS binding with
// html_handling:none and not_found_handling:404-page, as configured in Wrangler.
const worker=(await import(`data:text/javascript;base64,${readFileSync(join(root,'../cloudflare/worker.js')).toString('base64')}`)).default;
const base='/audio-blackbox';
const staging=mkdtempSync(join(tmpdir(),'ab509-parity-'));
after(()=>rmSync(staging,{recursive:true,force:true}));
copyFileSync(join(root,'../scripts/ci/stage-cloudflare-site.sh'),join(staging,'stage-cloudflare-site.sh'));
copyFileSync(join(root,'../cloudflare/wrangler.jsonc'),join(staging,'wrangler.jsonc'));
execFileSync('bash',[join(staging,'stage-cloudflare-site.sh'),dist]);
const env={ASSETS:{async fetch(request) {
  const path=decodeURIComponent(new URL(request.url).pathname);
  assert.ok(path.startsWith(base+'/'),path);
  const file=join(staging,'.staged',path);
  if(existsSync(file)&&statSync(file).isFile()) return new Response(readFileSync(file));
  return new Response(readFileSync(join(dist,'404.html')),{status:404});
}}};
async function request(url) { return worker.fetch(new Request(url),env); }
function files(dir=dist) { return readdirSync(dir,{withFileTypes:true}).flatMap(f=>f.isDirectory()?files(join(dir,f.name)):[join(dir,f.name)]); }
const pages=files().filter(p=>p.endsWith('.html'));

const newOrigin='https://audioblackbox.machado.cc';
const builtInventory=JSON.parse(readFileSync(new URL('./fixtures/new-host-inventory.json',import.meta.url)));
for(const expected of inventory.urls) test(`old URL redirects in one hop: ${expected.url}`,async()=>{
  // Oracle: any old URL served directly, losing its query, or redirecting via
  // another alias fails; historical missing URLs must terminate at 404.
  const response=await request(expected.url+'?migration=1&keep=two');
  assert.equal(response.status,301);
  let path=new URL(expected.location || expected.url).pathname.replace(/^\/audio-blackbox/, '') || '/';
  if(path.endsWith('/index.html')) path=path.slice(0,-10);
  path=path.replace(/(\/release\/(?:terms|privacy-policy))(?:\.html|\/)?$/, '$1');
  if(path==='/design/model.html') path='/design/';
  const target=newOrigin+path+'?migration=1&keep=two';
  assert.equal(response.headers.get('location'),target);
  const final=await request(target);
  assert.equal(final.status,expected.status===404 ? 404 : 200,target);
  assert.equal(final.headers.get('location'),null,target);
});
test('sitemap pages and hreflang are canonical indexable new-host 200s',async()=>{
  // Oracle: wrong host/path, a redirect, mismatched canonical or noindex fails.
  const entries=sitemap(readFileSync(join(dist,'sitemap.xml'),'utf8'));
  assert.deepEqual(entries,builtInventory.sitemap);
  for(const url of new Set(entries.flatMap(e=>[e.url,...e.alternates.map(a=>a.href)]))) {
    assert.equal(new URL(url).origin,newOrigin,url);
    const response=await request(url);
    assert.equal(response.status,200,url);
    assert.equal(response.headers.get('location'),null,url);
    assert.doesNotMatch(response.headers.get('x-robots-tag')??'',/noindex/i,url);
    const meta=metadata(await response.text());
    assert.equal(meta.canonical,url,url);
    assert.equal(meta.robots,'index,follow,max-image-preview:large',url);
  }
});
for(const expected of builtInventory.urls) test(`built SEO inventory: ${expected.url}`,async()=>{
  // Oracle: build metadata drift requires an explicit reviewed fixture update.
  const response=await request(expected.url);
  assert.equal(response.status,200);
  const actual=metadata(await response.text());
  for(const key of ['robots','canonical','hreflang','title','description','jsonLdTypes','jsonLd','social']) assert.deepEqual(actual[key],expected[key],key);
});
test('404 retains noindex',async()=>{
  assert.equal(metadata(await (await request(newOrigin+'/missing')).text()).robots,'noindex');
});
test('LLM and IndexNow files remain byte-identical to approved sources',()=>{
  for(const name of ['llms.txt','llms-full.txt','6e548543f5dfe595b4046686467f6f97.txt']) assert.deepEqual(readFileSync(join(dist,name)),readFileSync(join(root,'../docs',name)));
});
test('every emitted HTML page has one unified header/footer with all languages',()=>{
  // Oracle: any page bypassing the shared shell or losing a navigation item fails.
  const shells=new Map();
  for(const file of pages) {
    const html=readFileSync(file,'utf8');
    assert.equal((html.match(/data-site-header/g)||[]).length,1,file);
    assert.equal((html.match(/data-site-footer/g)||[]).length,1,file);
    const header=html.match(/<header[^>]*data-site-header[\s\S]*?<\/header>/)[0];
    const footer=html.match(/<footer[^>]*data-site-footer[\s\S]*?<\/footer>/)[0];
    for(const shell of [header,footer]) {
      assert.deepEqual([...shell.matchAll(/hreflang="([^"]+)"/g)].map(m=>m[1]).sort(),['de','en','es','fr','it','pt-BR']);
    }
    // Menus link to the pages, not to #anchors (#528); every page offers all of them.
    for(const slug of ['how-it-works','use-cases','specs','features','pro','faq','download']) assert.match(header,new RegExp(`href="(/[a-z-]+)?/${slug}/"`),`${file}: ${slug}`);
    for(const href of ['/release/privacy-policy','/release/terms','https://github.com/alexandre-machado/audio-blackbox']) assert.ok(footer.includes(href),`${file}: ${href}`);
    const lang=html.match(/<html lang="([^"]+)"/)[1];
    // The language selector points to the same page in each locale, so its hrefs differ per page; everything else is identical.
    const sameShell=s=>s.replace(/<a href="[^"]*"( lang="[^"]+" hreflang="[^"]+" data-lang=)/g,'<a href=""$1');
    // The footer's page links and the menu follow the page's locale only, never its slug.
    if(shells.has(lang)) assert.deepEqual([sameShell(header),sameShell(footer)],shells.get(lang),file);
    else shells.set(lang,[sameShell(header),sameShell(footer)]);
    // Same element/attribute structure across translated shells.
    const structure=s=>s.replace(/>[^<]+</g,'><').replace(/="[^"]*"/g,'=""');
    assert.deepEqual([structure(header),structure(footer)],shells.get('en')?.map(structure)??[structure(header),structure(footer)]);
  }
});
test('no template placeholders or front matter leak into output',()=>{
  for(const file of files().filter(f=>/\.(html|css|txt|xml)$/.test(f))) {
    const source=readFileSync(file,'utf8');
    assert.doesNotMatch(source,/\{%|\{\{|^---\n/,file);
  }
});
test('every internal link, asset and fragment resolves through the Worker',async()=>{
  // Oracle: removing a file, breaking a relative path or renaming an anchor fails.
  for(const file of pages) {
    const html=readFileSync(file,'utf8');
    const path=file.slice(dist.length).replace(/\/index\.html$/,'/').replace(/(\/release\/(privacy-policy|terms))\.html$/,'$1');
    const url=`${newOrigin}${path}`;
    for(const match of html.matchAll(/<(?:a|img|script|link)\b[^>]*>/g)) {
      const a=attrs(match[0]); const href=a.href??a.src;
      if(!href) continue;
      let target=new URL(href,url);
      if(target.origin!==newOrigin) continue;
      assert.ok(!target.pathname.startsWith(base+'/'),`${file}: legacy prefix ${href}`);
      let response=await request(target.href);
      // Generated root links/assets must not pay the old prefix redirect.
      // Historical relative links in engineering documents may still be aliases.
      if(href.startsWith('/') || href.startsWith(newOrigin)) assert.equal(response.status,200,`${file}: direct ${href}`);
      for(let n=0;response.status===301&&n<5;n++) { target=new URL(response.headers.get('location'));response=await request(target.href); }
      assert.equal(response.status,200,`${file}: ${href}`);
      if(target.hash) {
        const body=await response.text();
        const id=decodeURIComponent(target.hash.slice(1));
        assert.ok([...body.matchAll(/\bid="([^"]+)"/g)].some(m=>m[1]===id),`${file}: missing fragment ${href}`);
      }
    }
  }
});
test('approved bilingual legal main content is unchanged',()=>{
  for(const name of ['privacy-policy','terms']) {
    const main=s=>s.match(/<main\b[^>]*>[\s\S]*?<\/main>/)[0];
    assert.equal(main(readFileSync(join(dist,`release/${name}.html`),'utf8')),main(readFileSync(join(root,`../docs/release/${name}.html`),'utf8')));
  }
});
test('visible FAQ and JSON-LD both reproduce approved YAML in every locale',()=>{
  // Oracle: omitting/rewording a visible answer, or rendering the wrong locale,
  // fails independently of the historical inventory metadata.
  const languages=parse(readFileSync(join(root,'../docs/_data/languages.yml'),'utf8'));
  for(const language of languages) {
    const data=parse(readFileSync(join(root,`../docs/_data/landing/${language.lang.toLowerCase()}.yml`),'utf8'));
    const html=readFileSync(join(dist,language.path.slice(1),'faq/index.html'),'utf8');
    assert.ok(html.includes(`<html lang="${language.lang}">`));
    const faq=html.match(/<section id="faq">([\s\S]*?)<\/section>/)[1];
    const visible=[...faq.matchAll(/<h2[^>]*>(.*?)<\/h2>\s*<p[^>]*>(.*?)<\/p>/gs)].map(m=>({q:decode(m[1]),a:decode(m[2])}));
    assert.deepEqual(visible,data.faq,language.lang);
    const structured=metadata(html).jsonLd.find(d=>d['@type']==='FAQPage');
    assert.deepEqual(structured.mainEntity.map(e=>({q:e.name,a:e.acceptedAnswer.text})),data.faq,language.lang);
  }
});
test('production analytics loaders are preserved exactly once',()=>{
  // Oracle: dropping analytics while removing Liquid control blocks fails.
  for(const file of pages.filter(p=>!p.endsWith('/design/model.html'))) {
    const html=readFileSync(file,'utf8');
    for(const loader of ['googletagmanager.com/gtm.js','clarity.ms/tag']) assert.equal(html.split(loader).length-1,1,`${file}: ${loader}`);
  }
});

const sourceLayout=readFileSync(join(root,'../docs/_layouts/landing.html'),'utf8');
const sourceHeader=sourceLayout.slice(sourceLayout.indexOf('<li><a href="#what-is">'),sourceLayout.indexOf('<!-- Hero'));
const sourceFooter=sourceLayout.match(/<footer>[\s\S]*?<\/footer>/)[0];
const keys=source=>[...new Set([...source.matchAll(/t\.(\w+)/g)].map(m=>m[1]))];
const visible=s=>decode(s.replace(/<[^>]*>/g,'')).replace(/\s+/g,' ').trim();
for(const language of parse(readFileSync(join(root,'../docs/_data/languages.yml'),'utf8'))) {
  test('approved navigation/footer labels: '+language.lang,async()=>{
    // Oracle: dropping or translating any approved shell label incorrectly fails.
    const t=parse(readFileSync(join(root,'../docs/_data/landing/'+language.lang.toLowerCase()+'.yml'),'utf8'));
    const html=readFileSync(join(dist,language.path.slice(1),'index.html'),'utf8');
    const header=html.match(/<header[^>]*data-site-header[\s\S]*?<\/header>/)[0];
    const footer=html.match(/<footer[^>]*data-site-footer[\s\S]*?<\/footer>/)[0];
    for(const [source,output] of [[sourceHeader,header],[sourceFooter,footer]]) {
      for(const key of keys(source).filter(k=>k!=='language_label')) assert.ok(visible(output).includes(visible(t[key])),language.lang+': '+key);
    }
    assert.ok(visible(header).includes(t.nav_pro));
    assert.ok(header.includes('>GitHub</a>'));
    assert.ok(footer.includes('/blob/main/LICENSE'));
    // The live footer carries no contact e-mail; it lives on the Terms page (approved copy).
    assert.ok(!footer.includes('mailto:'));
    // Replace every translated value with a sentinel: no English label may
    // survive in the shell (brand, GitHub, email and language names are proper names).
    const {header:renderHeader,footer:renderFooter}=await import('../templates/layout.mjs');
    const languages=[{...language,name:'LANGUAGE'}];
    const context={t:Object.fromEntries(Object.keys(t).map(k=>[k,'TRANSLATED'])),page:language,languages};
    for(const output of [renderHeader(context),renderFooter(context)]) {
      assert.equal(visible(output).replaceAll('Audio Blackbox','').replaceAll('GitHub','').replaceAll('alexandre@machado.cc','').replaceAll('LANGUAGE','').replaceAll('TRANSLATED','').trim(),'');
    }
  });
}
test('dist contains no Jekyll-excluded paths or dotfiles',()=>{
  // Oracle: publishing any hidden/source/backup file fails, including directories.
  const config=parse(readFileSync(join(root,'../docs/_config.yml'),'utf8'));
  const walk=dir=>readdirSync(dir,{withFileTypes:true}).flatMap(e=>[join(dir,e.name),...(e.isDirectory()?walk(join(dir,e.name)):[])]);
  for(const path of walk(dist)) assert.ok(publishable(path.slice(dist.length+1),config.exclude??[]),path);
});

// Oracle (AB-2911-12, #509): Google showed the wrong site icon, which motivated the move.
// The new host must serve /favicon.ico directly (200, no redirect, no noindex) as a real ICO
// that includes 48x48, and the home page's rel="icon" must resolve directly to a square
// image of at least 48x48 that robots.txt does not block.
function icoSizes(buf) {
  assert.equal(buf.readUInt16LE(0), 0, 'ICO reserved');
  assert.equal(buf.readUInt16LE(2), 1, 'ICO type');
  return Array.from({ length: buf.readUInt16LE(4) }, (_, i) => {
    const w = buf[6 + i * 16] || 256, h = buf[7 + i * 16] || 256;
    return `${w}x${h}`;
  });
}
function pngSize(buf) {
  assert.equal(buf.subarray(1, 4).toString('latin1'), 'PNG', 'PNG signature');
  return [buf.readUInt32BE(16), buf.readUInt32BE(20)];
}
test('new host serves /favicon.ico directly as an ICO that includes 48x48', async () => {
  const response = await request('https://audioblackbox.machado.cc/favicon.ico');
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('Location'), null);
  assert.equal(response.headers.get('X-Robots-Tag'), null);
  const sizes = icoSizes(Buffer.from(await response.arrayBuffer()));
  assert.ok(sizes.includes('48x48'), sizes.join(','));
});
test('home rel="icon" is a direct 200 square image of at least 48x48, not blocked by robots.txt', async () => {
  const html = readFileSync(join(dist, 'index.html'), 'utf8');
  const tag = html.match(/<link[^>]+rel="icon"[^>]*>/)?.[0];
  assert.ok(tag, 'rel=icon present');
  const href = tag.match(/href="([^"]+)"/)[1];
  const url = new URL(href, 'https://audioblackbox.machado.cc/');
  assert.equal(url.origin, 'https://audioblackbox.machado.cc');
  const response = await request(url.href);
  assert.equal(response.status, 200, url.href);
  assert.equal(response.headers.get('Location'), null);
  const [w, h] = pngSize(Buffer.from(await response.arrayBuffer()));
  assert.equal(w, h, 'square');
  assert.ok(w >= 48, `size ${w}`);
  const robots = readFileSync(join(dist, 'robots.txt'), 'utf8');
  for (const line of robots.split('\n').filter(l => /^disallow:/i.test(l.trim()))) {
    const rule = line.split(':')[1].trim();
    assert.ok(!rule || !url.pathname.startsWith(rule), `robots blocks ${url.pathname}`);
  }
});
