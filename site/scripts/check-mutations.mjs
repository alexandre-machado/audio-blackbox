// Optional developer check: mutate production templates, require a specific
// parity failure, then restore the source and rebuild even if the check fails.
import { readFileSync, writeFileSync } from 'node:fs';
import { execFileSync, spawnSync } from 'node:child_process';
const root=new URL('../',import.meta.url);
const mutations=[
  {file:'../cloudflare/worker.js',from:"if (url.hostname === newHost) {",to:"if (url.hostname === newHost) { headers.set('X-Robots-Tag', 'noindex');",failure:'sitemap pages and hreflang'},
  {file:'../docs/sitemap.xml',from:'<loc>https://audioblackbox.machado.cc/</loc>',to:'<loc>https://audioblackbox.machado.cc/broken</loc>',failure:'sitemap pages and hreflang'},
  {file:'../cloudflare/worker.js',from:'if (isOld || url.protocol',to:"if (isOld) return Response.redirect('https://audioblackbox.machado.cc/audio-blackbox' + path + url.search, 301);\n  if (isOld || url.protocol",failure:'old URL redirects in one hop'},
  {file:'publishable.mjs',from:'return false;',to:'return true;',test:'test/publishable.test.mjs',failure:'static copy excludes hidden'},
  {file:'templates/layout.mjs',from:'escape(t.nav_pro)',to:"'Pro'",failure:'approved navigation/footer labels: pt-BR'},
  {file:'templates/layout.mjs',from:'escape(t.license_link)',to:"''",failure:'approved navigation/footer labels: en'},
  {file:'templates/document.mjs',from:"meta('robots','noindex')",to:"meta('robots','index')",failure:'404 retains noindex'},

  {file:'templates/landingHead.mjs',from:'rel="canonical"',to:'rel="broken-canonical"',failure:'sitemap pages and hreflang'},
  {file:'templates/layout.mjs',from:'page.slug === undefined ? l.path : pagePath(l, page.slug)',to:'l.path',test:'test/pages.test.mjs',failure:'the selector (header and footer) points to the same page'},
  {file:'templates/language.mjs',from:'if(document.abGo)return;',to:'',test:'test/pages.test.mjs',failure:'does not fight the language detection'},
  {file:'templates/homeBody.mjs',from:'${poster(i + 1)}<span class="short-tag">',to:'${poster(i + 1)}<img src="https://i.ytimg.com/vi/${id}/hq720.jpg" alt=""><span class="short-tag">',test:'test/pages.test.mjs',failure:'no YouTube resource before the click'},
  {file:'templates/landingHead.mjs',from:"const isHome = slug === '', isFaq = slug === 'faq';",to:"const isHome = slug === '', isFaq = slug === 'faq' || isHome;",test:'test/pages.test.mjs',failure:'JSON-LD only where meaningful'},
  {file:'build.mjs',from:"fragments:slug==='',",to:'fragments:true,',test:'test/pages.test.mjs',failure:'mapper script is on the six locale homes only'},
  {file:'pages.mjs',from:"extraIds: ['screenshots', 'privacy']",to:"extraIds: ['screenshots']",test:'test/pages.test.mjs',failure:'without JS every old fragment has exactly one target'},
  {file:'templates/layout.mjs',from:'${footer(context)}',to:'',failure:'every emitted HTML page has one unified header/footer'},
  {file:'templates/layout.mjs',from:"relative('/assets/icon.png')",to:"relative('/assets/missing.png')",failure:'every internal link, asset and fragment resolves'},
  {file:'home.css',from:'flex-wrap: wrap; align-items: center; gap: 0 10px',to:'flex-wrap: wrap; gap: 0 10px',test:'test/pages.test.mjs',failure:'breadcrumb: items and separators share one flex row'},
  {file:'templates/homeBody.mjs',from:'m.insertBefore(a,m.firstElementChild)',to:'0',test:'test/pages.test.mjs',failure:'the random pick shows every Short exactly once'},
];
for(const mutation of mutations) {
  const file=new URL(mutation.file,root);
  const original=readFileSync(file,'utf8');
  if(!original.includes(mutation.from)) throw new Error(`Mutation target missing: ${mutation.file}`);
  try {
    writeFileSync(file,original.replace(mutation.from,mutation.to));
    execFileSync(process.execPath,['build.mjs'],{cwd:root});
    const result=spawnSync(process.execPath,['--test','--test-reporter=spec',mutation.test ?? 'test/parity.test.mjs'],{cwd:root,encoding:'utf8'});
    const output=result.stdout+result.stderr;
    if(result.status!==1||!output.split('\n').some(line=>line.includes('✖')&&line.includes(mutation.failure))) throw new Error(`Mutation did not produce expected test failure:\n${output}`);
    console.log(`Verified mutation: ${mutation.file} -> ${mutation.failure}`);
  } finally {
    writeFileSync(file,original);
    execFileSync(process.execPath,['build.mjs'],{cwd:root});
  }
}
