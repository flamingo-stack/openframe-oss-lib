import { mkdirSync, mkdtempSync, readFileSync, rmSync, renameSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { runInNewContext } from 'node:vm';
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';

const require = createRequire(import.meta.url);
const routeStyles = require('../../scripts/route-styles.cjs') as {
  UTILITIES_MARK: string;
  BASE_MARK: string;
  PLACEHOLDER: string;
  COMPLETE_PLACEHOLDER: string;
  crawlRoutes: (
    root: string,
    routes: string[],
    options?: { timeoutMs?: number },
  ) => Promise<{ route: string; html: string }[]>;
  renderedClasses: (html: string) => Set<string>;
  stylesheetBuilder: (options: {
    root: string;
    input: string;
    config: string;
  }) => Promise<(content: string | null) => Promise<string>>;
  buildBase: (options: {
    root: string;
    input: string;
    config: string;
    assets: { dir: string; url: string };
  }) => Promise<string>;
  styleBuildId: (options: { root: string; input: string; config: string; full: string }) => Promise<string>;
  writeRouteStyles: (options: {
    root: string;
    input: string;
    config: string;
    fullConfig: string;
    budget?: number;
  }) => Promise<{ fullUrl: string; over: string[]; routes: Record<string, { file: string; pages: number }> }>;
};
type Output = { id: string; runtime: string; assets: Record<string, string>; assetsHashes: Record<string, string> };
const adapter = require('../../scripts/route-styles-adapter.cjs') as {
  name: string;
  onBuildComplete: (ctx: {
    projectDir: string;
    repoRoot: string;
    config: { basePath?: string; outputHashSalt?: string };
    outputs: Record<'appPages' | 'appRoutes' | 'pages' | 'pagesApi', Output[]> & {
      staticFiles: { type: string; id: string; pathname: string; filePath: string }[];
    };
  }) => Promise<void>;
};
const { withRouteStyles, fullSheetUrl } = require('../../scripts/next-styles.cjs') as {
  withRouteStyles: (config: object) => (phase: string) => Promise<Record<string, unknown>>;
  fullSheetUrl: (info: { buildId: string; assetPrefix?: string; basePath?: string }) => string;
};
const { withRouteStylesTailwind, APP_TAILWIND_CONFIG } = require('../../scripts/style-sources.cjs') as {
  withRouteStylesTailwind: <T extends object>(config: T) => T;
  APP_TAILWIND_CONFIG: symbol;
};

describe('route-styles: the classes a page renders', () => {
  it('reads class attributes, decodes entities, and skips scripts, styles and comments', () => {
    const html = [
      '<html class="dark"><head><style>.x{color:red}</style></head>',
      '<body class="bg-ods-bg  p-4"><!-- <div class="commented"> -->',
      `<div class='[&amp;_svg]:w-4 md:p-6'></div>`,
      '<script>self.__next_f.push([1,"{\\"className\\":\\"only-in-data\\"}"])</script></body></html>',
    ].join('');
    expect([...routeStyles.renderedClasses(html)].sort()).toEqual([
      '[&_svg]:w-4',
      'bg-ods-bg',
      'dark',
      'md:p-6',
      'p-4',
    ]);
  });
});

describe('route-styles: a route sheet is the complete sheet with rules left out', () => {
  let root: string;
  let build: (content: string | null) => Promise<string>;

  beforeAll(async () => {
    root = mkdtempSync(join(tmpdir(), 'route-styles-test-'));
    mkdirSync(join(root, 'app'), { recursive: true });
    writeFileSync(
      join(root, 'app', 'page.tsx'),
      'export default () => <p className="p-2 md:p-4 text-center flex hidden md:block lg:flex-row" />',
    );
    writeFileSync(
      join(root, 'app', 'globals.css'),
      `:root{--gap:4px}\n@tailwind base;\n${routeStyles.UTILITIES_MARK}\n@tailwind components;\n@tailwind utilities;\n.app-rule{color:red}\n`,
    );
    writeFileSync(
      join(root, 'tailwind.config.cjs'),
      `module.exports = { content: [${JSON.stringify(join(root, 'app', 'page.tsx'))}] }`,
    );
    writeFileSync(
      join(root, 'postcss.config.cjs'),
      `module.exports = { plugins: { ${JSON.stringify(require.resolve('tailwindcss'))}: {} } }`,
    );
    build = await routeStyles.stylesheetBuilder({ root, input: 'app/globals.css', config: 'tailwind.config.cjs' });
  });

  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('keeps only the utilities and the rules after them, never the base', async () => {
    const full = await build(null);
    expect(full).not.toContain('--gap');
    expect(full).not.toContain('box-sizing');
    expect(full).toContain('.app-rule');
  });

  it('writes the rules it keeps in the complete sheet’s order, whatever order the classes come in', async () => {
    const full = await build(null);
    const route = await build('md:p-4 p-2 md:block');
    const order = (css: string, selectors: string[]) => selectors.map(selector => css.indexOf(selector));
    const selectors = ['.p-2{', '.md\\:block{', '.md\\:p-4{'];
    const inRoute = order(route, selectors);
    expect(inRoute.every(at => at >= 0)).toBe(true);
    expect(inRoute).toEqual([...inRoute].sort((a, b) => a - b));
    expect(order(full, selectors)).toEqual([...order(full, selectors)].sort((a, b) => a - b));
    expect(route).not.toContain('.text-center');
    expect(route).toContain('.app-rule');
  });
});

describe('route-styles: the complete sheet under next-styles build', () => {
  let root: string;

  beforeAll(() => {
    root = mkdtempSync(join(tmpdir(), 'route-styles-full-'));
    mkdirSync(join(root, 'app'), { recursive: true });
    writeFileSync(join(root, 'app', 'page.tsx'), 'export default () => <p className="p-2 flex" />');
    writeFileSync(
      join(root, 'app', 'globals.css'),
      `@tailwind base;\n${routeStyles.UTILITIES_MARK}\n@tailwind components;\n@tailwind utilities;\n`,
    );
    writeFileSync(
      join(root, 'tailwind.config.cjs'),
      `const { withRouteStylesTailwind } = require(${JSON.stringify(require.resolve('../../scripts/style-sources.cjs'))});\n` +
        `module.exports = withRouteStylesTailwind({ content: [${JSON.stringify(join(root, 'app', 'page.tsx'))}] });`,
    );
    writeFileSync(
      join(root, 'postcss.config.cjs'),
      `module.exports = { plugins: { ${JSON.stringify(require.resolve('tailwindcss'))}: {} } }`,
    );
  });

  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('is built from the app’s own content, though the build step runs with NEXT_STYLES=routes', async () => {
    process.env.NEXT_STYLES = 'routes';
    try {
      const build = await routeStyles.stylesheetBuilder({
        root,
        input: 'app/globals.css',
        config: 'tailwind.config.cjs',
      });
      const full = await build(null);
      expect(full).toContain('.p-2{');
      expect(full).toContain('.flex{');
    } finally {
      delete process.env.NEXT_STYLES;
    }
  });
});

/** A finished Next build of three pages, recorded as build `b1` (and, given one, deployment `deploymentId`). */
function finishedBuild(deploymentId?: string): string {
  const root = mkdtempSync(join(tmpdir(), 'route-styles-build-'));
  mkdirSync(join(root, 'app'), { recursive: true });
  mkdirSync(join(root, '.next', 'server', 'app', 'blog'), { recursive: true });
  mkdirSync(join(root, '.next', 'static'), { recursive: true });
  mkdirSync(join(root, '.next-styles'), { recursive: true });
  writeFileSync(join(root, 'app', 'page.tsx'), 'export default () => <p className="p-2 text-center underline" />');
  writeFileSync(
    join(root, 'app', 'globals.css'),
    `@tailwind base;\n${routeStyles.UTILITIES_MARK}\n@tailwind components;\n@tailwind utilities;\n`,
  );
  writeFileSync(
    join(root, 'tailwind.config.cjs'),
    `module.exports = { content: [${JSON.stringify(join(root, 'app', 'page.tsx'))}] }`,
  );
  writeFileSync(
    join(root, 'postcss.config.cjs'),
    `module.exports = { plugins: { ${JSON.stringify(require.resolve('tailwindcss'))}: {} } }`,
  );
  writeFileSync(
    join(root, '.next-styles', 'build.json'),
    JSON.stringify({ buildId: 'b1', deploymentId, distDir: '.next', output: null }),
  );
  writeFileSync(
    join(root, '.next', 'prerender-manifest.json'),
    JSON.stringify({
      routes: {
        '/': { srcRoute: '/' },
        '/blog/a': { srcRoute: '/blog/[slug]' },
        '/blog/b': { srcRoute: '/blog/[slug]' },
      },
    }),
  );
  const page = (classes: string) =>
    `<html><head><style data-href="next-styles:x" data-precedence="next-styles">${routeStyles.PLACEHOLDER}</style></head><body class="${classes}"><script data-next-styles-full="/_next/static/next-styles/full-b1.css"></script></body></html>`;
  writeFileSync(join(root, '.next', 'server', 'app', 'index.html'), page('p-2'));
  // The static 404 Next copies from the app's not-found page: no prerender entry names it.
  mkdirSync(join(root, '.next', 'server', 'pages'), { recursive: true });
  writeFileSync(join(root, '.next', 'server', 'pages', '404.html'), page('underline'));
  writeFileSync(join(root, '.next', 'server', 'app', 'blog', 'a.html'), page('text-center'));
  writeFileSync(join(root, '.next', 'server', 'app', 'blog', 'b.html'), page('underline'));
  return root;
}

describe('route-styles: a finished build', () => {
  let root: string;

  beforeAll(() => {
    root = finishedBuild();
  });

  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('builds one sheet per route from all of its pages, and fills every page', async () => {
    const manifest = await routeStyles.writeRouteStyles({
      root,
      input: 'app/globals.css',
      config: 'tailwind.config.cjs',
      fullConfig: 'tailwind.config.cjs',
    });
    expect(Object.keys(manifest.routes).sort()).toEqual(['/', '/_not-found', '/blog/[slug]']);
    const notFound = readFileSync(join(root, '.next', 'server', 'pages', '404.html'), 'utf8');
    expect(notFound).not.toContain(routeStyles.PLACEHOLDER);
    expect(notFound).toContain('.underline');
    expect(manifest.routes['/blog/[slug]'].pages).toBe(2);
    const blogSheet = readFileSync(join(root, '.next-styles', 'sheets', manifest.routes['/blog/[slug]'].file), 'utf8');
    expect(blogSheet).toContain('.text-center');
    expect(blogSheet).toContain('.underline');
    expect(blogSheet).not.toContain('.p-2');
    const home = readFileSync(join(root, '.next', 'server', 'app', 'index.html'), 'utf8');
    expect(home).not.toContain(routeStyles.PLACEHOLDER);
    expect(home).toContain('.p-2');
    expect(home).toContain(`data-next-styles-full="${manifest.fullUrl}"`);
    expect(manifest.over).toEqual([]);
    expect(
      readFileSync(join(root, '.next', 'static', 'next-styles', manifest.fullUrl.split('/').pop() as string), 'utf8'),
    ).toContain('.underline');
  });
});

describe('route-styles: a page of a dynamic route in the route cache', () => {
  let root: string;

  beforeAll(() => {
    root = finishedBuild();
    // Next 16.3 writes a dynamic route's prerendered pages to the route cache, never under `server/app`.
    const cached = join(root, '.next', 'server', 'route-cache', 'APP_PAGE', 'h1', '$', 'blog');
    mkdirSync(cached, { recursive: true });
    renameSync(join(root, '.next', 'server', 'app', 'blog', 'b.html'), join(cached, 'b.html'));
  });

  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('samples and fills it like any prerendered page', async () => {
    const manifest = await routeStyles.writeRouteStyles({
      root,
      input: 'app/globals.css',
      config: 'tailwind.config.cjs',
      fullConfig: 'tailwind.config.cjs',
    });
    expect(manifest.routes['/blog/[slug]'].pages).toBe(2);
    const cachedPage = readFileSync(
      join(root, '.next', 'server', 'route-cache', 'APP_PAGE', 'h1', '$', 'blog', 'b.html'),
      'utf8',
    );
    expect(cachedPage).not.toContain(routeStyles.PLACEHOLDER);
    expect(cachedPage).toContain('.underline');
    expect(cachedPage).not.toContain('.p-2');
  });
});

/**
 * A finished static export (`output: 'export'`) of three pages that carry the complete sheet (`RouteStyles complete`),
 * laid out as Next 16 writes it: the manifests stay in `.next`, the site goes to `site` (the custom `distDir`, else
 * `out`). `manifest: false` leaves out the prerender manifest, so no page path names a route.
 */
function exportedBuild({ distDir, site, manifest = true }: { distDir: string; site: string; manifest?: boolean }) {
  const root = mkdtempSync(join(tmpdir(), 'route-styles-export-'));
  mkdirSync(join(root, 'app'), { recursive: true });
  mkdirSync(join(root, '.next'), { recursive: true });
  mkdirSync(join(root, site, 'devices'), { recursive: true });
  mkdirSync(join(root, site, 'blog'), { recursive: true });
  mkdirSync(join(root, site, '_next', 'static'), { recursive: true });
  mkdirSync(join(root, '.next-styles'), { recursive: true });
  writeFileSync(join(root, 'app', 'page.tsx'), 'export default () => <p className="p-2 text-center underline" />');
  writeFileSync(
    join(root, 'app', 'globals.css'),
    `@tailwind base;\n${routeStyles.UTILITIES_MARK}\n@tailwind components;\n@tailwind utilities;\n`,
  );
  writeFileSync(
    join(root, 'tailwind.config.cjs'),
    `module.exports = { content: [${JSON.stringify(join(root, 'app', 'page.tsx'))}] }`,
  );
  writeFileSync(
    join(root, 'postcss.config.cjs'),
    `module.exports = { plugins: { ${JSON.stringify(require.resolve('tailwindcss'))}: {} } }`,
  );
  writeFileSync(join(root, '.next-styles', 'build.json'), JSON.stringify({ buildId: 'b4', distDir, output: 'export' }));
  if (manifest) {
    writeFileSync(
      join(root, '.next', 'prerender-manifest.json'),
      JSON.stringify({
        routes: {
          '/': { srcRoute: '/' },
          '/devices': { srcRoute: '/devices' },
          '/blog/a': { srcRoute: '/blog/[slug]' },
        },
      }),
    );
  }
  const page = (classes: string) =>
    `<html><head><style data-href="next-styles:b4" data-precedence="next-styles">${routeStyles.COMPLETE_PLACEHOLDER}</style></head><body class="${classes}"></body></html>`;
  writeFileSync(join(root, site, 'index.html'), page('p-2'));
  // `trailingSlash: true` exports a page as a folder's index; otherwise as a file of its own.
  writeFileSync(join(root, site, 'devices', 'index.html'), page('text-center'));
  writeFileSync(join(root, site, 'blog', 'a.html'), page('underline'));
  writeFileSync(join(root, site, '404.html'), page('underline'));
  return root;
}

const exportedPages = (root: string, site: string) =>
  ['index.html', 'devices/index.html', 'blog/a.html', '404.html'].map(file =>
    readFileSync(join(root, site, file), 'utf8'),
  );

describe('route-styles: a static export', () => {
  const roots: string[] = [];
  const write = (root: string) =>
    routeStyles.writeRouteStyles({
      root,
      input: 'app/globals.css',
      config: 'tailwind.config.cjs',
      fullConfig: 'tailwind.config.cjs',
    });

  afterAll(() => {
    for (const root of roots) rmSync(root, { recursive: true, force: true });
  });

  it('fills every exported page with the complete sheet when the build keeps its manifests apart (custom distDir)', async () => {
    const root = exportedBuild({ distDir: 'dist', site: 'dist' });
    roots.push(root);
    const manifest = await write(root);
    expect(Object.keys(manifest.routes).sort()).toEqual(['/', '/_not-found', '/blog/[slug]', '/devices']);
    for (const html of exportedPages(root, 'dist')) {
      expect(html).not.toContain('/*next-styles:');
      // The complete sheet: every class the app's content names, whichever page it is.
      expect(html).toContain('.p-2');
      expect(html).toContain('.underline');
    }
    expect(
      readFileSync(
        join(root, 'dist', '_next', 'static', 'next-styles', manifest.fullUrl.split('/').pop() as string),
        'utf8',
      ),
    ).toContain('.underline');
  });

  it('fills the pages Next exports into out/ under the default distDir', async () => {
    const root = exportedBuild({ distDir: '.next', site: 'out' });
    roots.push(root);
    const manifest = await write(root);
    for (const html of exportedPages(root, 'out')) expect(html).not.toContain('/*next-styles:');
    expect(
      readFileSync(
        join(root, 'out', '_next', 'static', 'next-styles', manifest.fullUrl.split('/').pop() as string),
        'utf8',
      ),
    ).toContain('.underline');
  });

  it('gives a page no prerender entry names the complete sheet instead of leaving its placeholder', async () => {
    const root = exportedBuild({ distDir: 'dist', site: 'dist', manifest: false });
    roots.push(root);
    await write(root);
    for (const html of exportedPages(root, 'dist')) {
      expect(html).not.toContain('/*next-styles:');
      expect(html).toContain('.text-center');
    }
  });
});

describe('route-styles: a build on a skew-protected host', () => {
  let root: string;
  beforeAll(() => {
    root = finishedBuild('dpl_abc');
  });
  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('names the deployment in the complete sheet’s address, and writes the sheet under its own name', async () => {
    const manifest = await routeStyles.writeRouteStyles({
      root,
      input: 'app/globals.css',
      config: 'tailwind.config.cjs',
      fullConfig: 'tailwind.config.cjs',
    });
    expect(manifest.fullUrl).toBe('/_next/static/next-styles/full-b1.css?dpl=dpl_abc');
    expect(readFileSync(join(root, '.next', 'static', 'next-styles', 'full-b1.css'), 'utf8')).toContain('.underline');
  });
});

describe('route-styles: a page from a build whose files are gone', () => {
  let root: string;
  beforeAll(() => {
    root = finishedBuild();
  });
  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('writes the complete sheet `buildWithRouteStyles` built first, under its name and the name every build writes', async () => {
    // What `buildWithRouteStyles` writes before `next build`: the build is named by this sheet's content.
    writeFileSync(join(root, '.next-styles', 'complete.css'), '.built-first{color:red}');
    await routeStyles.writeRouteStyles({
      root,
      input: 'app/globals.css',
      config: 'tailwind.config.cjs',
      fullConfig: 'tailwind.config.cjs',
    });
    const dir = join(root, '.next', 'static', 'next-styles');
    expect(readFileSync(join(dir, 'full-b1.css'), 'utf8')).toBe('.built-first{color:red}');
    expect(readFileSync(join(dir, 'full.css'), 'utf8')).toBe('.built-first{color:red}');
  });
});

describe('route-styles: where a page loads its complete sheet once its own is gone', () => {
  const { fallbackSheetUrl } = require('../../scripts/route-styles-markers.cjs') as {
    fallbackSheetUrl: (url: string) => string;
  };

  it('asks for the live build’s sheet, keyed by the missing build and keeping the address’s own query', () => {
    expect(fallbackSheetUrl('/_next/static/next-styles/full-86010d21.css')).toBe(
      '/_next/static/next-styles/full.css?from=86010d21',
    );
    expect(fallbackSheetUrl('/docs/_next/static/next-styles/full-ab12.css?dpl=dpl_x')).toBe(
      '/docs/_next/static/next-styles/full.css?from=ab12&dpl=dpl_x',
    );
    expect(fallbackSheetUrl('/_next/static/chunks/a.css')).toBe('');
  });

  it('is self-contained, so the inline loader can carry its source', () => {
    // Run in a fresh context, as the page runs it: nothing it reads may come from this module.
    const rebuilt = runInNewContext(`(${fallbackSheetUrl.toString()})`) as (url: string) => string;
    expect(rebuilt('/_next/static/next-styles/full-x.css')).toBe('/_next/static/next-styles/full.css?from=x');
  });
});

describe('route-styles: the build adapter', () => {
  let root: string;
  const node = (id: string, hashed: boolean): Output => ({
    id,
    runtime: 'nodejs',
    assets: { 'app/page.js': '/x/app/page.js' },
    assetsHashes: hashed ? { 'app/page.js': 'h' } : {},
  });

  beforeAll(() => {
    root = mkdtempSync(join(tmpdir(), 'route-styles-adapter-'));
    mkdirSync(join(root, 'app'), { recursive: true });
    mkdirSync(join(root, '.next', 'server', 'app'), { recursive: true });
    mkdirSync(join(root, '.next', 'static'), { recursive: true });
    mkdirSync(join(root, '.next-styles'), { recursive: true });
    writeFileSync(join(root, 'app', 'page.tsx'), 'export default () => <p className="p-2" />');
    writeFileSync(join(root, 'app', 'globals.css'), `${routeStyles.UTILITIES_MARK}\n@tailwind utilities;\n`);
    writeFileSync(join(root, 'tailwind.config.cjs'), 'module.exports = { content: [] }');
    writeFileSync(
      join(root, 'postcss.config.cjs'),
      `module.exports = { plugins: { ${JSON.stringify(require.resolve('tailwindcss'))}: {} } }`,
    );
    writeFileSync(
      join(root, '.next', 'prerender-manifest.json'),
      JSON.stringify({ routes: { '/': { srcRoute: '/' } } }),
    );
    writeFileSync(
      join(root, '.next', 'server', 'app', 'index.html'),
      `<html><head><style>${routeStyles.PLACEHOLDER}</style></head><body class="p-2"></body></html>`,
    );
    // The adapter the host would have run: it records what it was handed.
    writeFileSync(
      join(root, 'host-adapter.cjs'),
      'module.exports = { name: "host", onBuildComplete: ctx => { globalThis.handedOn = JSON.parse(JSON.stringify(ctx.outputs)) } }',
    );
    writeFileSync(
      join(root, '.next-styles', 'build.json'),
      JSON.stringify({
        buildId: 'b2',
        distDir: '.next',
        output: null,
        inner: join(root, 'host-adapter.cjs'),
        options: { input: 'app/globals.css', config: 'tailwind.config.cjs', fullConfig: 'tailwind.config.cjs' },
      }),
    );
  });

  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('fills the pages, then hands the host adapter outputs that carry what it wrote', async () => {
    const edge = { ...node('edge', false), runtime: 'edge' };
    await adapter.onBuildComplete({
      projectDir: root,
      repoRoot: root,
      config: {},
      outputs: {
        appPages: [node('turbopack', true), edge],
        appRoutes: [node('webpack', false)],
        pages: [],
        pagesApi: [],
        staticFiles: [],
      },
    });
    expect(readFileSync(join(root, '.next', 'server', 'app', 'index.html'), 'utf8')).toContain('.p-2');
    const handed = (globalThis as { handedOn?: Record<string, Output[]> }).handedOn as Record<string, Output[]>;
    const [turbopack, edgeOutput] = handed.appPages;
    const [webpack] = handed.appRoutes;
    expect(turbopack.assets['.next-styles/manifest.json']).toBe(join(root, '.next-styles', 'manifest.json'));
    expect(Object.keys(turbopack.assets).some(key => key.startsWith('.next-styles/sheets/route-'))).toBe(true);
    expect(turbopack.assetsHashes['.next-styles/manifest.json']).toMatch(/^[0-9a-f]{64}$/);
    expect(webpack.assets['.next-styles/manifest.json']).toBeDefined();
    expect(webpack.assetsHashes).toEqual({});
    expect(edgeOutput.assets).toEqual({ 'app/page.js': '/x/app/page.js' });
    // The build's complete sheet, and the live build's under the name every build writes (`fallbackSheetUrl`).
    expect([...handed.staticFiles].sort((a, b) => a.id.localeCompare(b.id))).toEqual(
      ['full-b2.css', 'full.css'].map(name => ({
        type: 'STATIC_FILE',
        id: `static/next-styles/${name}`,
        pathname: `/_next/static/next-styles/${name}`,
        filePath: join(root, '.next', 'static', 'next-styles', name),
        immutableHash: undefined,
      })),
    );
  });
});

describe('next-styles: the route-styles config wrappers', () => {
  it('leave the configs alone outside next-styles build', async () => {
    const tailwind = { content: ['a'], safelist: ['b'] };
    expect(withRouteStylesTailwind(tailwind)).toBe(tailwind);
    const next = await withRouteStyles({ distDir: 'dist' })('phase-production-build');
    expect(next).toEqual({ distDir: 'dist', experimental: { inlineCss: true } });
  });

  it('name the complete sheet by the build, so the browser bundle knows its address', () => {
    expect(fullSheetUrl({ buildId: 'b1' })).toBe('/_next/static/next-styles/full-b1.css');
    expect(fullSheetUrl({ buildId: 'b1', basePath: '/help/' })).toBe('/help/_next/static/next-styles/full-b1.css');
  });

  it('under next-styles build, build the root sheet with no utilities and keep the app config', () => {
    process.env.NEXT_STYLES = 'routes';
    try {
      const app = { content: ['a'], safelist: ['b'], theme: {} };
      expect(withRouteStylesTailwind(app)).toEqual({
        content: [{ raw: '', extension: 'html' }],
        safelist: [],
        theme: {},
        [APP_TAILWIND_CONFIG]: app,
      });
    } finally {
      delete process.env.NEXT_STYLES;
    }
  });
});

describe('RouteStyles: the rules a page gets on the server', () => {
  let root: string;
  let cwd: string;

  beforeAll(() => {
    cwd = process.cwd();
    root = mkdtempSync(join(tmpdir(), 'route-styles-runtime-'));
    mkdirSync(join(root, '.next-styles', 'sheets'), { recursive: true });
    const routes = { '/': 'home', '/blog': 'blog', '/blog/[slug]': 'post', '/docs/[...path]': 'docs' };
    writeFileSync(
      join(root, '.next-styles', 'manifest.json'),
      JSON.stringify({
        version: 1,
        buildId: 'b2',
        full: 'full.css',
        fullUrl: '/_next/static/next-styles/full.css',
        routes: Object.fromEntries(Object.entries(routes).map(([route, file]) => [route, { file: `${file}.css` }])),
      }),
    );
    for (const name of [...Object.values(routes), 'full'])
      writeFileSync(join(root, '.next-styles', 'sheets', `${name}.css`), `.${name}{}`);
    process.chdir(root);
    process.env.NEXT_STYLES_BUILD = 'b2';
  });

  afterAll(() => {
    process.chdir(cwd);
    delete process.env.NEXT_STYLES_BUILD;
    rmSync(root, { recursive: true, force: true });
  });

  it('matches the page path to its route, a static route before a dynamic one, the home page by either name, and the complete sheet otherwise', async () => {
    const { RouteStyles } = await import('../../scripts/route-styles-server.mjs');
    const element = RouteStyles({}) as { props: { build: string } };
    expect(element.props.build).toBe('b2');
    const resolve = (
      globalThis as Record<
        symbol,
        Map<string, (path: string, complete: boolean) => { css: string; fullUrl: string | null }>
      >
    )[Symbol.for('flamingo.next-styles')].get('b2');
    if (!resolve) throw new Error('RouteStyles registered no resolver');
    expect(resolve('/', false).css).toBe('.home{}');
    // A home page Vercel regenerates renders as its `index` function: the path it sees is `/index`.
    expect(resolve('/index', false).css).toBe('.home{}');
    expect(resolve('/blog/', false).css).toBe('.blog{}');
    expect(resolve('/blog/a-post', false)).toEqual({ css: '.post{}', fullUrl: '/_next/static/next-styles/full.css' });
    expect(resolve('/docs/a/b', false).css).toBe('.docs{}');
    expect(resolve('/unknown', false)).toEqual({ css: '.full{}', fullUrl: null });
    expect(resolve('/blog', true)).toEqual({ css: '.full{}', fullUrl: null });
  });
});

/**
 * A stand-in for `next start` in an app directory: `node_modules/next/dist/bin/next` serving `pages` (path → status
 * and body) on the port it is given, the way the crawl starts the finished build.
 */
function fakeNextApp(pages: Record<string, { status: number; body: string }>) {
  const root = mkdtempSync(join(tmpdir(), 'route-styles-crawl-'));
  mkdirSync(join(root, 'node_modules', 'next', 'dist', 'bin'), { recursive: true });
  writeFileSync(join(root, 'node_modules', 'next', 'package.json'), JSON.stringify({ name: 'next', version: '0.0.0' }));
  writeFileSync(
    join(root, 'node_modules', 'next', 'dist', 'bin', 'next.js'),
    `const pages = ${JSON.stringify(pages)};
const port = Number(process.argv[process.argv.indexOf('-p') + 1]);
require('node:http')
  .createServer((req, res) => {
    const page = pages[req.url] ?? { status: 404, body: '<html><body>missing</body></html>' };
    res.writeHead(page.status, page.status === 302 ? { location: '/' } : { 'content-type': 'text/html' });
    res.end(page.body);
  })
  .listen(port, '127.0.0.1');
`,
  );
  return root;
}

describe('route-styles: sampling the routes rendered per request', () => {
  const roots: string[] = [];
  afterAll(() => {
    for (const root of roots) rmSync(root, { recursive: true, force: true });
  });

  it('keeps the pages that answer 200 with a document, and leaves a redirect or an error to the complete sheet', async () => {
    const root = fakeNextApp({
      '/': { status: 200, body: '<html><body class="home">home</body></html>' },
      '/pricing': { status: 200, body: '<html><body class="p-2">pricing</body></html>' },
      '/moved': { status: 302, body: '' },
      '/broken': { status: 500, body: '<html><body class="p-4">error</body></html>' },
    });
    roots.push(root);
    const pages = await routeStyles.crawlRoutes(root, ['/pricing', '/moved', '/broken'], { timeoutMs: 10_000 });
    expect(pages.map(page => page.route)).toEqual(['/pricing']);
    expect(routeStyles.renderedClasses(pages[0].html)).toEqual(new Set(['p-2']));
  });

  it("samples nothing when the app's pages carry the complete sheet", async () => {
    const root = fakeNextApp({
      '/': { status: 200, body: '<html><body>home</body></html>' },
      '/hub': {
        status: 200,
        body: `<html><head><style>${routeStyles.COMPLETE_PLACEHOLDER}</style></head><body class="p-2">hub</body></html>`,
      },
      '/other': { status: 200, body: '<html><body class="p-4">other</body></html>' },
    });
    roots.push(root);
    expect(await routeStyles.crawlRoutes(root, ['/hub', '/other'], { timeoutMs: 10_000 })).toEqual([]);
  });

  it('asks nothing when every route was sampled', async () => {
    expect(await routeStyles.crawlRoutes('/nonexistent', [])).toEqual([]);
  });
});

const basePlugin = require('../../scripts/next-styles-postcss.cjs') as {
  (): {
    postcssPlugin: string;
    Once: (root: { source?: { input?: { file?: string } }; removeAll: () => void }) => void;
  };
  PLUGIN_NAME: string;
  isBuildInput: (file: string | undefined, input: string, root?: string) => boolean;
};

describe('next-styles/postcss: the root stylesheet under next-styles build', () => {
  const run = (file: string, env: Record<string, string | undefined>) => {
    const saved = { NEXT_STYLES: process.env.NEXT_STYLES, NEXT_STYLES_OPTIONS: process.env.NEXT_STYLES_OPTIONS };
    Object.assign(process.env, env);
    for (const [key, value] of Object.entries(env)) if (value === undefined) delete process.env[key];
    let emptied = false;
    try {
      basePlugin().Once({ source: { input: { file } }, removeAll: () => (emptied = true) });
    } finally {
      for (const [key, value] of Object.entries(saved)) {
        if (value === undefined) delete process.env[key];
        else process.env[key] = value;
      }
    }
    return emptied;
  };
  const routes = { NEXT_STYLES: 'routes', NEXT_STYLES_OPTIONS: JSON.stringify({ input: 'app/globals.css' }) };

  it("empties the build's root stylesheet for Next, whatever prefix the bundler names it with", () => {
    expect(run(join(process.cwd(), 'app', 'globals.css'), routes)).toBe(true);
    expect(run('[project]/app/globals.css', routes)).toBe(true);
  });

  it('leaves every other stylesheet, and every other build, alone', () => {
    expect(run(join(process.cwd(), 'app', 'full.css'), routes)).toBe(false);
    expect(
      run(join(process.cwd(), 'app', 'globals.css'), { NEXT_STYLES: undefined, NEXT_STYLES_OPTIONS: undefined }),
    ).toBe(false);
    expect(run(join(process.cwd(), 'app', 'globals.css'), { NEXT_STYLES: 'routes', NEXT_STYLES_OPTIONS: '{' })).toBe(
      false,
    );
  });
});

describe('route-styles: an app that hands its base to RouteStyles', () => {
  let root: string;
  let manifest: Awaited<ReturnType<typeof routeStyles.writeRouteStyles>> & { base?: string };

  beforeAll(async () => {
    root = finishedBuild();
    mkdirSync(join(root, 'app', 'fonts'), { recursive: true });
    writeFileSync(join(root, 'app', 'fonts', 'mono.woff2'), 'font-bytes');
    writeFileSync(
      join(root, 'app', 'base.css'),
      "@font-face{font-family:Mono;src:url('./fonts/mono.woff2') format('woff2')}\n:root{--gap:4px}\n",
    );
    writeFileSync(
      join(root, 'app', 'globals.css'),
      `${routeStyles.BASE_MARK}\n@import './base.css';\n@tailwind base;\n${routeStyles.UTILITIES_MARK}\n@tailwind components;\n@tailwind utilities;\n.app-rule{color:red}\n`,
    );
    writeFileSync(
      join(root, 'postcss.config.cjs'),
      `module.exports = { plugins: { ${JSON.stringify(require.resolve('tailwindcss'))}: {}, ${JSON.stringify(require.resolve('../../scripts/next-styles-postcss.cjs'))}: {} } }`,
    );
    manifest = await routeStyles.writeRouteStyles({
      root,
      input: 'app/globals.css',
      config: 'tailwind.config.cjs',
      fullConfig: 'tailwind.config.cjs',
    });
  });

  afterAll(() => rmSync(root, { recursive: true, force: true }));

  it('builds the base once, its fonts copied and addressed under the static folder', () => {
    expect(manifest.base).toMatch(/^base-[0-9a-f]+\.css$/);
    const base = readFileSync(join(root, '.next-styles', 'sheets', manifest.base as string), 'utf8');
    expect(base).toContain('--gap');
    expect(base).toContain('box-sizing');
    expect(base).not.toContain('.app-rule');
    const font = /url\(\/_next\/static\/next-styles\/assets\/([0-9a-f]+\.woff2)\)/.exec(base)?.[1];
    expect(font).toBeDefined();
    expect(readFileSync(join(root, '.next', 'static', 'next-styles', 'assets', font as string), 'utf8')).toBe(
      'font-bytes',
    );
  });

  it("writes the base into each page ahead of its route's rules, and keeps it out of the route sheets", () => {
    const home = readFileSync(join(root, '.next', 'server', 'app', 'index.html'), 'utf8');
    const style = /<style[^>]*>([\s\S]*?)<\/style>/.exec(home)?.[1] ?? '';
    expect(style.indexOf('--gap')).toBeGreaterThanOrEqual(0);
    expect(style.indexOf('--gap')).toBeLessThan(style.indexOf('.p-2'));
    expect(style.split('--gap:').length - 1).toBe(1);
    const route = readFileSync(join(root, '.next-styles', 'sheets', manifest.routes['/'].file), 'utf8');
    expect(route).not.toContain('--gap');
    expect(route).toContain('.app-rule');
  });

  it('opens the complete static sheet with the base, for a page the server did not draw', () => {
    const full = readFileSync(
      join(root, '.next', 'static', 'next-styles', manifest.fullUrl.split('/').pop() as string),
      'utf8',
    );
    expect(full.indexOf('--gap')).toBeGreaterThanOrEqual(0);
    expect(full.indexOf('--gap')).toBeLessThan(full.indexOf('.underline'));
  });

  it("builds the base without reading the app's content: the same bytes, and no walk of its imports", async () => {
    const assets = { dir: join(root, 'base-assets'), url: '/a' };
    const input = 'app/globals.css';
    const before = await routeStyles.buildBase({ root, input, config: 'tailwind.config.cjs', assets });
    writeFileSync(
      join(root, 'tailwind.lazy.config.cjs'),
      "module.exports = { ...require('./tailwind.config.cjs'), get content() { throw new Error('the content was read') } }",
    );
    expect(await routeStyles.buildBase({ root, input, config: 'tailwind.lazy.config.cjs', assets })).toBe(before);
    expect(before).toContain('--gap');
  });

  it('names the build by its base too: a change to the base or a file it names moves the complete sheet', async () => {
    const id = () =>
      routeStyles.styleBuildId({ root, input: 'app/globals.css', config: 'tailwind.config.cjs', full: '.u{}' });
    const before = await id();
    expect(await id()).toBe(before);
    writeFileSync(join(root, 'app', 'fonts', 'mono.woff2'), 'other-font-bytes');
    const fontChanged = await id();
    expect(fontChanged).not.toBe(before);
    writeFileSync(
      join(root, 'app', 'base.css'),
      "@font-face{font-family:Mono;src:url('./fonts/mono.woff2') format('woff2')}\n:root{--gap:8px}\n",
    );
    expect(await id()).not.toBe(fontChanged);
  });

  it('names an app that keeps its base in Next by its utilities alone, as before', async () => {
    const plain = finishedBuild();
    try {
      const id = () =>
        routeStyles.styleBuildId({
          root: plain,
          input: 'app/globals.css',
          config: 'tailwind.config.cjs',
          full: '.u{}',
        });
      const before = await id();
      // Its base, before the utilities mark: Next names the stylesheet that carries it.
      writeFileSync(
        join(plain, 'app', 'globals.css'),
        `:root{--other:1px}\n@tailwind base;\n${routeStyles.UTILITIES_MARK}\n@tailwind components;\n@tailwind utilities;\n`,
      );
      expect(await id()).toBe(before);
      expect(await id()).not.toBe(
        await routeStyles.styleBuildId({
          root: plain,
          input: 'app/globals.css',
          config: 'tailwind.config.cjs',
          full: '.v{}',
        }),
      );
    } finally {
      rmSync(plain, { recursive: true, force: true });
    }
  });
});

describe('RouteStyles: the base of an app that hands it over', () => {
  let root: string;
  let cwd: string;

  beforeAll(() => {
    cwd = process.cwd();
    root = mkdtempSync(join(tmpdir(), 'route-styles-base-runtime-'));
    mkdirSync(join(root, '.next-styles', 'sheets'), { recursive: true });
    writeFileSync(
      join(root, '.next-styles', 'manifest.json'),
      JSON.stringify({
        version: 1,
        buildId: 'b3',
        base: 'base.css',
        full: 'full.css',
        fullUrl: '/_next/static/next-styles/full.css',
        routes: { '/': { file: 'home.css' } },
      }),
    );
    for (const name of ['base', 'home', 'full'])
      writeFileSync(join(root, '.next-styles', 'sheets', `${name}.css`), `.${name}{}`);
    process.chdir(root);
    process.env.NEXT_STYLES_BUILD = 'b3';
  });

  afterAll(() => {
    process.chdir(cwd);
    delete process.env.NEXT_STYLES_BUILD;
    rmSync(root, { recursive: true, force: true });
  });

  it('writes the base ahead of the route rules and of the complete sheet', async () => {
    // The server part reads its build when it loads: a fresh copy for this build.
    vi.resetModules();
    const { RouteStyles } = await import('../../scripts/route-styles-server.mjs');
    RouteStyles({});
    const resolve = (
      globalThis as Record<
        symbol,
        Map<string, (path: string, complete: boolean) => { css: string; fullUrl: string | null }>
      >
    )[Symbol.for('flamingo.next-styles')].get('b3');
    if (!resolve) throw new Error('RouteStyles registered no resolver');
    expect(resolve('/', false).css).toBe('.base{}.home{}');
    expect(resolve('/unknown', false).css).toBe('.base{}.full{}');
  });
});
