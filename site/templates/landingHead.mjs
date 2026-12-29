// Ported from docs/_layouts/landing.html; approved copy remains in docs/_data/landing.
import {escape, json, stripHtml, relative, absolute} from '../lib.mjs';
import {PAGES, USE_CASE_PAGES, pagePath} from '../pages.mjs';
// Per-page title/description (home keeps the approved ones; every other page derives from its approved section name).
function pageMeta(t, slug) {
  const brand = 'Audio Blackbox';
  const withBrand = title => title.includes(brand) ? title : `${title} | ${brand}`;
  if (slug === '') return {title: t.title, description: t.description, social: t.social_description, crumbs: []};
  if (slug === 'comparison') return {title: t.comparison_title, description: t.comparison_description, social: t.comparison_description, crumbs: [{slug, name: t.comparison_title}]};
  const useCase = USE_CASE_PAGES.find(x => x.slug === slug);
  if (useCase) return {title: withBrand(t[useCase.title]), description: t[useCase.desc], social: t[useCase.desc], crumbs: [{slug: 'use-cases', name: t.nav_usecases}, {slug, name: t.usecases[useCase.index].title}]};
  const p = PAGES.find(x => x.slug === slug);
  return {title: withBrand(stripHtml(t[p.title])), description: t[p.desc], social: t[p.desc], crumbs: [{slug, name: t[p.tag]}]};
}
export function landingHead({t,page,languages}) {
const slug = page.slug ?? '';
const meta = pageMeta(t, slug);
const alternateLanguages = slug === 'comparison' ? languages.filter(l => l.lang === 'en' || l.lang === 'pt-BR') : languages;
const useCase = USE_CASE_PAGES.find(x => x.slug === slug);
const breadcrumb = meta.crumbs.length ? `<script type="application/ld+json">${json({'@context': 'https://schema.org', '@type': 'BreadcrumbList', itemListElement: [{name: t.home_label, slug: ''}, ...meta.crumbs].map((c, i) => ({'@type': 'ListItem', position: i + 1, name: stripHtml(c.name), item: absolute(pagePath(page, c.slug))}))})}</script>` : '';
const isHome = slug === '', isFaq = slug === 'faq';
// One approved 1200x630 share image per language; English keeps the unsuffixed file.
const ogImage = `https://audioblackbox.machado.cc/assets/og-home-b${page.lang === 'en' ? '' : '-' + page.lang.toLowerCase()}.png`;
return `<meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <meta name="robots" content="index,follow,max-image-preview:large">
  <link rel="apple-touch-icon" href="https://audioblackbox.machado.cc/assets/icon.png">
  <title>${escape(meta.title)}</title>
  <meta name="description" content="${escape(meta.description)}">
  <link rel="icon" type="image/png" href="https://audioblackbox.machado.cc/assets/icon.png">
  <link rel="canonical" href="${absolute(page.url)}">
  ${alternateLanguages.map((language, index) => { const forloop = {last:index === alternateLanguages.length - 1}; return `
  <link rel="alternate" hreflang="${language.lang}" href="${absolute(pagePath(language, slug))}">
  `; }).join('')}
  <link rel="alternate" hreflang="x-default" href="${absolute(pagePath(languages[0], slug))}">
  <link rel="sitemap" type="application/xml" href="${relative('/sitemap.xml')}">
  <link rel="alternate" type="text/plain" title="llms.txt" href="${absolute('/llms.txt')}">
  <link rel="alternate" type="text/plain" title="llms-full.txt" href="${absolute('/llms-full.txt')}">

  <!-- Open Graph / Meta -->
  <meta property="og:type" content="website">
  <meta property="og:url" content="${absolute(page.url)}">
  <meta property="og:site_name" content="Audio Blackbox">
  <meta property="og:locale" content="${page.og_locale}">
  ${alternateLanguages.map((language, index) => { const forloop = {last:index === alternateLanguages.length - 1}; return `${(language.og_locale != page.og_locale) ? `
  <meta property="og:locale:alternate" content="${language.og_locale}">
  ` : ''}`; }).join('')}
  <meta property="og:title" content="${escape(meta.title)}">
  <meta property="og:description" content="${escape(meta.social)}">
  <meta property="og:image" content="${ogImage}">
  <meta property="og:image:width" content="1200">
  <meta property="og:image:height" content="630">
  <meta property="og:image:alt" content="${escape(t.og_image_alt ?? 'Audio Blackbox')}">

  <!-- Twitter Card -->
  <meta name="twitter:card" content="summary_large_image">
  <meta name="twitter:title" content="${escape(meta.title)}">
  <meta name="twitter:description" content="${escape(meta.social)}">
  <meta name="twitter:image" content="${ogImage}">

  ${isHome ? `<script type="application/ld+json">{"@context":"https://schema.org","@type":"WebSite","name":"Audio Blackbox","url":"https://audioblackbox.machado.cc/"}</script>` : ''}
  ${breadcrumb}
  ${useCase ? `<script type="application/ld+json">${json({'@context': 'https://schema.org', '@type': 'WebPage', name: meta.title, description: meta.description, url: absolute(page.url), inLanguage: page.lang, about: {'@type': 'MobileApplication', name: 'Audio Blackbox', description: t.usecase_app_line, applicationCategory: 'UtilitiesApplication', operatingSystem: 'Android 10+', isAccessibleForFree: true, installUrl: 'https://play.google.com/store/apps/details?id=cc.machado.audioblackbox', url: 'https://audioblackbox.machado.cc/', offers: {'@type': 'Offer', price: '0', priceCurrency: 'USD'}}})}</script>` : ''}
  ${isHome ? `<!-- Structured Data: MobileApplication (a schema.org subtype of SoftwareApplication) -->
  <script type="application/ld+json">
{
  "@context": "https://schema.org",
  "@type": "MobileApplication",
  "name": "Audio Blackbox",
  "alternateName": ${json(t.title)},
  "url": ${json(absolute(page.url))},
  "description": ${json(stripHtml(t.overview_intro))},
  "applicationCategory": "UtilitiesApplication",
  "operatingSystem": "Android 10+",
  "isAccessibleForFree": true,
  "permissions": "RECORD_AUDIO, POST_NOTIFICATIONS, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, RECEIVE_BOOT_COMPLETED, INTERNET, ACCESS_NETWORK_STATE, com.android.vending.BILLING",
  "installUrl": "https://play.google.com/store/apps/details?id=cc.machado.audioblackbox",
  "downloadUrl": "https://play.google.com/store/apps/details?id=cc.machado.audioblackbox",
  "image": "https://audioblackbox.machado.cc/assets/icon.png",
  "screenshot": [
    "https://audioblackbox.machado.cc/assets/screenshot_dashboard.png",
    "https://audioblackbox.machado.cc/assets/screenshot_gallery.png"
  ],
  "inLanguage": [
    "en",
    "pt-BR",
    "es",
    "fr",
    "de",
    "it"
  ],
  "featureList": [${json(stripHtml(t.feature_lookback_details ? t.feature_lookback_desc + ' ' + t.feature_lookback_details : t.feature_lookback_desc))}, ${json(stripHtml(t.feature_network_desc))}, ${json(stripHtml(t.feature_capture_desc))}, ${json(stripHtml(t.feature_interrupt_desc))}, ${json(stripHtml(t.feature_battery_desc))}, ${json(stripHtml(t.feature_player_desc))}],
  "author": {
    "@type": "Person",
    "name": "Alexandre Machado",
    "url": "https://github.com/alexandre-machado"
  },
  "license": "https://github.com/alexandre-machado/audio-blackbox/blob/main/LICENSE",
  "sameAs": [
    "https://github.com/alexandre-machado/audio-blackbox",
    "https://play.google.com/store/apps/details?id=cc.machado.audioblackbox"
  ],
  "offers": {
    "@type": "Offer",
    "price": "0",
    "priceCurrency": "USD",
    "description": ${json(stripHtml(t.download_intro))}
  }
}
</script>` : ''}

  ${isFaq ? `<!-- Structured Data: FAQPage (mirrors the visible FAQ on this page verbatim) -->
  <script type="application/ld+json">
  {"@context": "https://schema.org", "@type": "FAQPage", "inLanguage": ${json(page.lang)}, "mainEntity": [
    ${t.faq.map((faq, index) => { const forloop = {last:index === t.faq.length - 1}; return `
    {"@type": "Question", "name": ${json(faq.q)}, "acceptedAnswer": {"@type": "Answer", "text": ${json(faq.a)}}}${!(forloop.last) ? `,` : ''}
    `; }).join('')}
  ]}
  </script>` : ''}

  <!-- Fonts -->
  <link rel="preconnect" href="https://fonts.googleapis.com">
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
  <link href="https://fonts.googleapis.com/css2?family=Roboto:wght@400;500;700&family=Roboto+Mono:wght@400;500;600&display=swap" rel="stylesheet">

`;
}
