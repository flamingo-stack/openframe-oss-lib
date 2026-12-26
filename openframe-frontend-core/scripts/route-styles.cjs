/**
 * Per-route stylesheets for a Next.js App Router app styled with Tailwind: each page carries only the rules
 * for the classes it renders, and the app's complete sheet follows after paint.
 *
 *   next-styles build [--budget 15360] [--full-config tailwind.full.config.ts] [-- <next build args>]
 *
 * WHY. A page cannot paint before its stylesheet, so the sheet is written into the HTML (`withInlineStyles`),
 * and then every page pays for every rule of the app: on flamingo 287 KB raw (29 KB brotli) in every
 * document, of which the home page uses a fifth. Cutting the sheet by what each route IMPORTS saved 10%
 * (a site's layout reaches most of the design system); only what a page RENDERS gets a page to half.
 * Measured on flamingo (CU-17tkuw61z4z): 11.4 to 12.6 KB brotli for the classes in each page's HTML.
 *
 * HOW. Three parts, one build:
 *   1. `next build` runs with `NEXT_STYLES=routes`: the root sheet the app imports is built with no utilities
 *      (`withRouteStylesTailwind`, so it holds the tokens, preflight and the app's own rules), and the root
 *      layout's `RouteStyles` (`<package>/route-styles`) writes a placeholder where the route's rules go.
 *   2. This step reads every page the build prerendered, takes the classes of its HTML (never its scripts: the
 *      page's data names classes a later state renders, which the complete sheet covers), and builds one sheet
 *      per route with the app's own Tailwind config, PostCSS plugins and stylesheet. It writes them where the
 *      server reads them (`.next-styles/`, traced into the server bundle) and fills each prerendered page's
 *      placeholder. A page rendered later (on its first request, or again after `revalidate`) reads its route's
 *      sheet when it renders. It runs inside `next build`, as a build adapter (`./route-styles-adapter.cjs`), once
 *      every page is prerendered and before anything is packaged: on Vercel, whose own adapter packages the build
 *      when `next build` ends, a step run after it reached no deployment.
 *   3. The complete sheet, built the same way from the full config, is a static file the page loads after its
 *      first paint, for what the page renders later (a menu opened, a panel loaded, a page navigated to).
 *
 * ORDER. Tailwind v3 writes its rules in its own order whatever the content, so a route's sheet is the complete
 * sheet with rules left out and the rules it keeps in the same order. The complete sheet is inserted last, so
 * once it lands every rule's last copy is in it and the cascade is the complete sheet's. Before it lands, a
 * page's own classes are all in its own sheet, in that order.
 *
 * A route with no prerendered page (one rendered per request) has no sample: its pages carry the complete
 * sheet as before, and this step names them. Build a page of such a route ahead to give it its own sheet.
 */
const { spawn } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const { tmpdir } = require('node:os');
const { dirname, extname, join, relative, resolve } = require('node:path');
const { brotliCompressSync, constants } = require('node:zlib');

const { fullSheetUrl } = require('./next-styles.cjs');
const {
  STYLES_DIR,
  BUILD_INFO,
  MANIFEST,
  PLACEHOLDER,
  COMPLETE_PLACEHOLDER,
  COMPLETE_SOURCE,
  FULL_ALIAS,
} = require('./route-styles-markers.cjs');
/** The mark the package's stylesheet carries before `@tailwind components`: the utilities start there. */
const UTILITIES_MARK = '/*! next-styles:utilities */';
/**
 * The mark the package's stylesheet opens with: the base starts there. A page whose HTML carries it twice got the base
 * from Next as well as from `RouteStyles` (an app that opted in, `./next-styles-postcss.cjs`, whose root sheet Next
 * still compiled).
 */
const BASE_MARK = '/*! next-styles:base */';
const { PLUGIN_NAME: BASE_PLUGIN } = require('./next-styles-postcss.cjs');
const DEFAULT_BUDGET = 15 * 1024;

