// Landing script for all six locales: the shared landing script (VU meter, memory calculator, demo alert) with the VU
// animation gated on prefers-reduced-motion. Calculator behaviour is byte-for-byte the shared code.
import {landingScript} from './landingScript.mjs';
export function homeScript(context) {
  const source = landingScript(context);
  const loop = 'setInterval(updateVuMeter, 100);';
  if (!source.includes(loop)) throw new Error('landingScript changed: VU loop not found');
  return source.replace(loop, `if (typeof window !== 'undefined' && window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) { updateVuMeter(); } else { ${loop} }`);
}
