// Landing + page bodies for all six locales (2026-11 redesign; split into pages in #528). Approved copy stays in docs/_data/landing/<locale>.yml;
// optional keys (slogan, feature_lookback_details*, feature_network_short) render only when a locale defines them.
import {escape, relative} from '../lib.mjs';
import {PAGES, USE_CASE_PAGES, MUSICIANS_SLUG, JOURNALISTS_SLUG, SHORTS, JOURNALISTS_SHORTS, pagePath} from '../pages.mjs';

const PLAY = 'https://play.google.com/store/apps/details?id=cc.machado.audioblackbox';
const img = name => relative(`/assets/img/${name}`);
const check = '<svg class="tick" width="16" height="16" viewBox="0 0 16 16" aria-hidden="true" focusable="false"><path d="M3 8.5l3.2 3L13 4.5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="square"/></svg>';
const playIcon = '<svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" focusable="false"><path d="M3.609 1.814L13.792 12 3.61 22.186a2.008 2.008 0 0 1-.61-1.425V3.24c0-.547.22-1.044.609-1.426zm11.602 11.602l2.392 2.392-12.79 7.382 10.398-9.774zm0-2.832L4.813 0.81l12.79 7.383-2.392 2.391zm1.414 1.416l3.528 2.037c.854.493.854 1.302 0 1.795l-3.528 2.037-2.122-2.122 2.122-2.122l-.001-.025z"/></svg>';
const shield = '<svg width="44" height="44" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M12 2.5l8 3v6.2c0 4.7-3.3 8.4-8 9.8-4.7-1.4-8-5.1-8-9.8V5.5l8-3z"/><path d="M8.5 12.2l2.5 2.5 4.5-5" stroke-linecap="square"/></svg>';

// Responsive <picture>: AVIF, then WebP, then palette PNG. Dimensions are the intrinsic 9:16 capture ratio.
function shot(lang, name, alt, {sizes, eager = false}) {
  const set = ext => [360, 540, 720].map(w => `${img(`app-${name}-${lang}-${w}.${ext}`)} ${w}w`).join(', ');
  return `<picture>
            <source type="image/avif" srcset="${set('avif')}" sizes="${sizes}">
            <source type="image/webp" srcset="${set('webp')}" sizes="${sizes}">
            <img src="${img(`app-${name}-${lang}-540.png`)}" srcset="${set('png')}" sizes="${sizes}" width="540" height="860" alt="${escape(alt)}" ${eager ? 'decoding="async" fetchpriority="low"' : 'loading="lazy" decoding="async"'}>
          </picture>`;
}
// Only the hero icon is the LCP element: it gets fetchpriority=high; any other use loads lazily.
function icon(sizes, {hero = false} = {}) {
  const set = ext => `${img(`icon-256.${ext}`)} 256w, ${img(`icon-512.${ext}`)} 512w`;
  return `<picture>
            <source type="image/avif" srcset="${set('avif')}" sizes="${sizes}">
            <source type="image/webp" srcset="${set('webp')}" sizes="${sizes}">
            <img src="${img('icon-512.png')}" srcset="${set('png')}" sizes="${sizes}" width="512" height="512" alt="" ${hero ? 'fetchpriority="high" decoding="async"' : 'loading="lazy" decoding="async"'}>
          </picture>`;
}

// Deterministic waveform: a sum of sines, no randomness, so builds are reproducible.
function waveform() {
  const bars = 72, w = 1200, h = 96, gap = w / bars;
  const rects = Array.from({length: bars}, (_, i) => {
    const env = Math.sin((i / (bars - 1)) * Math.PI);
    const v = 0.18 + 0.82 * Math.abs(Math.sin(i * 0.9) * 0.6 + Math.sin(i * 0.37 + 1) * 0.4) * (0.35 + 0.65 * env);
    const bh = Math.max(6, Math.round(v * h));
    const past = i < bars / 2;
    return `<rect x="${(i * gap + gap * 0.2).toFixed(1)}" y="${((h - bh) / 2).toFixed(1)}" width="${(gap * 0.6).toFixed(1)}" height="${bh}" rx="2" fill="${past ? '#ff5722' : '#3b4a63'}"/>`;
  }).join('');
  return `<svg class="wave" viewBox="0 0 ${w} ${h}" preserveAspectRatio="xMidYMid meet" aria-hidden="true" focusable="false">${rects}</svg>`;
}