const kb = bytes => `${(bytes / 1024).toFixed(1)} KB`;
const brotli = css =>
  brotliCompressSync(Buffer.from(css), { params: { [constants.BROTLI_PARAM_QUALITY]: constants.BROTLI_MAX_QUALITY } })
    .length;
const hash = text => crypto.createHash('sha256').update(text).digest('hex').slice(0, 16);

/** `text` with the HTML entities a class attribute can carry decoded (`[&_svg]:w-4` is written `[&amp;_svg]`). */
function decodeEntities(text) {
  return text.replace(/&(#x[0-9a-f]+|#\d+|amp|quot|apos|lt|gt);/gi, (entity, code) => {
    const name = code.toLowerCase();
    if (name === 'amp') return '&';
    if (name === 'quot') return '"';
    if (name === 'apos') return "'";
    if (name === 'lt') return '<';
    if (name === 'gt') return '>';
    const point = name.startsWith('#x') ? parseInt(name.slice(2), 16) : parseInt(name.slice(1), 10);
    return Number.isFinite(point) ? String.fromCodePoint(point) : entity;
  });
}

/**
 * The class names a page's HTML renders: every `class` attribute outside `<script>`, `<style>` and comments.
 * The page's data (the RSC payload, in scripts) is left out on purpose: what it names beyond the HTML renders
 * after the page is interactive, when the complete sheet is there.
 */
function renderedClasses(html) {
  const markup = html
    .replace(/<script\b[\s\S]*?<\/script>/gi, '')
    .replace(/<style\b[\s\S]*?<\/style>/gi, '')
    .replace(/<!--[\s\S]*?-->/g, '');
  const classes = new Set();
  for (const match of markup.matchAll(/\sclass\s*=\s*(?:"([^"]*)"|'([^']*)')/gi)) {
    for (const name of decodeEntities(match[1] ?? match[2] ?? '').split(/\s+/)) if (name) classes.add(name);
  }
  return classes;
}

