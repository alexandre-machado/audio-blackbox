const base = '/audio-blackbox';
const newHost = 'audioblackbox.machado.cc';
const oldHost = 'alexandre.machado.cc';

async function route(request, env) {
  const url = new URL(request.url);
  const atRoot = url.hostname === newHost;
  const base = atRoot ? '' : '/audio-blackbox';
  const legalPages = ['privacy-policy', 'terms'].map(slug => `${base}/release/${slug}`);
  if (atRoot && (url.pathname === '/audio-blackbox' || url.pathname.startsWith('/audio-blackbox/'))) {
    const path = url.pathname.slice('/audio-blackbox'.length) || '/';
    return new Response(null, { status: 301, headers: { Location: path.replace(/^\/+/, '/') + url.search } });
  }
  // The zone route also matches /audio-blackbox-other. Leave the user site alone.
  if (url.pathname !== base && !url.pathname.startsWith(`${base}/`)) {
    return url.hostname === oldHost ? fetch(request) : new Response('404', { status: 404 });
  }
  const redirect = (pathname) => {
    const target = new URL(url);
    target.protocol = 'https:';
    target.pathname = pathname;
    if (atRoot) return new Response(null, { status: 301, headers: { Location: target.pathname.replace(/^\/+/, '/') + target.search } });
    return Response.redirect(target.toString(), 301);
  };
  let path = url.pathname;
  if (path === base) path += '/';
  if (path.endsWith('/index.html')) path = path.slice(0, -10);
  for (const legalPage of legalPages) {
    if (path === `${legalPage}/` || path === `${legalPage}.html`) path = legalPage;
  }
  if (url.protocol === 'http:' || path !== url.pathname) return redirect(path);

  const asset = async (pathname) => {
    const target = new URL(url);
    target.pathname = atRoot ? `/audio-blackbox${pathname}` : pathname;
    return env.ASSETS.fetch(new Request(target, request));
  };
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
      headers.set('X-Robots-Tag', 'noindex');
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
