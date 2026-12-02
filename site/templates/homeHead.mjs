// Landing head for all six locales: the shared landing head with the 2026-11 type pairing (Roboto + Roboto Mono, Apache-2.0,
// same Google Fonts host the site already uses) and a preload for the LCP image.
import {landingHead} from './landingHead.mjs';
import {relative} from '../lib.mjs';
export function homeHead(context) {
  const fonts = `<!-- Fonts -->
  <link rel="preconnect" href="https://fonts.googleapis.com">
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
  <link href="https://fonts.googleapis.com/css2?family=Roboto:wght@400;500;700&family=Roboto+Mono:wght@400;500;600&display=swap" rel="stylesheet">
  ${(context.page.slug ?? '') === '' ? `<link rel="preload" as="image" type="image/avif" href="${relative('/assets/img/icon-512.avif')}" imagesrcset="${relative('/assets/img/icon-256.avif')} 256w, ${relative('/assets/img/icon-512.avif')} 512w" imagesizes="(max-width: 600px) 200px, 340px" fetchpriority="high">` : ''}
`;
  const head = landingHead(context);
  if (!/<!-- Fonts -->[\s\S]*$/.test(head)) throw new Error('landingHead changed: <!-- Fonts --> marker not found');
  return head.replace(/<!-- Fonts -->[\s\S]*$/, fonts);
}