const stripEmoji = value => value.replace(/^(?:\p{Extended_Pictographic}\uFE0F?)\s*/u, '');
const saveIcon = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M12 3v12m0 0l-4.5-4.5M12 15l4.5-4.5M4 20h16"/></svg>';
const liveIcon = '<svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true" focusable="false"><circle cx="12" cy="12" r="6" fill="currentColor"/><circle cx="12" cy="12" r="10" fill="none" stroke="currentColor" stroke-width="2"/></svg>';
const tag = text => `<div class="rule"><span class="rule-label">${text}</span></div>`;

const upper = value => value.charAt(0).toLocaleUpperCase() + value.slice(1);
const url = (page, slug) => relative(pagePath(page, slug));
const cta = (t) => `<section class="cta-band">
    <div class="container">
      <div class="panel cta">
        <div>
          <h2>${t.download_title}</h2>
          <p>${t.page_download_desc}</p>
        </div>
        <a href="${PLAY}" target="_blank" rel="noopener noreferrer" class="btn btn-primary">${playIcon}${t.open_play}</a>
      </div>
    </div>
  </section>`;

// Header of every inner page: breadcrumb, mono label, the single h1 and an optional lead.
function pageHead({t, page}, {crumbs, label, title, lead = '', prose = '', aside = ''}) {
  const items = [{name: t.home_label, href: url(page, '')}, ...crumbs];
  return `<header class="page-head">
    <div class="container">
      <nav class="crumbs" aria-label="${escape(t.breadcrumb_label)}"><ol>${items.map((c, i) => i === items.length - 1 ? `<li><span aria-current="page">${c.name}</span></li>` : `<li><a href="${c.href}">${c.name}</a></li>`).join('')}</ol></nav>
      ${aside ? '<div class="head-split"><div class="head-text">' : ''}
      ${tag(label)}
      <h1 class="page-title">${title}</h1>
      ${lead ? `<p class="lead">${lead}</p>` : ''}
      ${prose}
      ${aside ? `</div>
      ${aside}</div>` : ''}
    </div>
  </header>`;
}

// The featured Short: a real privacy-enhanced YouTube player in a reserved 9:16 stage. A tiny synchronous inline script
// right after the slot draws one of the page's Shorts (no cookie, no storage) and creates the single iframe, so only one
// player is ever requested. Muted autoplay and loop, except under prefers-reduced-motion (no autoplay). Without JS a
// <noscript> iframe plays Short 1 (no autoplay), so the slot is never empty.
const PLAYER = 'https://www.youtube-nocookie.com/embed/';
const IFRAME = 'allow="autoplay; encrypted-media; picture-in-picture; fullscreen" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"';
const musicianShorts = ({t}) => SHORTS.map((id, i) => ({id, caption: t.mus_short_captions[i], title: t.mus_play_label.replace('{n}', i + 1).replace('{caption}', t.mus_short_captions[i])}));
const journalistShorts = ({t}) => JOURNALISTS_SHORTS.map(id => ({id, caption: t.jour_short_caption, title: t.jour_short_label}));
function shortSlot(shorts) {
  const {id, caption, title} = shorts[0];
  const data = JSON.stringify(shorts.map(s => ({i: s.id, t: s.title, c: upper(s.caption)}))).replace(/</g, '\\u003c');
  const script = `<script>(function(){var D=${data},d=D[Math.floor(Math.random()*D.length)],s=document.getElementById("short-stage"),f=document.createElement("iframe"),m=window.matchMedia&&window.matchMedia("(prefers-reduced-motion: reduce)").matches;f.className="short-frame";f.setAttribute("width","315");f.setAttribute("height","560");f.setAttribute("title",d.t);f.setAttribute("allow","autoplay; encrypted-media; picture-in-picture; fullscreen");f.setAttribute("allowfullscreen","");f.setAttribute("referrerpolicy","strict-origin-when-cross-origin");f.setAttribute("src","${PLAYER}"+d.i+"?"+(m?"":"autoplay=1&mute=1&")+"playsinline=1&loop=1&playlist="+d.i);s.textContent="";s.appendChild(f);document.getElementById("short-caption").textContent=d.c})();</script>`;
  return `<ul class="shorts" id="shorts-slot"><li class="short">
          <div class="short-stage" id="short-stage"><noscript><iframe class="short-frame" width="315" height="560" title="${escape(title)}" src="${PLAYER}${id}?playsinline=1&amp;loop=1&amp;playlist=${id}" ${IFRAME}></iframe></noscript></div>
          <p class="short-caption" id="short-caption">${escape(upper(caption))}</p>
        </li></ul>${script}`;
}
const shortAside = ({t}, shorts) => `<div class="head-aside" id="shorts">${shortSlot(shorts)}<p class="shorts-note">${t.mus_shorts_intro}</p></div>`;

