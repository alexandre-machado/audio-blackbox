const base = '/audio-blackbox';
const newHost = 'audioblackbox.machado.cc';
const oldHost = 'alexandre.machado.cc';

async function route(request, env) {
  const url = new URL(request.url);
  const atRoot = url.hostname === newHost;
  const isOld = url.hostname === oldHost;
  const prefixed = url.pathname === base || url.pathname.startsWith(`${base}/`);
  // The broad zone route must not capture the personal site or lookalike prefixes.
  if (!atRoot && !prefixed) return isOld ? fetch(request) : new Response('404', { status: 404 });
  const servingBase = atRoot || isOld ? '' : base;
  const legalPages = ['privacy-policy', 'terms'].map(slug => `${servingBase}/release/${slug}`);
  const redirect = pathname => {
    const host = atRoot || isOld ? newHost : url.hostname;
    return Response.redirect(`https://${host}${pathname.replace(/^\/+/, '/')}${url.search}`, 301);
  };
  const asset = async pathname => {
    const target = new URL(url);
    target.pathname = atRoot || isOld ? `${base}${pathname}` : pathname;
    return env.ASSETS.fetch(new Request(target, request));
  };
  let path = (atRoot || isOld) && prefixed ? url.pathname.slice(base.length) || '/' : url.pathname;
  if (atRoot || isOld) {
    path = path.replace(/^\/+/, '/');
    // Collapse repeated legacy prefixes before redirecting, so even a copied
    // prefixed link cannot introduce a second migration hop on the new host.
    while (path === base || path.startsWith(`${base}/`)) {
      path = (path.slice(base.length) || '/').replace(/^\/+/, '/');
    }
  }
  if (path === servingBase) path += '/';
  if (path.endsWith('/index.html')) path = path.slice(0, -10);
  if (path === `${servingBase}/design/model.html`) path = `${servingBase}/design/`;
  for (const legalPage of legalPages) {
    if (path === `${legalPage}/` || path === `${legalPage}.html`) path = legalPage;
  }
  // Resolve aliases before emitting the migration/HTTPS redirect: one hop even
  // for slashless locales, document aliases and installed-app legal links.
  if (!legalPages.includes(path) && !path.endsWith('/') && !path.split('/').pop().includes('.') && (await asset(path)).status === 404) {
    if ((await asset(`${path}.html`)).status === 200) path += '.html';
    else if ((await asset(`${path}/index.html`)).status === 200) path += '/';
  } else if (path.endsWith('/') && path !== '/') {
    const stem = path.slice(0, -1);
    if ((await asset(`${stem}.html`)).status === 200) path = `${stem}.html`;
  }
  if (isOld || url.protocol === 'http:' || path !== url.pathname) return redirect(path);

  let response = await asset(legalPages.includes(path) ? `${path}.html` :
    path.endsWith('/') ? `${path}index.html` : path);
  if (response.status === 404) {
    const stem = path.replace(/\/$/, '');
    if (!stem.split('/').pop().includes('.')) {
      const document = await asset(`${stem}.html`);
      if (document.status === 200) return redirect(`${stem}.html`);
      if (!path.endsWith('/')) {
        const directory = await asset(`${path}/index.html`);
        if (directory.status === 200) return redirect(`${path}/`);
      }
    }
  }
  if (response.status === 307 && response.headers.has('Location')) {
    const headers = new Headers(response.headers);
    headers.set('Location', new URL(headers.get('Location'), url).toString());
    return new Response(null, { status: 301, headers });
  }
  return response;
}

export default {
  async fetch(request, env) {
    const response = await route(request, env);
    const headers = new Headers(response.headers);
    const url = new URL(request.url);
    if (url.hostname === newHost) {
      // Asset redirects may expose the staged prefix; never send visitors off-host.
      if (response.status >= 300 && response.status < 400 && headers.has('Location')) {
        const target = new URL(headers.get('Location'), url);
        const path = target.pathname.replace(/^\/audio-blackbox(?=\/|$)/, '') || '/';
        headers.set('Location', `https://${newHost}` + path.replace(/^\/+/, '/') + target.search + target.hash);
      }
    }
    headers.set('X-Content-Type-Options', 'nosniff');
    headers.set('Referrer-Policy', 'strict-origin-when-cross-origin');
    headers.set('X-Frame-Options', 'DENY');
    headers.set('Content-Security-Policy', "frame-ancestors 'none'");
    const path = new URL(request.url).pathname;
    if ((url.hostname === newHost || path.startsWith(`${base}/`)) && response.status === 200) {
      if (/\.(png|webp|jpg|svg|ico)$/.test(path)) headers.set('Cache-Control', 'public, max-age=86400');
      if (/\.woff2?$/.test(path)) headers.set('Cache-Control', 'public, max-age=604800');
      if (/\/(llms[^/]*|6e548543f5dfe595b4046686467f6f97)\.txt$/.test(path)) {
        headers.set('Content-Type', 'text/plain; charset=utf-8');
      }
    }
    return new Response(response.body, { status: response.status, statusText: response.statusText, headers });
  },
};
