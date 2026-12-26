// The multi-page map of the hotsite (#528). Slugs stay English in every locale; non-English locales add their prefix.
// `id` is the section id the page's content had on the former one-page home: the home card keeps it, so old
// `/#faq`-style links from other pages still find their target. `tag` is the nav label key, `title` the section
// name key used as the page title, `extraIds` are old sub-section ids that also land on this card when the anchor script does not run; `desc` the short summary used on the home card and in the meta description.
export const PAGES = [
  {slug: 'how-it-works', id: 'what-is', tag: 'nav_overview', title: 'overview_title', desc: 'page_how_desc', extraIds: ['how-to-use']},
  {slug: 'use-cases', id: 'use-cases', tag: 'nav_usecases', title: 'usecases_title', desc: 'page_usecases_desc'},
  {slug: 'features', id: 'features', tag: 'nav_features', title: 'features_title', desc: 'page_features_desc', extraIds: ['screenshots', 'privacy']},
  {slug: 'specs', id: 'specs', tag: 'nav_specs', title: 'memory_title', desc: 'page_specs_desc', cardTitle: 'home_specs_title', cardDesc: 'home_specs_desc'},
  {slug: 'pro', id: 'pricing', tag: 'nav_pro', title: 'pro_title', desc: 'page_pro_desc'},
  {slug: 'faq', id: 'faq', tag: 'nav_faq', title: 'faq_title', desc: 'page_faq_desc'},
  {slug: 'download', id: 'download', tag: 'nav_download', title: 'download_title', desc: 'page_download_desc'}
];
export const MUSICIANS_SLUG = 'use-cases/musicians';
export const JOURNALISTS_SLUG = 'use-cases/journalists';
// Use cases that have their own page. `index` is the position in the `usecases` list, `title` and `desc` the copy keys
// of the page title and meta description. A case missing here stays a plain card on /use-cases/ (#530-#533).
export const USE_CASE_PAGES = [
  {slug: MUSICIANS_SLUG, index: 0, title: 'page_musicians_title', desc: 'page_musicians_desc'},
  {slug: JOURNALISTS_SLUG, index: 1, title: 'page_journalists_title', desc: 'page_journalists_desc'}
];
// The three Shorts shown on the musicians page, in order.
export const SHORTS = ['LyyYbeI01yU', '2JM_S5PlY8k', 'ypFO01qHvQ8'];
// The Shorts the journalists page draws from. The first is the one shown without JS.
export const JOURNALISTS_SHORTS = ['PHiiprfjoZg', 'vUEhqYSKt7k'];
// '' is the home. Order is the sitemap order.
export const SLUGS = ['', ...PAGES.map(p => p.slug), ...USE_CASE_PAGES.map(p => p.slug)];
export const pagePath = (locale, slug) => locale.path + (slug ? `${slug}/` : '');
// Old one-page anchors -> destination relative to the locale home (#528).
export const FRAGMENTS = {
  'what-is': 'how-it-works/',
  'how-to-use': 'how-it-works/#how-to-use',
  'use-cases': 'use-cases/',
  'features': 'features/',
  'screenshots': 'features/#screenshots',
  'privacy': 'features/#privacy',
  'specs': 'specs/',
  'pricing': 'pro/',
  'download': 'download/',
  'faq': 'faq/'
};
