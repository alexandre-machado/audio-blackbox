import { relative, json } from '../lib.mjs';

// Visitor language recognition. The decision is client-side only: every visitor and crawler receives the same
// English HTML at "/", so caching and SEO are unaffected. Only an explicit choice in the language selector is
// stored, in a first-party cookie (`ab_lang`, no personal data); detection itself never writes anything.
// Secure is omitted only on plain http: so local tests can read the cookie back.

// Runs in the <head> of the English home only, before first paint and before any analytics loader. Without a valid cookie, a visitor who
// arrives from another page of this site (e.g. chose English in the selector while cookies are blocked) is
// left on English: detection only applies to entries from outside the site.
export function detectScript(languages) {
  const paths = Object.fromEntries(languages.map(l => [l.lang, relative(l.path)]));
  const primary = Object.fromEntries(languages.map(l => [l.lang.split('-')[0].toLowerCase(), l.lang]));
  return `<script>(function(){try{var P=${json(paths)},K=${json(primary)};
var m=document.cookie.match(/(?:^|;\\s*)ab_lang=([^;]*)/),c=m&&m[1],q=location.search;
if(/[?&]hl=en(&|$)/.test(q))return;
if(!(c&&Object.prototype.hasOwnProperty.call(P,c))){c='en';var r=document.referrer;if(r&&r.indexOf(location.origin+'/')===0)return;var n=navigator.languages;if(!n||!n.length)n=[navigator.language];
var p=String(n[0]||'').split('-')[0].toLowerCase();if(Object.prototype.hasOwnProperty.call(K,p))c=K[p]}
if(c!=='en'){document.abGo=1;location.replace(P[c]+q+location.hash)}}catch(e){}})();</script>`;
}

// Old one-page anchors (#faq, #features, ...) now live on their own pages. Runs in the <head> of every locale home,
// after the detection script: when detection already started a redirect (document.abGo) it stays out of the way, so
// "/#faq" from a Portuguese browser ends on the Portuguese home, whose own copy of this script then finishes the job.
// Nothing but the fragment is read; the query string is not carried over.
export const fragmentScript = (home, map) => `<script>(function(){try{if(document.abGo)return;var M=${json(map)},h=location.hash.slice(1);
if(h&&Object.prototype.hasOwnProperty.call(M,h))location.replace(${json(home)}+M[h])}catch(e){}})();</script>`;

// Included once per page: choosing a language in the selector remembers it before the link navigates.
export const clickScript = languages => `<script>(function(){var L=${json(Object.fromEntries(languages.map(l => [l.lang, 1])))};document.addEventListener('click',function(e){try{var a=e.target&&e.target.closest&&e.target.closest('a[data-lang]'),v=a&&a.getAttribute('data-lang');
if(v&&Object.prototype.hasOwnProperty.call(L,v))document.cookie='ab_lang='+v+'; Path=/; Max-Age=31536000; SameSite=Lax'+(location.protocol==='http:'?'':'; Secure')}catch(x){}})})();</script>`;
