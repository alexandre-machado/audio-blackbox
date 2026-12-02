// Page scripts. The VU animation is gated on prefers-reduced-motion; the calculator is the shared code unchanged.
import {landingVuScript, landingCalcScript} from './landingScript.mjs';
export function homeScript(context) {
  const source = landingVuScript(context);
  const loop = 'setInterval(updateVuMeter, 100);';
  if (!source.includes(loop)) throw new Error('landingScript changed: VU loop not found');
  return source.replace(loop, `if (typeof window !== 'undefined' && window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) { updateVuMeter(); } else { ${loop} }`);
}
export const specsScript = landingCalcScript;
// Musicians page: a Short is a plain link until clicked; the click swaps it for the privacy-enhanced player (and moves
// focus to it). Nothing is requested from YouTube before that. Modified clicks keep the link's own behaviour.
export const shortsScript = () => `<script>(function(){document.querySelectorAll('a[data-short]').forEach(function(a){a.addEventListener('click',function(e){
if(e.defaultPrevented||e.button||e.metaKey||e.ctrlKey||e.shiftKey||e.altKey)return;e.preventDefault();
var f=document.createElement('iframe');f.className='short-frame';f.setAttribute('loading','lazy');f.setAttribute('title',a.getAttribute('aria-label'));
f.setAttribute('allow','autoplay; encrypted-media; picture-in-picture');f.setAttribute('allowfullscreen','');f.setAttribute('referrerpolicy','strict-origin-when-cross-origin');
f.setAttribute('src','https://www.youtube-nocookie.com/embed/'+a.getAttribute('data-short')+'?autoplay=1&playsinline=1');
a.parentNode.replaceChild(f,a);f.focus()})})})();</script>`;
