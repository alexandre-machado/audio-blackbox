import { escape, relative } from '../lib.mjs';
import { detectScript, clickScript, fragmentScript } from './language.mjs';
import { PAGES, FRAGMENTS, pagePath } from '../pages.mjs';

// One shell for every page. Only approved labels and locale destinations vary.
// A leading emoji in an approved label stays in the DOM text (hidden and aria-hidden) and a drawn SVG
// replaces it visually, so the approved label text is unchanged while no emoji is displayed.
const slidersIcon = '<svg class="nav-icon" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true" focusable="false"><path d="M4 7h9M17 7h3M4 17h3M11 17h9"/><circle cx="15" cy="7" r="2"/><circle cx="9" cy="17" r="2"/></svg>';
const navLabel = value => escape(value).replace(/^(\p{Extended_Pictographic}\uFE0F?)\s*/u, `${slidersIcon}<span class="emoji" aria-hidden="true" hidden>$1</span> `);
const menuIcon = '<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true" focusable="false"><path class="menu-bars" d="M4 7h16M4 12h16M4 17h16"/><path class="menu-x" d="M6 6l12 12M18 6L6 18"/></svg>';
export function header({t, page, languages}) {
  return `<header class="site-header" data-site-header>
  <div class="site-shell">
    <a class="site-brand" href="${relative(page.path)}"><img src="${relative('/assets/icon.png')}" width="36" height="36" alt="">Audio Blackbox</a>
    <button type="button" class="site-menu-toggle" aria-expanded="false" aria-controls="site-menu" aria-label="${escape(t.menu_label)}">${menuIcon}</button>
    <div class="site-menu" id="site-menu">
    <nav class="site-nav" aria-label="${escape(t.menu_label)}">
      <a href="${relative(page.path + 'how-it-works/')}">${escape(t.nav_overview)}</a>
      <a href="${relative(page.path + 'use-cases/')}">${escape(t.nav_usecases)}</a>
      <a href="${relative(page.path + 'specs/')}">${escape(t.nav_specs)}</a>
      <a href="${relative(page.path + 'how-it-works/')}#how-to-use">${escape(t.nav_usage)}</a>
      <a href="${relative('/design/')}">${navLabel(t.nav_design)}</a>
      <a href="https://github.com/alexandre-machado/audio-blackbox">GitHub</a>
      <a href="${relative(page.path + 'features/')}">${escape(t.nav_features)}</a>
      <a href="${relative(page.path + 'pro/')}">${escape(t.nav_pro)}</a>
      <a href="${relative(page.path + 'faq/')}">${escape(t.nav_faq)}</a>
      <a href="${relative(page.path + 'download/')}">${escape(t.nav_download)}</a>
    </nav>
    <div class="site-languages" role="navigation" aria-label="${escape(t.language_label)}">${languageLinks(languages, page)}</div>
    </div>
  </div>
</header>`;
}
// The selector points to the same page in the other locale; pages without a locale variant (legal, docs, design,
// 404) have no `slug` and fall back to each locale's home.
function languageLinks(languages, page) {
  return languages.map(l=>`<a href="${relative(page.slug === undefined || (page.slug === 'comparison' && l.lang !== 'en' && l.lang !== 'pt-BR') ? l.path : pagePath(l, page.slug))}" lang="${l.lang}" hreflang="${l.lang}" data-lang="${l.lang}">${escape(l.name)}</a>`).join(' ');
}
export function footer({t, page, languages}) {
  return `<footer class="site-footer" data-site-footer><div class="site-shell">
  <a class="site-brand" href="${relative('/')}">Audio Blackbox</a>
  <p>${escape(t.footer_desc)}</p>
  <h2 class="site-footer-title">${escape(t.site_pages)}</h2>
  <div class="site-footer-links">
    ${PAGES.map(p => `<a href="${relative(page.path + p.slug + '/')}">${escape(t[p.tag])}</a>`).join('\n    ')}
  </div>
  <h2 class="site-footer-title">${escape(t.documentation)}</h2>
  <div class="site-footer-links">
    <a href="${relative('/design/')}">${escape(t.design_link)}</a>
    <a href="https://github.com/alexandre-machado/audio-blackbox/blob/main/docs/README.md">${escape(t.architecture_link)}</a>
    <a href="https://github.com/alexandre-machado/audio-blackbox/blob/main/AGENTS.md">${escape(t.invariants_link)}</a>
    <a href="${relative('/release/privacy-policy')}">${escape(t.privacy_link)}</a>
    <a href="${relative('/release/terms') + (page.lang === 'pt-BR' ? '#pt-br' : '')}">${escape(t.terms_link)}</a>
  </div>
  <h2 class="site-footer-title">${escape(t.open_source)}</h2>
  <div class="site-footer-links">
    <a href="https://github.com/alexandre-machado/audio-blackbox">${escape(t.repo_link)}</a>
    <a href="https://github.com/alexandre-machado/audio-blackbox/blob/main/LICENSE">${escape(t.license_link)}</a>
  </div>
  <div class="site-languages">${languageLinks(languages, page)}</div>
  <p>${t.copyright}</p><p>${t.consent}</p>
  </div></footer>`;
}
// Menu behaviour is progressive: without JS the menu is simply visible (the `js` class gates the collapse).
const menuScript = `<script>(function(){var h=document.querySelector('.site-header'),b=h&&h.querySelector('.site-menu-toggle');if(!b)return;
function set(o){h.classList.toggle('menu-open',o);b.setAttribute('aria-expanded',o?'true':'false')}
b.addEventListener('click',function(){set(b.getAttribute('aria-expanded')!=='true')});
h.addEventListener('keydown',function(e){if(e.key==='Escape'&&h.classList.contains('menu-open')){set(false);b.focus()}});
h.querySelectorAll('.site-menu a').forEach(function(a){a.addEventListener('click',function(){set(false)})})})();</script>`;
const fonts = `<link rel="preconnect" href="https://fonts.googleapis.com"><link rel="preconnect" href="https://fonts.gstatic.com" crossorigin><link href="https://fonts.googleapis.com/css2?family=Roboto:wght@400;500;700&family=Roboto+Mono:wght@400;500;600&display=swap" rel="stylesheet">`;
// Pages that bring their own Google Fonts stylesheet (legal pages, design prototype) only need Roboto for the
// shell, so its stylesheet loads without blocking first paint (a second blocking request delays LCP).
const fontsDeferred = fonts.replace('rel="stylesheet">','rel="stylesheet" media="print" onload="this.media=\'all\'">') + '<noscript>' + fonts.replace(/<link rel="preconnect"[^>]*>/g,'') + '</noscript>';
export function layout({head,body,scripts='',context,detect=false,fragments=false}) {
  return `<!DOCTYPE html>\n<html lang="${context.page.lang}"><head><script>document.documentElement.classList.add('js')</script>${detect ? detectScript(context.languages) : ''}${fragments ? fragmentScript(relative(context.page.path), FRAGMENTS) : ''}${head}${head.includes('family=Roboto') ? '' : fontsDeferred}
<link rel="stylesheet" href="${relative('/assets/css/tokens.css')}">
<link rel="stylesheet" href="${relative('/assets/css/shell.css')}"></head>
<body>${header(context)}${body}${footer(context)}${menuScript}${clickScript(context.languages)}${scripts}</body></html>\n`;
}
