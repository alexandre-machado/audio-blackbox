// Landing body for all six locales (2026-11 redesign). Approved copy stays in docs/_data/landing/<locale>.yml;
// optional keys (slogan, feature_lookback_details*, feature_network_short) render only when a locale defines them.
import {escape, relative} from '../lib.mjs';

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

  <section id="what-is">
    <div class="container">
      ${tag(t.overview_tag)}
      <div class="split">
        <h2 class="section-title">${t.overview_title}</h2>
        <div class="prose">
          <p>${t.overview_intro}</p>
          <p>${t.overview_detail}</p>
          ${t.overview_privacy ? `<p>${t.overview_privacy}</p>` : ''}
        </div>
      </div>
    </div>
  </section>

  <section id="use-cases">
    <div class="container">
      ${tag(t.usecases_tag)}
      <div class="split">
        <div>
          <h2 class="section-title">${t.usecases_title}</h2>
          <p class="section-desc">${t.usecases_intro}</p>
        </div>
        <ul class="ledger">
          ${t.usecases.map(uc => `<li><h3>${uc.title}</h3><p>${uc.desc}</p></li>`).join('\n          ')}
        </ul>
      </div>
      <p class="note">${t.usecases_note}</p>
    </div>
  </section>

  <section id="features">
    <div class="container">
      ${tag(t.features_tag)}
      <div class="section-header">
        <h2 class="section-title">${t.features_title}</h2>
        <p class="section-desc">${t.features_intro}</p>
      </div>

      <div class="feature-lead panel">
        <div class="feature-lead-copy">
          <h3>${t.feature_lookback}</h3>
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
        <article class="feature"><h3>${t.feature_network}</h3><p>${t.feature_network_short ? `<a href="#privacy">${t.feature_network_short}</a>` : t.feature_network_desc}</p></article>
        <article class="feature"><h3>${t.feature_capture}</h3><p>${t.feature_capture_desc}</p></article>
        <article class="feature"><h3>${t.feature_interrupt}</h3><p>${t.feature_interrupt_desc}</p></article>
        <article class="feature"><h3>${t.feature_battery}</h3><p>${t.feature_battery_desc}</p></article>
        <article class="feature"><h3>${t.feature_player}</h3><p>${t.feature_player_desc}</p></article>
      </div>

      <div class="panel design-banner">
        <div>
          <div class="panel-label">${t.design_tag}</div>
          <h3>${t.design_title}</h3>
          <p>${t.design_desc}</p>
        </div>
        <a href="${relative('/design/')}" class="btn btn-primary">${t.design_launch}</a>
      </div>
    </div>
  </section>

  <section id="specs">
    <div class="container">
      ${tag(t.memory_tag)}
      <div class="section-header">
        <h2 class="section-title">${t.memory_title}</h2>
        <p class="section-desc">${t.memory_desc}</p>
      </div>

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
          <h3>${t.privacy_title}</h3>
          <p>${t.privacy_desc}</p>
        </div>
      </div>
    </div>
  </section>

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

  <section id="download">
    <div class="container">
      ${tag(t.download_tag)}
      <div class="download panel">
        <div class="download-icon">${icon('120px')}</div>
        <div>
          <h2 class="section-title">${t.download_title}</h2>
          <p class="section-desc">${t.download_intro}</p>
          <h3>${t.install_title}</h3>
          <p>${t.install_desc}</p>
          <a href="${PLAY}" target="_blank" rel="noopener noreferrer" class="btn btn-primary">${playIcon}${t.open_play}</a>
        </div>
      </div>
    </div>
  </section>

  <section id="faq">
    <div class="container">
      ${tag(t.faq_tag)}
      <h2 class="section-title">${t.faq_title}</h2>
      <div class="faq-list">
        ${t.faq.map(faq => `
        <div class="faq-item">
          <h3>${escape(faq.q)}</h3>
          <p>${escape(faq.a)}</p>
        </div>
        `).join('')}
      </div>
    </div>
  </section>

  <!-- Footer -->
`;
}