// What every use-case page says besides its own story: what the app is (with the install link), a few visible questions, and links to the sibling pages.
const appLine = ({t}) => `<p class="note">${t.usecase_app_line} <a class="text-link" href="${PLAY}" target="_blank" rel="noopener noreferrer">${t.usecase_get}</a></p>`;
const useCaseEnd = ({t, page}, slug, faq) => `<section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.usecase_faq_title}</h2>
        <div>
          ${faq.map(f => `<div class="faq-item"><h3>${escape(f.q)}</h3><p>${escape(f.a)}</p></div>`).join('\n          ')}
          <p class="note">${t.usecase_more_title}: ${USE_CASE_PAGES.filter(p => p.slug !== slug).map(p => `<a class="text-link" href="${url(page, p.slug)}">${t.usecases[p.index].title}</a>`).join(' · ')} · <a class="text-link" href="${url(page, 'use-cases')}">${t.usecase_all}</a></p>
        </div>
      </div>
    </div>
  </section>`;

const bodies = {
  'how-it-works': ctx => { const {t} = ctx; return `${pageHead(ctx, {crumbs: [{name: t.nav_overview}], label: t.overview_tag, title: t.overview_title, prose: `<div class="prose"><p>${t.overview_intro}</p><p>${t.overview_detail}</p></div>`})}

  <section id="how-to-use">
    <div class="container">
      ${tag(t.usage_tag)}
      <div class="split">
        <div>
          <h2 class="section-title">${t.usage_title}</h2>
          <p class="section-desc">${t.usage_intro}</p>
        </div>
        <ol class="steps">
          <li>${t.usage_1}</li>
          <li>${t.usage_2}</li>
          <li>${t.usage_3}</li>
          <li>${t.usage_4}</li>
          <li>${t.usage_5}</li>
        </ol>
      </div>
    </div>
  </section>
  ${cta(t)}`; },

  'use-cases': ctx => { const {t, page} = ctx; return `${pageHead(ctx, {crumbs: [{name: t.nav_usecases}], label: t.usecases_tag, title: t.usecases_title, lead: t.usecases_intro})}

  <section>
    <div class="container">
      <ul class="ledger">
        ${t.usecases.map((uc, i) => { const own = USE_CASE_PAGES.find(p => p.index === i); return own
          ? `<li><h2><a class="ledger-link" href="${url(page, own.slug)}">${uc.title}<span aria-hidden="true"> →</span></a></h2><p>${uc.desc}</p></li>`
          : `<li><h2>${uc.title}</h2><p>${uc.desc}</p></li>`; }).join('\n        ')}
      </ul>
      <p class="note">${t.usecases_note}</p>
    </div>
  </section>
  ${cta(t)}`; },

  [MUSICIANS_SLUG]: ctx => { const {t, page} = ctx; return `${pageHead(ctx, {crumbs: [{name: t.nav_usecases, href: url(page, 'use-cases')}, {name: t.usecases[0].title}], label: t.usecases[0].title, title: t.mus_title, lead: t.mus_lead, aside: shortAside(ctx, musicianShorts(ctx)), prose: `${appLine(ctx)}<p class="privacy-line">${t.mus_privacy}</p>`})}

  <section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.mus_idea_title}</h2>
        <div class="prose"><p>${t.mus_idea}</p></div>
      </div>
    </div>
  </section>


  <section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.mus_how_title}</h2>
        <ol class="steps">
          ${t.mus_steps.map(step => `<li>${step}</li>`).join('\n          ')}
        </ol>
      </div>
    </div>
  </section>

  <section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.mus_good_title}</h2>
        <div>
          <ul class="ticks">
            ${t.mus_good.map(item => `<li>${item}</li>`).join('\n            ')}
          </ul>
          <p class="note"><a class="text-link" href="${url(page, 'specs')}">${t.mus_calc_link}</a></p>
        </div>
      </div>
    </div>
  </section>
  ${useCaseEnd(ctx, MUSICIANS_SLUG, t.mus_faq)}
  ${cta(t)}`; },

  [JOURNALISTS_SLUG]: ctx => { const {t, page} = ctx; return `${pageHead(ctx, {crumbs: [{name: t.nav_usecases, href: url(page, 'use-cases')}, {name: t.usecases[1].title}], label: t.usecases[1].title, title: t.jour_title, lead: t.jour_lead, aside: shortAside(ctx, journalistShorts(ctx)), prose: `${appLine(ctx)}<p class="privacy-line">${t.jour_privacy}</p>`})}

  <section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.jour_idea_title}</h2>
        <div class="prose"><p>${t.jour_idea}</p></div>
      </div>
    </div>
  </section>

  <section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.jour_how_title}</h2>
        <ol class="steps">
          ${t.jour_steps.map(step => `<li>${step}</li>`).join('\n          ')}
        </ol>
      </div>
    </div>
  </section>

  <section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.jour_source_title}</h2>
        <div class="prose">${t.jour_source.map(p => `<p>${p}</p>`).join('')}</div>
      </div>
    </div>
  </section>

  <section>
    <div class="container">
      <div class="split">
        <h2 class="section-title">${t.jour_good_title}</h2>
        <div>
          <ul class="ticks">
            ${t.jour_good.map(item => `<li>${item}</li>`).join('\n            ')}
          </ul>
          <p class="note"><a class="text-link" href="${url(page, 'specs')}">${t.mus_calc_link}</a></p>
        </div>
      </div>
    </div>
  </section>
  ${useCaseEnd(ctx, JOURNALISTS_SLUG, t.jour_faq)}
  ${cta(t)}`; },

  'features': ctx => { const {t, page} = ctx; const lang = page.lang.toLowerCase(); const S = (name, alt, options) => shot(lang, name, alt, options); return `${pageHead(ctx, {crumbs: [{name: t.nav_features}], label: t.features_tag, title: t.features_title, lead: t.features_intro})}

  <section>
    <div class="container">
      <div class="feature-lead panel">
        <div class="feature-lead-copy">
          <h2>${t.feature_lookback}</h2>
          <p>${t.feature_lookback_desc}</p>
          ${t.feature_lookback_details ? `<details class="more">
            <summary>${t.feature_lookback_details_summary}</summary>
            <p>${t.feature_lookback_details}</p>
          </details>` : ''}
        </div>
        <div class="phone phone-small">
          ${S('gallery', t.gallery_alt, {sizes: '(max-width: 600px) 200px, 240px'})}
        </div>
      </div>

      <div class="features-grid">
        <article class="feature"><h2>${t.feature_network}</h2><p>${t.feature_network_short ? `<a href="#privacy">${t.feature_network_short}</a>` : t.feature_network_desc}</p></article>
        <article class="feature"><h2>${t.feature_capture}</h2><p>${t.feature_capture_desc}</p></article>
        <article class="feature"><h2>${t.feature_interrupt}</h2><p>${t.feature_interrupt_desc}</p></article>
        <article class="feature"><h2>${t.feature_battery}</h2><p>${t.feature_battery_desc}</p></article>
        <article class="feature"><h2>${t.feature_player}</h2><p>${t.feature_player_desc}</p></article>
      </div>

      <div class="panel design-banner">
        <div>
          <div class="panel-label">${t.design_tag}</div>
          <h2>${t.design_title}</h2>
          <p>${t.design_desc}</p>
        </div>
        <a href="${relative('/design/')}" class="btn btn-primary">${t.design_launch}</a>
      </div>
    </div>
  </section>

  <section id="screenshots">
    <div class="container">
      ${tag(t.visuals_tag)}
      <div class="split">
        <div>
          <h2 class="section-title">${t.visuals_title}</h2>
          <p class="section-desc">${t.visuals_desc}</p>
        </div>
        <div class="shots">
          <div class="phone">${S('dashboard', t.dashboard_alt, {sizes: '(max-width: 600px) 42vw, 260px'})}</div>
          <div class="phone">${S('gallery', t.gallery_alt, {sizes: '(max-width: 600px) 42vw, 260px'})}</div>
        </div>
      </div>
    </div>
  </section>

  <section id="privacy">
    <div class="container">
      <div class="panel privacy-banner">
        <div class="privacy-icon">${shield}</div>
        <div>
          <h2>${t.privacy_title}</h2>
          <p>${t.privacy_desc}</p>
        </div>
      </div>
    </div>
  </section>
  ${cta(t)}`; },

  'specs': ctx => { const {t} = ctx; return `${pageHead(ctx, {crumbs: [{name: t.nav_specs}], label: t.memory_tag, title: t.memory_title, lead: t.memory_desc})}

  <section id="calculator">
    <div class="container">
      <div class="calc-card panel">
        <div>
          <div class="calc-control">
            <div class="calc-label">
              <span>${t.retention_label}</span>
              <span id="calc-min-val" class="calc-value">${t.minutes_initial}</span>
            </div>
            <input type="range" min="5" max="120" value="30" step="5" class="calc-slider" id="calc-slider" oninput="updateMemoryCalc()" aria-label="${escape(t.retention_aria)}">
          </div>

          <div class="calc-control">
            <div class="calc-label">
              <span id="calc-quality-label">${t.quality_label}</span>
              <span id="calc-format-label">${t.format_initial}</span>
            </div>
            <select id="calc-rate-select" aria-labelledby="calc-quality-label" onchange="updateMemoryCalc()">
              <option value="16000:1" selected>${t.preset_voice}</option>
              <option value="32000:1">${t.preset_balanced}</option>
              <option value="44100:2">${t.preset_fidelity}</option>
            </select>
          </div>

          <p class="fine">${t.preset_note}</p>
          <p class="fine">${t.slider_note}</p>
        </div>

        <div class="calc-result-box">
          <div class="calc-result-sub calc-result-label">${t.ram_label}</div>
          <div class="calc-result-num" id="calc-ram-mb">54.9 ${t.mb}</div>
          <div class="calc-result-sub" id="calc-stats-detail">${t.throughput_initial}</div>
          <div class="calc-saved">
            <p class="calc-saved-label">${escape(t.saved_file_label)}</p>
            <p class="calc-saved-sizes" id="calc-saved-file" aria-live="polite"></p>
            <p class="calc-saved-note">${escape(t.opus_availability_note)}</p>
          </div>
        </div>
      </div>
    </div>
  </section>
  ${cta(t)}`; },

  'pro': ctx => { const {t} = ctx; const list = items => `<ul class="ticks">${items.map(item => `<li>${item}</li>`).join('')}</ul>`; return `${pageHead(ctx, {crumbs: [{name: t.nav_pro}], label: t.nav_pro, title: t.pro_title, lead: t.pro_intro})}

  <section>
    <div class="container">
      <div class="plans">
        <div class="panel plan">
          <h2>${t.pro_free_title}</h2>
          ${list(t.pro_free)}
        </div>
        <div class="panel plan plan-pro">
          <h2>${t.pro_unlock_title}</h2>
          ${list(t.pro_unlock)}
        </div>
      </div>
      <p class="note">${t.pro_note}</p>

      <div class="panel design-banner">
        <div>
          <h2>${t.pro_early_title}</h2>
          <p>${t.pro_early}</p>
        </div>
        <a href="${PLAY}" target="_blank" rel="noopener noreferrer" class="btn btn-primary">${playIcon}${t.open_play}</a>
      </div>
    </div>
  </section>`; },

  'faq': ctx => { const {t} = ctx; return `${pageHead(ctx, {crumbs: [{name: t.nav_faq}], label: t.faq_tag, title: t.faq_title})}

  <section id="faq">
    <div class="container">
      <div class="faq-list">
        ${t.faq.map(faq => `
        <div class="faq-item">
          <h2>${escape(faq.q)}</h2>
          <p>${escape(faq.a)}</p>
        </div>
        `).join('')}
      </div>
      ${(ctx.page.lang === 'en' || ctx.page.lang === 'pt-BR') ? `<p class="note"><a class="text-link" href="${url(ctx.page, 'comparison')}">${ctx.page.lang === 'en' ? 'Compare retroactive Android recorders' : 'Compare gravadores retroativos no Android'}</a></p>` : ''}
    </div>
  </section>
  ${cta(t)}`; },

  'download': ctx => { const {t} = ctx; return `${pageHead(ctx, {crumbs: [{name: t.nav_download}], label: t.download_tag, title: t.download_title, lead: t.page_download_desc})}

  <section>
    <div class="container">
      <div class="download panel">
        <div class="download-icon">${icon('120px')}</div>
        <div>
          <p>${t.download_intro}</p>
          <h2>${t.install_title}</h2>
          <p>${t.install_desc}</p>
          <a href="${PLAY}" target="_blank" rel="noopener noreferrer" class="btn btn-primary">${playIcon}${t.open_play}</a>
        </div>
      </div>
    </div>
  </section>`; }
};

