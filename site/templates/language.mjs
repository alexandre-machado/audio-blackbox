import { relative, json } from '../lib.mjs';

// Visitor language recognition. The decision is client-side only: every visitor and crawler receives the same
// English HTML at "/", so caching and SEO are unaffected. The choice is remembered in a first-party cookie
// (`ab_lang`, no personal data). Secure is omitted only on plain http: so local tests can read it back.
const cookieWrite = `function w(v){document.cookie='ab_lang='+v+'; Path=/; Max-Age=31536000; SameSite=Lax'+(location.protocol==='http:'?'':'; Secure')}`;

// Runs in the <head> of the English home only, before first paint.
export function detectScript(languages) {
  const paths = Object.fromEntries(languages.map(l => [l.lang, relative(l.path)]));
  const primary = Object.fromEntries(languages.map(l => [l.lang.split('-')[0].toLowerCase(), l.lang]));
  return `<script>(function(){try{var P=${json(paths)},K=${json(primary)};${cookieWrite}
var m=document.cookie.match(/(?:^|;\\s*)ab_lang=([^;]*)/),c=m&&m[1],q=location.search;
if(/[?&]hl=en(&|$)/.test(q)){w('en');return}
if(!(c&&Object.prototype.hasOwnProperty.call(P,c))){c='en';var n=navigator.languages;if(!n||!n.length)n=[navigator.language];
var p=String(n[0]||'').split('-')[0].toLowerCase();if(Object.prototype.hasOwnProperty.call(K,p))c=K[p];w(c)}
if(c!=='en')location.replace(P[c]+q+location.hash)}catch(e){}})();</script>`;
}

// Included once per page: choosing a language in the selector remembers it before the link navigates.
export const clickScript = `<script>(function(){document.addEventListener('click',function(e){try{var a=e.target&&e.target.closest&&e.target.closest('a[data-lang]');
if(a)document.cookie='ab_lang='+a.getAttribute('data-lang')+'; Path=/; Max-Age=31536000; SameSite=Lax'+(location.protocol==='http:'?'':'; Secure')}catch(x){}})})();</script>`;
