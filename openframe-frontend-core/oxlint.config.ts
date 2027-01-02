import { defineConfig } from 'oxlint';

import { defineLint } from './oxlint-config/define.js';
import next from './oxlint-config/next.js';
import storybook from './oxlint-config/storybook.js';
import tests, { testSettings } from './oxlint-config/tests.js';
import { typeCheckedIn } from './oxlint-config/type-checked.js';

/*
 * The one lint config: the editor, `npm run lint` and the review read it, the rules that need types included.
 *
 * The library ships Next-aware components (embed shims around next/image,
 * next/link) and keeps `next` as a devDependency, so it takes the `next` layer
 * rather than the plain `react` one — that is what makes rules like
 * nextjs/no-img-element meaningful here.
 *
 * Imports are relative rather than
 * `@flamingo-stack/openframe-frontend-core/oxlint-config/...` so the package
 * does not have to be installed into its own node_modules to lint itself, and
 * so a stale published copy can never shadow the working tree.
 *
 * Order is load-bearing: a later block wins over an earlier one.
 */
const blocks = [
  ...next,
  ...storybook,
  ...tests,
  ...typeCheckedIn(new URL('./tsconfig.json', import.meta.url)),

  {
    // A module exports what it declares; only an index barrel re-exports (see ./oxlint-config/rules/re-exports.js).
    name: 'openframe-frontend-core/no-re-export',
    files: ['src/**/*.{js,jsx,mjs,ts,tsx}'],
    rules: { 'flamingo/no-re-export': 'error' },
  },

  {
    // Every extension the Next preset matches, not just ts/tsx: the rule prints
    // its "Pages directory cannot be found" warning from inside `create()`, so a
    // single unconfigured `.js` file in the repo is enough to emit it. Off since
    // 2026-08-24 — this is a library, there is no pages/ or app/ directory for
    // it to compare hrefs against, and there never will be.
    name: 'openframe-frontend-core/no-pages-dir',
    files: ['**/*.{js,jsx,mjs,cjs,ts,tsx,mts,cts}'],
    rules: { 'nextjs/no-html-link-for-pages': 'off' },
  },

  {
    // The one namespace import. zod's named `z` export is the whole
    // library as one object, so a bundler has to keep all of it, every locale
    // included (about 400 KB of script in a consumer's first load, measured
    // 2026-10-12). `import * as z from 'zod'` is zod's own tree-shakable form:
    // the consumer keeps only what the schemas call.
    name: 'openframe-frontend-core/zod-is-a-namespace',
    files: ['src/schemas/**/*.ts'],
    rules: { 'import/no-namespace': 'off' },
  },

  {
    // A link is the boxed `Link` (`src/embed-shims/next-link`), the way a
    // picture is the boxed `Image` (`@next/next/no-img-element`) and a form is `Form`: see
    // ./oxlint-config/rules/boxed-primitives.js. Tests and stories are not shipped.
    name: 'openframe-frontend-core/boxed-primitives',
    files: ['src/**/*.{jsx,tsx}'],
    ignores: ['**/*.{test,spec}.{jsx,tsx}', '**/__tests__/**', '**/*.stories.{jsx,tsx}'],
    rules: { 'flamingo/no-raw-anchor': 'error', 'flamingo/no-raw-form': 'error' },
  },

  {
    // Popups portal into the active portal container, so a modal or panel that
    // owns its overlays keeps them above itself: ./oxlint-config/rules/popup-portal.js.
    name: 'openframe-frontend-core/popup-portal-container',
    files: ['src/**/*.{jsx,tsx}'],
    ignores: ['**/*.{test,spec}.{jsx,tsx}', '**/__tests__/**', '**/*.stories.{jsx,tsx}'],
    rules: { 'flamingo/popup-portal-container': 'error' },
  },
];

export default defineConfig(
  defineLint({
    blocks,
    // Committed output of a generator (the SVGR icons), never hand-edited.
    ignores: ['**/*-generated/**'],
    settings: testSettings,
    typeAware: true,
    maxWarnings: 0,
  }),
);