export function pageBody(slug, context) {
  return bodies[slug](context);
}

// The home is a summary: the former sections become one card each, linking to their own page. Each card keeps the
// old section id, so links such as "/#faq" still land on the matching card when the anchor script is not run.
export function homeBody({t, page}) {
  const lang = page.lang.toLowerCase();
  const S = (name, alt, options) => shot(lang, name, alt, options);
  return `  <header class="hero">
    <i class="reg reg-tl" aria-hidden="true"></i><i class="reg reg-tr" aria-hidden="true"></i>
    <div class="container hero-grid">
      <div class="hero-copy">
        <div class="badge-pill"><span class="dot" aria-hidden="true"></span>${t.badge}</div>
        <h1>${t.hero_title}</h1>
        ${t.slogan ? `<p class="slogan">${t.slogan}</p>` : ''}
        <p class="lead">${t.hero_lead}</p>

        <div class="hero-actions">
          <a href="${PLAY}" target="_blank" rel="noopener noreferrer" class="btn btn-primary">${playIcon}${t.get_play}</a>
          <a href="${relative('/design/')}" class="btn btn-secondary">${t.design_model}</a>
        </div>

        <ul class="hero-badges">
          <li>${check}Android 10+ (API 29+)</li>
          <li>${check}Material 3</li>
          <li>${check}100% Kotlin &amp; Compose</li>
          <li>${check}${t.open_source_badge}</li>
        </ul>
      </div>

      <div class="stage">
        <div class="stage-icon">
          ${icon('(max-width: 600px) 200px, 340px', {hero: true})}
        </div>
        <div class="phone">
          ${S('dashboard', t.dashboard_alt, {sizes: '(max-width: 600px) 220px, 300px', eager: true})}
        </div>
      </div>
    </div>
  </header>

  <!-- Live interactive simulator, recomposed as an instrument strip -->
  <section class="band" aria-label="${escape(t.buffer_status)}">
    <div class="container">
      ${waveform()}
      <div class="instrument">
        <div class="panel gauge">
          <div class="gauge-state">${t.engine_active}</div>
          <div class="gauge-title">${t.buffer_status}</div>
          <div class="vu-meter-header"><span>${t.mic_input}</span><span id="vu-db-text">-22 dB</span></div>
          <div class="vu-meter-bars" id="vu-meter-container"></div>
        </div>
        <div class="panel gauge">
          <div class="buffer-label-row"><span>${t.buffer_retention}</span></div>
          <div id="buffer-stat-text" class="buffer-readout"><span class="nb">29:51 / 30:00</span> <span class="nb">(54.9&nbsp;${t.mb})</span></div>
          <div class="buffer-track"><div class="buffer-progress"></div></div>
        </div>
        <div class="demo-actions">
          <button type="button" class="phone-btn-save" onclick="triggerSimulatedSave()">${saveIcon}${stripEmoji(t.demo_save)}</button>
          <button type="button" class="phone-btn-live">${liveIcon}${stripEmoji(t.demo_live)}</button>
        </div>
      </div>
    </div>
  </section>

  <section id="explore">
    <div class="container">
      ${tag(t.home_pages_tag)}
      <h2 class="section-title">${t.home_pages_title}</h2>
      <ul class="cards">
        ${PAGES.filter(p => p.slug !== 'download').map(p => `<li class="card" id="${p.id}">
          ${(p.extraIds ?? []).map(id => `<span id="${id}"></span>`).join('')}<p class="card-tag">${t[p.tag]}</p>
          <h3><a class="card-link" href="${url(page, p.slug)}">${t[p.cardTitle ?? p.title]}</a></h3>
          <p>${t[p.cardDesc ?? p.desc]}</p>
        </li>`).join('\n        ')}
      </ul>
    </div>
  </section>

  <section id="download">
    <div class="container">
      <div class="download panel">
        <div class="download-icon">${icon('120px')}</div>
        <div>
          <h2 class="section-title">${t.download_title}</h2>
          <p class="section-desc">${t.download_intro}</p>
          <div class="hero-actions">
            <a href="${PLAY}" target="_blank" rel="noopener noreferrer" class="btn btn-primary">${playIcon}${t.open_play}</a>
            <a href="${url(page, 'download')}" class="btn btn-secondary">${t.nav_download}</a>
          </div>
        </div>
      </div>
    </div>
  </section>

  <!-- Footer -->
`;
}
