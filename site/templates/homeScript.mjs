// Page scripts. The VU animation is gated on prefers-reduced-motion; the calculator is the shared code unchanged.
import {landingVuScript, landingCalcScript} from './landingScript.mjs';
export function homeScript(context) {
  const source = landingVuScript(context);
  const loop = 'setInterval(updateVuMeter, 100);';
  if (!source.includes(loop)) throw new Error('landingScript changed: VU loop not found');
  return source.replace(loop, `if (typeof window !== 'undefined' && window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) { updateVuMeter(); } else { ${loop} }`);
}
export const specsScript = landingCalcScript;
