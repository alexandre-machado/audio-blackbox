// Renders a 1200x630 share image from the 2026-11 brand pieces: grid + registration marks, flight-orange glow,
// orange/slate waveform, the flight-recorder icon. The six approved images (docs/assets/og-home-b*.png) are fixed
// assets wired into the home pages' og:image/twitter:image; their exact invocations are listed in site/README.md.
//   node scripts/build-og.mjs [--tagline "TEXT"] [--out path.png]   (needs Playwright's Chromium; fonts load from fonts.googleapis.com)
// The tagline is the owner-approved slogan (AB-2911-26).
import { chromium } from 'playwright';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
const arg = name => { const i = process.argv.indexOf(name); return i > 0 ? process.argv[i + 1] : undefined; };
const tagline = (arg('--tagline') ?? 'Save the recent past,<br>on demand.');
const outPath = arg('--out') ?? null;
const root = join(dirname(fileURLToPath(import.meta.url)), '../..');
const icon = (await readFile(join(root, 'docs/assets/icon.png'))).toString('base64');
const bars = (n, color, phase) => Array.from({length: n}, (_, i) => {
  const v = 0.2 + 0.8 * Math.abs(Math.sin((i + phase) * 0.9) * 0.6 + Math.sin((i + phase) * 0.37 + 1) * 0.4) * Math.sin((i / (n - 1)) * Math.PI * 0.8 + 0.3);
  return `<i style="height:${Math.max(8, Math.round(v * 150))}px;background:${color}"></i>`;
}).join('');
const html = `<!doctype html><meta charset="utf-8"><link href="https://fonts.googleapis.com/css2?family=Roboto:wght@400;700&family=Roboto+Mono:wght@500&display=swap" rel="stylesheet">
<style>
*{box-sizing:border-box;margin:0}
body{width:1200px;height:630px;overflow:hidden;position:relative;background:#0a0e17;font-family:Roboto,sans-serif;color:#e2e8f0;
background-image:radial-gradient(55% 70% at 50% 52%,rgba(255,87,34,.34),transparent 72%),linear-gradient(rgba(255,255,255,.04) 1px,transparent 1px),linear-gradient(90deg,rgba(255,255,255,.04) 1px,transparent 1px);background-size:auto,48px 48px,48px 48px}
.m{position:absolute;width:18px;height:18px}.m::before,.m::after{content:"";position:absolute;background:#475569}.m::before{left:8px;width:2px;height:18px}.m::after{top:8px;width:18px;height:2px}
.w{position:absolute;bottom:52px;display:flex;align-items:center;gap:7px;height:160px}.w i{display:block;width:6px;border-radius:3px}
.main{position:absolute;left:0;right:0;top:150px;display:flex;align-items:center;justify-content:center;gap:40px}
.main img{width:250px;height:250px;filter:drop-shadow(0 20px 30px rgba(0,0,0,.55)) drop-shadow(0 0 40px rgba(255,87,34,.4))}
h1{font-size:84px;font-weight:700;letter-spacing:-2px;line-height:1;color:#f8fafc}
p{margin-top:16px;font:500 22px 'Roboto Mono',monospace;letter-spacing:1px;color:#ff7a4d}
</style>
<i class="m" style="left:28px;top:28px"></i><i class="m" style="right:28px;top:28px"></i><i class="m" style="left:28px;bottom:28px"></i><i class="m" style="right:28px;bottom:28px"></i>
<div class="w" style="left:48px">${bars(18, '#ff5722', 0)}</div><div class="w" style="right:48px">${bars(18, '#3b4a63', 7)}</div>
<div class="main"><img src="data:image/png;base64,${icon}" alt=""><div><h1>Audio<br>Blackbox</h1><p>${tagline}</p></div></div>`;
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1200, height: 630 } });
await page.setContent(html, { waitUntil: 'networkidle' });
await page.evaluate(() => document.fonts.ready);
await page.screenshot({ path: outPath ?? join(root, 'docs/assets/og-home-b.png') });
await browser.close();
console.log('Wrote ' + (outPath ?? 'docs/assets/og-home-b.png'));