/** The stylesheet at `file` with its own `@config` dropped and each `@import` an absolute path (`next-styles`). */
function readInput(file, root) {
  const { resolveImports } = require('./next-styles.cjs');
  return resolveImports(file, root).replace(/^\s*@config\s+(['"])[^'"]+\1\s*;\s*$/gm, '');
}

/** A PostCSS plugin's name, whether the config handed over the plugin or its factory. */
const pluginName = plugin => plugin.postcssPlugin ?? plugin().postcssPlugin;

/** The app's PostCSS plugins (`postcss.config.*`), as its production build loads them. */
async function appPostcssPlugins(root) {
  const loadPostcssConfig = require(require.resolve('postcss-load-config', { paths: [root, __dirname] }));
  return (await loadPostcssConfig({ env: 'production' }, root)).plugins;
}

/**
 * Whether the app hands its base to `RouteStyles` (`./next-styles-postcss.cjs` in its PostCSS config): the route step
 * then builds the base and writes it into every page once.
 */
async function appOwnsBase(root) {
  return (await appPostcssPlugins(root)).some(plugin => pluginName(plugin) === BASE_PLUGIN);
}

/**
 * The app's PostCSS plugins, its own Tailwind replaced by one built with `tailwindConfig` (an object), and the base
 * plugin left out: the route step builds the whole sheet, the base included.
 */
async function postcssPlugins(root, tailwindConfig) {
  const tailwindcss = require(require.resolve('tailwindcss', { paths: [root, __dirname] }));
  const postcssImport = require(require.resolve('postcss-import', { paths: [root, require.resolve('tailwindcss')] }));
  const own = (await appPostcssPlugins(root)).filter(
    plugin => !['tailwindcss', BASE_PLUGIN].includes(pluginName(plugin)),
  );
  return [postcssImport(), tailwindcss(tailwindConfig), ...own];
}

/**
 * A PostCSS plugin that copies every file a `url()` names relative to its own stylesheet (a font, an image) into
 * `dir` under a name made of its content, and points the `url()` at `url/<name>`. A bundler does this for the sheet
 * it compiles; the base the route step builds is written into the page as text, so it does it itself.
 */
function copyAssets({ dir, url }) {
  return {
    postcssPlugin: 'next-styles-assets',
    Declaration(decl) {
      const from = decl.source?.input?.file;
      if (!from || !decl.value.includes('url(')) return;
      const value = decl.value.replace(/url\(\s*(['"]?)([^'")]+)\1\s*\)/g, (whole, _quote, ref) => {
        if (/^(?:data:|[a-z][a-z0-9+.-]*:|\/|#)/i.test(ref)) return whole;
        const [path, suffix = ''] = ref.split(/(?=[?#])/);
        const file = resolve(dirname(from), path);
        if (!fs.existsSync(file)) return whole;
        const bytes = fs.readFileSync(file);
        const name = `${crypto.createHash('sha256').update(bytes).digest('hex').slice(0, 16)}${extname(file)}`;
        fs.mkdirSync(dir, { recursive: true });
        fs.writeFileSync(join(dir, name), bytes);
        return `url(${url}/${name}${suffix})`;
      });
      // A copy with the new value: the visitor sees it again, and finds nothing left to move.
      if (value !== decl.value) decl.replaceWith(decl.clone({ value }));
    },
  };
}

/** The minifier the Tailwind CLI's `--minify` runs, so a measured sheet is measured as the budget gate measures. */
function minifier(root) {
  const deps = require(require.resolve('tailwindcss/lib/cli/build/deps.js', { paths: [root, __dirname] }));
  return deps.loadCssNano();
}

/**
 * The app's stylesheet compiler: `compile(content, extra)` is `input` built with `config` (its theme and plugins) and
 * `content` in place of its own (`null` for the config's own), `extra` PostCSS plugins run before the minifier,
 * minified, whole; `at` is where its utilities start.
 */
async function stylesheetCompiler({ root, input, config }) {
  const postcss = require(require.resolve('postcss', { paths: [root, __dirname] }));
  const loadConfig = require(require.resolve('tailwindcss/loadConfig', { paths: [root, __dirname] }));
  const source = readInput(resolve(root, input), root);
  const { APP_TAILWIND_CONFIG } = require('./style-sources.cjs');
  const loaded = loadConfig(resolve(root, config));
  const appConfig = loaded[APP_TAILWIND_CONFIG] ?? loaded;
  // The app's config without its `content`, which is a getter that walks the app's imports: a spread would read it.
  const settings = Object.fromEntries(
    Object.keys(appConfig)
      .filter(key => key !== 'content')
      .map(key => [key, appConfig[key]]),
  );
  const minify = minifier(root);
  const from = resolve(root, input);
  return async (content, extra = []) => {
    const tailwindConfig =
      content === null ? appConfig : { ...settings, content: [{ raw: content, extension: 'html' }], safelist: [] };
    const plugins = [...(await postcssPlugins(root, tailwindConfig)), ...extra, minify];
    const { css } = await postcss(plugins).process(source, { from });
    const at = css.indexOf(UTILITIES_MARK);
    if (at < 0) {
      throw new Error(
        `next-styles: ${input} has no "${UTILITIES_MARK}" mark: the design-system stylesheet it imports predates per-route sheets`,
      );
    }
    return { css, at };
  };
}

/**
 * A stylesheet builder for the app: `build(content)` is `input` built with `config` and `content` in place of its
 * own, minified, cut at the utilities mark. `content` is `null` for the config's own.
 */
async function stylesheetBuilder({ root, input, config }) {
  const compile = await stylesheetCompiler({ root, input, config });
  return async content => {
    const { css, at } = await compile(content);
    return css.slice(at + UTILITIES_MARK.length);
  };
}

/**
 * The app's base: its stylesheet before the utilities mark (fonts, design tokens, preflight, the design system's own
 * rules), the same for every route, with the files its `url()`s name copied into `assets.dir` and addressed under
 * `assets.url` (`copyAssets`).
 *
 * Built from NO content: Tailwind writes the base whatever classes the app names, and the utilities, the only part the
 * content decides, are cut off here. Built from the app's own content it walked every route's imports and wrote every
 * utility only to drop them: 29 s against 4 s on the hub, twice in each build, for the same bytes.
 */
async function buildBase({ root, input, config, assets }) {
  const { css, at } = await (await stylesheetCompiler({ root, input, config }))('', [copyAssets(assets)]);
  return css.slice(0, at);
}

/**
 * The name of a build's styles (`NEXT_STYLES_BUILD_ID`, the complete sheet's address): the content of the complete
 * sheet. That sheet starts with the app's base when the app hands it to `RouteStyles` (`appOwnsBase`), so the base
 * names the build too, the files its `url()`s copy included (their names are their content): a change to the base
 * alone publishes a new address, never new bytes at the old one. An app that keeps its base in Next's own stylesheet
 * is named by its utilities, as before: Next names that stylesheet by its content itself.
 */
async function styleBuildId({ root, input, config, full }) {
  if (!(await appOwnsBase(root))) return hash(full);
  const dir = fs.mkdtempSync(join(tmpdir(), 'next-styles-base-'));
  try {
    return hash((await buildBase({ root, input, config, assets: { dir, url: '' } })) + full);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

/** Every file under `dir` whose name ends with `suffix`. */
function filesUnder(dir, suffix, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) filesUnder(path, suffix, out);
    else if (entry.name.endsWith(suffix)) out.push(path);
  }
  return out;
}

/**
 * Where the build keeps its manifests (`build`) and where its pages and static files go (`site`). A server build keeps
 * both in `distDir`. A static export writes the site apart from the build: into a custom `distDir`, the build itself
 * staying in `.next`, and into `out` under the default `distDir` (Next's `getBuildDistDir` and `hasCustomExportOutput`,
 * next/dist/export/utils). Read as one folder, the export's manifests were missing, so no exported page but the home
 * page found its route and the rest kept their placeholders (the OpenFrame desktop app, 2026-11-20).
 */
function buildDirs(root, info) {
  const distDir = info.distDir || '.next';
  if (info.output !== 'export') return { build: resolve(root, distDir), site: resolve(root, distDir) };
  const custom = distDir !== '.next';
  return { build: resolve(root, '.next'), site: resolve(root, custom ? distDir : 'out') };
}

/**
 * Where a server build keeps the prerendered pages of its DYNAMIC routes: Next 16.3 writes `/blog/x` (a page
 * `generateStaticParams` built ahead) to `<distDir>/server/route-cache/APP_PAGE/<hash>/$/blog/x.html`, never under
 * `server/app`. Missed, every such page kept the unfilled placeholder (no route rules in its HTML) and a route
 * without a sampled page, so a re-render inlined the complete sheet: 268 KB before a blog post's H1.
 */
function routeCacheBases(build) {
  const pagesDir = join(build, 'server', 'route-cache', 'APP_PAGE');
  if (!fs.existsSync(pagesDir)) return [];
  return fs
    .readdirSync(pagesDir, { withFileTypes: true })
    .filter(entry => entry.isDirectory())
    .map(entry => join(pagesDir, entry.name, '$'))
    .filter(dir => fs.existsSync(dir));
}

/**
 * The prerendered pages of the build, each with the route it belongs to: `{ file, path, route }`. A server build keeps
 * them under `<distDir>/server/app` (its static 404 under `<distDir>/server/pages`), a static export writes them
 * into its site folder (`buildDirs`).
 * The route of a page is the prerender manifest's `srcRoute` (`/blog/[slug]` for `/blog/x`). A page no entry names
 * has `route: null`: it is not sampled, and it gets the complete sheet, as the server gives a path no route matches.
 */
function prerenderedPages(root, info) {
  const dirs = buildDirs(root, info);
  const manifestFile = join(dirs.build, 'prerender-manifest.json');
  const routes = fs.existsSync(manifestFile) ? JSON.parse(fs.readFileSync(manifestFile, 'utf8')).routes : {};
  const routeOf = new Map();
  for (const [path, entry] of Object.entries(routes)) routeOf.set(path, entry.srcRoute ?? path);
  // Next copies the app's not-found page to the static 404 (`server/pages/404.html`, `404.html` in an export),
  // which no prerender entry names: the host serves it for every missing address.
  if (!routeOf.has('/404')) routeOf.set('/404', '/_not-found');
  const pathOfFile = (base, file) => {
    const rel = relative(base, file)
      .split('\\')
      .join('/')
      .replace(/\.html$/, '');
    const path = `/${rel}`.replace(/\/index$/, '') || '/';
    return path === '' ? '/' : path;
  };
  const bases =
    info.output === 'export'
      ? [dirs.site]
      : [join(dirs.build, 'server', 'app'), join(dirs.build, 'server', 'pages'), ...routeCacheBases(dirs.build)];
  const pages = [];
  for (const base of bases) {
    for (const file of filesUnder(base, '.html')) {
      if (info.output === 'export' && relative(dirs.site, file).startsWith(`_next`)) continue;
      const path = pathOfFile(base, file);
      const route = routeOf.get(path) ?? routeOf.get(`${path}/`) ?? (path === '/' ? '/' : null);
      // `global-error` renders its own document, never the root layout's sheet.
      if (route !== '/_global-error' && path !== '/_global-error') pages.push({ file, path, route });
    }
  }
  return pages;
}

/** `html` with its placeholders filled: the route's rules `css` and the complete sheet `full`. */
function fillPlaceholder(html, { css, full }) {
  return html.split(PLACEHOLDER).join(css).split(COMPLETE_PLACEHOLDER).join(full);
}

/** A free TCP port on this machine. */
function freePort() {
  const net = require('node:net');
  return new Promise((resolvePort, reject) => {
    const server = net.createServer();
    server.unref();
    server.on('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      server.close(() => resolvePort(port));
    });
  });
}

/**
 * The page routes of the build that no prerendered page samples and that have no dynamic segment: rendered per
 * request (`/pricing` reads a live price), so the only sample is a request. Route handlers and `/api` are not
 * pages; a route with a dynamic segment has no address to ask without a record.
 */
function unsampledStaticRoutes(root, info, sampled) {
  const file = join(resolve(root, info.distDir), 'app-path-routes-manifest.json');
  if (!fs.existsSync(file)) return [];
  const routes = new Set();
  for (const [entry, route] of Object.entries(JSON.parse(fs.readFileSync(file, 'utf8')))) {
    if (!entry.endsWith('/page')) continue;
    if (route.includes('[') || route === '/api' || route.startsWith('/api/') || route.startsWith('/_')) continue;
    if (!sampled.has(route)) routes.add(route);
  }
  return [...routes].sort();
}

/**
 * The HTML of `routes`, asked of the finished build served on this machine (`next start`): `{ route, html }` for
 * each that answers 200 with a page. A route that answers anything else (not served here, a redirect, a refusal)
 * keeps the complete sheet.
 */
async function crawlRoutes(root, routes, { concurrency = 4, timeoutMs = 60_000 } = {}) {
  if (!routes.length) return [];
  const port = await freePort();
  const nextBin = require.resolve('next/dist/bin/next', { paths: [root] });
  const server = spawn(process.execPath, [nextBin, 'start', '-p', String(port), '-H', '127.0.0.1'], {
    cwd: root,
    stdio: ['ignore', 'ignore', 'inherit'],
    env: { ...process.env, NODE_ENV: 'production' },
  });
  const base = `http://127.0.0.1:${port}`;
  try {
    const ready = Date.now() + timeoutMs;
    for (;;) {
      if (server.exitCode !== null) throw new Error(`next-styles: next start exited ${server.exitCode}`);
      const answered = await fetch(base, { redirect: 'manual' }).then(
        () => true,
        () => false,
      );
      if (answered) break;
      if (Date.now() > ready) throw new Error('next-styles: next start did not answer');
      await new Promise(done => setTimeout(done, 250));
    }
    const pages = [];
    const queue = [...routes];
    // An app whose pages carry the complete sheet (`RouteStyles complete`, a signed-in hub) reads no route sheet.
    let everyPageComplete = false;
    const worker = async () => {
      for (let route = queue.shift(); route; route = queue.shift()) {
        try {
          const response = await fetch(`${base}${route}`, {
            redirect: 'manual',
            signal: AbortSignal.timeout(timeoutMs),
            headers: { accept: 'text/html' },
          });
          const html = await response.text();
          if (html.includes(COMPLETE_PLACEHOLDER) && !html.includes(PLACEHOLDER)) {
            everyPageComplete = true;
            queue.length = 0;
          } else if (response.status === 200 && /<html[\s>]/i.test(html)) pages.push({ route, html });
        } catch (error) {
          console.warn(`[next-styles] ${route}: no sample (${error.message})`);
        }
      }
    };
    await Promise.all(Array.from({ length: concurrency }, worker));
    return everyPageComplete ? [] : pages;
  } finally {
    server.kill('SIGTERM');
  }
}

/**
 * The route sheets of a build whose pages are prerendered: built, written, filled into the prerendered pages and
 * checked against `budget` (brotli bytes per route). Resolves to the manifest and `over`, the routes over budget.
 */
async function writeRouteStyles({ root, input, config, fullConfig, budget = DEFAULT_BUDGET, crawl = true }) {
  const stylesDir = join(root, STYLES_DIR);
  const info = JSON.parse(fs.readFileSync(join(stylesDir, BUILD_INFO), 'utf8'));
  const pages = prerenderedPages(root, info);

  const classesByRoute = new Map();
  const sample = (route, html) => {
    const classes = classesByRoute.get(route) ?? new Set();
    for (const name of renderedClasses(html)) classes.add(name);
    classesByRoute.set(route, classes);
  };
  for (const page of pages) if (page.route) sample(page.route, fs.readFileSync(page.file, 'utf8'));
  // A static export has no server; every other build is asked for the pages it renders per request.
  const unsampled =
    info.output === 'export' || !crawl ? [] : unsampledStaticRoutes(root, info, new Set(classesByRoute.keys()));
  const crawled = await crawlRoutes(root, unsampled);
  for (const page of crawled) sample(page.route, page.html);

  const routeSheet = await stylesheetBuilder({ root, input, config });
  // The complete sheet `buildWithRouteStyles` built before the build, whose hash named it; built here otherwise.
  const builtFirst = join(stylesDir, COMPLETE_SOURCE);
  const utilities = fs.existsSync(builtFirst)
    ? fs.readFileSync(builtFirst, 'utf8')
    : await (fullConfig === config ? routeSheet : await stylesheetBuilder({ root, input, config: fullConfig }))(null);
  const fullUrl = fullSheetUrl(info);
  // The file's own name: the address may carry a query (`?dpl=`, `fullSheetUrl`).
  const fullFile = fullUrl.split('?')[0].split('/').pop();
  const { site } = buildDirs(root, info);
  const staticDir = info.output === 'export' ? join(site, '_next', 'static') : join(site, 'static');

  // An app that hands its base to `RouteStyles` (`./next-styles-postcss.cjs`): written once into every page, ahead of
  // its route's rules, and at the start of the complete sheet for a page the server did not draw.
  const ownsBase = await appOwnsBase(root);
  const base = ownsBase
    ? await buildBase({
        root,
        input,
        config,
        assets: {
          dir: join(staticDir, 'next-styles', 'assets'),
          url: `${(info.assetPrefix || info.basePath || '').replace(/\/$/, '')}/_next/static/next-styles/assets`,
        },
      })
    : '';
  const baseFile = ownsBase ? `base-${hash(base)}.css` : null;
  const full = base + utilities;

  const routes = {};
  const sheets = new Map();
  for (const [route, classes] of [...classesByRoute].sort(([a], [b]) => a.localeCompare(b))) {
    const css = await routeSheet([...classes].sort().join(' '));
    const file = `route-${hash(css)}.css`;
    sheets.set(file, css);
    routes[route] = { file, raw: Buffer.byteLength(css), brotli: brotli(css), pages: 0 };
  }
  for (const page of [...pages, ...crawled]) if (page.route) routes[page.route].pages += 1;

  // The server reads these (added to every server function by the adapter); the complete sheet is also a static file.
  fs.mkdirSync(join(stylesDir, 'sheets'), { recursive: true });
  for (const [file, css] of sheets) fs.writeFileSync(join(stylesDir, 'sheets', file), css);
  fs.writeFileSync(join(stylesDir, 'sheets', fullFile), utilities);
  if (baseFile) fs.writeFileSync(join(stylesDir, 'sheets', baseFile), base);
  fs.mkdirSync(join(staticDir, 'next-styles'), { recursive: true });
  fs.writeFileSync(join(staticDir, 'next-styles', fullFile), full);
  // The live build's complete sheet under one name every build writes: where a page from a build whose files are
  // gone loads its sheet from (`fallbackSheetUrl`).
  fs.writeFileSync(join(staticDir, 'next-styles', FULL_ALIAS), full);
  const manifest = {
    version: 1,
    buildId: info.buildId,
    ...(baseFile && { base: baseFile }),
    full: fullFile,
    fullUrl,
    routes,
  };
  fs.writeFileSync(join(stylesDir, MANIFEST), `${JSON.stringify(manifest, null, 2)}\n`);

  const doubled = [];
  for (const page of pages) {
    const html = fs.readFileSync(page.file, 'utf8');
    // Next's copy of the base is in the page already: the app's root sheet was not left to `RouteStyles`.
    if (ownsBase && html.includes(BASE_MARK)) doubled.push(page.path);
    if (html.includes(PLACEHOLDER) || html.includes(COMPLETE_PLACEHOLDER)) {
      const css = page.route ? base + sheets.get(routes[page.route].file) : full;
      fs.writeFileSync(page.file, fillPlaceholder(html, { css, full }));
    }
  }
  if (doubled.length) {
    console.error(
      `[next-styles] ${doubled.length} page(s) carry the base twice (${doubled.slice(0, 3).join(', ')}): Next still compiled ` +
        `the root stylesheet. Check that ${input} is the sheet the root layout imports and that the PostCSS plugin ran.`,
    );
  }

  const missed = unsampled.filter(route => !routes[route]);
  if (missed.length)
    console.log(
      `[next-styles] complete sheet for ${missed.length} route(s) that answered no page: ${missed.join(', ')}`,
    );
  const over = Object.keys(routes).filter(route => routes[route].brotli > budget);
  if (baseFile)
    console.log(`[next-styles] base ${kb(Buffer.byteLength(base))} raw, ${kb(brotli(base))} brotli (once per page)`);
  console.log(
    `[next-styles] complete sheet ${kb(Buffer.byteLength(full))} raw, ${kb(brotli(full))} brotli (after paint)`,
  );
  for (const [route, sheet] of Object.entries(routes)) {
    console.log(
      `[next-styles] ${sheet.brotli > budget ? 'OVER' : 'ok  '} ${kb(sheet.brotli).padStart(8)} brotli  ${route} (${sheet.pages} page${sheet.pages === 1 ? '' : 's'})`,
    );
  }
  if (over.length) {
    console.error(
      `[next-styles] FAIL: ${over.length} route sheet(s) over ${kb(budget)} brotli. A route's sheet is what its page renders ` +
        'before it is interactive: render less on the first screen (load the rest when it opens), or raise the budget with the reason.',
    );
  }
  return { ...manifest, over };
}

/**
 * The `.next-styles/` copies of a standalone build (`output: 'standalone'`, what a Docker image runs). Next copies
 * the files a trace names, and the trace ran before the route step wrote its sheets, so each copy is replaced by
 * the finished folder. The pages in the copy are the filled ones (the adapter ran before Next copied them).
 */
function standaloneStyleDirs(root, info, dir = resolve(root, info.distDir, 'standalone'), out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    // A standalone build copies its dependencies under node_modules: no folder of the app is there.
    if (!entry.isDirectory() || entry.name === 'node_modules') continue;
    const path = join(dir, entry.name);
    if (entry.name === STYLES_DIR && fs.existsSync(join(path, BUILD_INFO))) out.push(path);
    else standaloneStyleDirs(root, info, path, out);
  }
  return out;
}

/** Runs `command args` in `root` with `env` added, resolving on exit 0. */
function run(command, args, { root, env }) {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(command, args, { cwd: root, stdio: 'inherit', env: { ...process.env, ...env } });
    child.on('error', reject);
    child.on('exit', code =>
      code === 0 ? resolvePromise() : reject(new Error(`${command} ${args.join(' ')} exited ${code}`)),
    );
  });
}

/**
 * `next build` with per-route sheets: prepares `.next-styles/` and runs the build with `NEXT_STYLES=routes` and the
 * route step's `options` (`withRouteStyles` hands both to the adapter, which writes the sheets). `nextArgs` are
 * passed to `next build`.
 */
async function buildWithRouteStyles({ root, nextArgs = [], ...options }) {
  const stylesDir = join(root, STYLES_DIR);
  fs.rmSync(stylesDir, { recursive: true, force: true });
  fs.mkdirSync(join(stylesDir, 'sheets'), { recursive: true });
  // The server bundle traces these files when it is built, so they exist before it is (filled after it).
  fs.writeFileSync(join(stylesDir, MANIFEST), `${JSON.stringify({ version: 1, pending: true })}\n`);
  // The complete sheet depends on the sources alone, so it is built first and its content names the build: two builds
  // of the same styles share the sheet's name and every file that carries its address (the browser bundle does), as
  // Next names its own files by content. A rolling update between them has nothing to miss.
  const full = await (
    await stylesheetBuilder({ root, input: options.input, config: options.fullConfig ?? options.config })
  )(null);
  fs.writeFileSync(join(stylesDir, COMPLETE_SOURCE), full);
  const nextBin = require.resolve('next/dist/bin/next', { paths: [root] });
  await run(process.execPath, [nextBin, 'build', ...nextArgs], {
    root,
    env: {
      NEXT_STYLES: 'routes',
      NEXT_STYLES_OPTIONS: JSON.stringify(options),
      NEXT_STYLES_BUILD_ID: await styleBuildId({ root, input: options.input, config: options.config, full }),
    },
  });
  if (!fs.existsSync(join(stylesDir, BUILD_INFO))) {
    throw new Error('next-styles: the build did not record its settings: wrap next.config with withRouteStyles');
  }
  const manifest = JSON.parse(fs.readFileSync(join(stylesDir, MANIFEST), 'utf8'));
  if (manifest.pending) throw new Error('next-styles: the build ran without its route step (the build adapter)');
  const info = JSON.parse(fs.readFileSync(join(stylesDir, BUILD_INFO), 'utf8'));
  for (const copy of standaloneStyleDirs(root, info)) {
    fs.rmSync(copy, { recursive: true, force: true });
    fs.cpSync(stylesDir, copy, { recursive: true });
  }
  return manifest;
}

module.exports = {
  STYLES_DIR,
  MANIFEST,
  BUILD_INFO,
  UTILITIES_MARK,
  BASE_MARK,
  PLACEHOLDER,
  COMPLETE_PLACEHOLDER,
  DEFAULT_BUDGET,
  renderedClasses,
  stylesheetBuilder,
  buildBase,
  styleBuildId,
  prerenderedPages,
  crawlRoutes,
  writeRouteStyles,
  buildWithRouteStyles,
};
