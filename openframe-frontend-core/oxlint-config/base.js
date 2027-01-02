import { javascriptRecommended, typescriptCoversIt, typescriptRecommended } from './presets.js';

const CODE = '**/*.{js,mjs,cjs,jsx,ts,mts,cts,tsx}';

/**
 * The rule set every Flamingo frontend gets, framework-independent.
 *
 * Two rules govern what is in here, both from lint-spec:
 *
 *   §2.1 — no rule is ever `warn`: a rule is `error` or it is `off`. There is no
 *          suppressions baseline (drained and removed 2026-08-25), so a finding
 *          is either fixed or switched off in its file by a comment that says
 *          why (./rules/lint-exceptions.js). Do not soften a severity to get a green run.
 *   §2.6 — a rule earns its place by the bug it prevents. Style-only rules
 *          (`object-shorthand`, `prefer-template`, `no-implicit-coercion`) were
 *          removed on 2026-08-24 for failing that test.
 */
export const base = [
  { name: 'flamingo/base/javascript', files: [CODE], rules: javascriptRecommended },
  { name: 'flamingo/base/typescript', files: [CODE], rules: typescriptRecommended },
  // A comment that switches a rule off names it and says why — see ./rules/lint-exceptions.js.
  { name: 'flamingo/base/lint-exceptions', files: [CODE], rules: { 'flamingo/disable-says-why': 'error' } },
  // A file Oxlint never reads because of its name — see ./rules/unread-files.js.
  { name: 'flamingo/base/unread-files', files: [CODE], rules: { 'flamingo/no-unread-file': 'error' } },
  { name: 'flamingo/base/typescript-covers-it', files: ['**/*.{ts,tsx,mts,cts}'], rules: typescriptCoversIt },

  {
    name: 'flamingo/base',
    files: [CODE],
    rules: {
      // Replaces Biome's `assist.actions.source.organizeImports`. Deliberately
      // a lint rule and not a formatter plugin: this way import order is
      // fixed by the same save action as everything else, so
      // there is exactly one save-time actor and no ordering fight with the
      // formatter.
      //
      // Options reproduce Biome's ordering rather than the plugin's defaults,
      // because the one-time reordering commit is charged against real review
      // attention. Measured on openframe-frontend-core:
      //
      //   perfectionist as configured here   451 files, 2 411 diff lines
      //   biome organizeImports itself       638 files
      //   simple-import-sort (the default)   818 files, 3 917 diff lines
      //
      // The two options doing that work:
      //   newlinesBetween: 'ignore'  — Biome never inserts blank lines between
      //     groups; simple-import-sort does, which was +2 289 lines on its own.
      //   sortSideEffects: false     — `import './styles.css'` may not be moved
      //     across, because its position is execution order, not style.
      //
      // Note none of these is a zero-diff option: the assist was configured in
      // biome.json but never applied repo-wide, so the imports are not sorted
      // by anything today. Leaving Biome would have cost the largest diff.
      'perfectionist/sort-imports': [
        'error',
        {
          type: 'natural',
          order: 'asc',
          ignoreCase: true,
          newlinesBetween: 'ignore',
          sortSideEffects: false,
          internalPattern: ['^@/.+'],
          groups: ['builtin', 'external', 'internal', 'parent', ['sibling', 'index'], 'unknown'],
        },
      ],
      // Export order is deliberately NOT enforced: Biome never sorted exports,
      // §2.6 asks what bug a rule prevents, and for export order the answer is
      // none. Dropping it removes 194 further changes from this library alone.

      // Imports included: `--fix` removes an unused import, which is never a deliberate act.
      'no-unused-vars': [
        'error',
        {
          vars: 'all',
          varsIgnorePattern: '^_',
          args: 'after-used',
          argsIgnorePattern: '^_',
          caughtErrors: 'all',
          caughtErrorsIgnorePattern: '^_',
          ignoreRestSiblings: true,
        },
      ],

      // §3.3 — module boundaries. `no-cycle` is NOT here: it is graph-wide and
      // has a check of its own, `scripts/check-import-cycles.mjs` in each app. `no-extraneous-dependencies` restores
      // parity with Biome's `noUndeclaredDependencies`, which was `error` in
      // every biome.json and was lost in the migration (45 findings in
      // multi-platform-hub).
      'import-js/no-extraneous-dependencies': [
        'error',
        {
          devDependencies: [
            '**/*.{test,spec}.{js,mjs,cjs,jsx,ts,tsx}',
            '**/__tests__/**',
            '**/*.stories.{js,jsx,ts,tsx}',
            '**/.storybook/**',
            '**/scripts/**',
            '**/*.config.{js,mjs,cjs,ts,mts,cts}',
            // Test-runner bootstrap files sit next to the config but do not
            // match `*.config.*` — vitest.setup.ts, jest.setup.js, and friends.
            '**/*.setup.{js,mjs,cjs,jsx,ts,tsx,mts,cts}',
            '**/oxlint-config/**',
          ],
          optionalDependencies: false,
          peerDependencies: true,
        },
      ],
      'import/no-duplicates': 'error',

      // Namespace imports are banned. `import * as React from 'react'` was the
      // shadcn/ui convention and it is 150 files in this library alone, but
      // with `jsx: "react-jsx"` React does not need to be in scope for JSX at
      // all — the namespace exists purely to reach the API, and
      // `React.useState` reads worse than `useState` while telling the reader
      // nothing extra. The bundle argument usually made here does not apply to
      // `react` itself; readability is the whole case, and it is enough.
      //
      // `@radix-ui/*` is exempt because there the namespace IS the documented
      // API surface (`<Dialog.Root>`, `<Dialog.Portal>`); rewriting it to named
      // imports would make the call sites worse, not better.
      //
      // Note the fixer is JS-oriented and bails whenever the namespace is used
      // in a type position, which is nearly always in TS — 3 of 165 findings
      // here are autofixable.
      'import/no-namespace': ['error', { ignore: ['@radix-ui/*', 'node:*'] }],

      // Type-only specifiers are marked as such, inline, so one import
      // statement per module stays one statement:
      //   import { useState, type ReactNode } from 'react'
      // Paired with `no-import-type-side-effects`, which promotes the
      // all-types case to a top-level `import type` so bundlers can drop the
      // statement entirely instead of keeping it for its side effects.
      'typescript/consistent-type-imports': [
        'error',
        { prefer: 'type-imports', fixStyle: 'inline-type-imports', disallowTypeAnnotations: true },
      ],
      'typescript/no-import-type-side-effects': 'error',

      // §3.4 — correctness rules worth keeping from the classic presets. Each
      // one names a real bug: a mutated argument that surprises the caller, a
      // `.map` callback that forgets to return, a function that returns a value
      // on one path and `undefined` on another, a shadowed binding read as the
      // outer one.
      'prefer-const': ['error', { destructuring: 'all' }],
      'no-var': 'error',
      // props: true per § 3.4 ("включая свойства") — mutating `arg.foo` is the
      // form that actually surprises callers.
      //
      // The `[Rr]ef$` carve-out is not a softening: writing `.current` on a
      // parameter typed `MutableRefObject` IS that type's entire contract, and a
      // hook that takes a ref in order to fill it has no other way to say so.
      // The name suffix is the narrowest reliable signal, and a write to
      // `x.current` is never the accidental mutation this rule exists to catch.
      'no-param-reassign': ['error', { props: true, ignorePropertyModificationsForRegex: ['[Rr]ef$'] }],
      'array-callback-return': ['error', { allowImplicit: false, checkForEach: true }],
      'eslint-js/consistent-return': 'error',
      'no-shadow': 'error',
      // functions: false — hoisted declarations used above their definition are
      // idiomatic and never a bug; the classes/variables cases are.
      'no-use-before-define': ['error', { functions: false }],
      'default-param-last': 'error',
      // Biome's `complexity/useLiteralKeys` has no type-free twin of its own: the
      // stock `dot-notation` is fine, but its TS variant needs type info, so it
      // lives in ./type-checked instead of costing every repo a TS program.
      'eslint-js/dot-notation': ['error', { allowKeywords: true }],
      'no-redeclare': ['error', { builtinGlobals: false }],
      'no-dupe-class-members': 'error',
      'no-useless-constructor': 'error',
      eqeqeq: ['error', 'smart'],

      // §3.2 — a swallowed error is the single most expensive thing an agent
      // writes. `allowEmptyCatch` was set here until 2026-08-24 on the argument
      // that `catch {}` is a deliberate teardown idiom; the spec rejects that —
      // a logging convention belongs in a local rule (§5.2), not in a blanket
      // exemption that also covers every forgotten branch.
      'no-empty': 'error',

      // §3.1 — the escape hatches around the type checker. `ts-expect-error`
      // survives only with a real explanation; 20 characters is the threshold
      // that rejects "fix later" and "todo".
      'typescript/ban-ts-comment': [
        'error',
        {
          'ts-expect-error': 'allow-with-description',
          'ts-ignore': true,
          'ts-nocheck': true,
          'ts-check': false,
          minimumDescriptionLength: 20,
        },
      ],
      'typescript/no-explicit-any': 'error',
      'typescript/no-non-null-assertion': 'error',
      'typescript/no-empty-object-type': ['error', { allowInterfaces: 'with-single-extends' }],
      'typescript/no-require-imports': 'error',

      // §3.5 — code injection. The one category with no debatable cases.
      'no-eval': 'error',
      'no-new-func': 'error',
      'no-script-url': 'error',

      // `no-console` is intentionally absent: the consuming repos hold ~4 000
      // console call sites between them and treat them as a supported logging
      // channel. Enabling it would bury every other finding. A repo that wants
      // it turns it on locally, scoped to directories it has actually cleaned.
    },
  },

  // Patterns measured to be cheap in Chrome and expensive in WebKit (Safari and
  // the desktop/iOS shells' WKWebView) — see ./rules/webview-performance.js. Tests and
  // stories are not render paths users sit on.
  {
    name: 'flamingo/base/webview-performance',
    files: ['**/*.{js,mjs,jsx,ts,mts,tsx}'],
    ignores: ['**/*.{test,spec}.{js,mjs,jsx,ts,mts,tsx}', '**/__tests__/**', '**/*.stories.{js,jsx,ts,tsx,mdx}'],
    rules: {
      'flamingo/no-inline-style-element': 'error',
      'flamingo/no-whole-store-subscription': 'error',
    },
  },

  // `md:` and `content-md:` in one class string — see ./rules/layout-variants.js.
  {
    name: 'flamingo/base/layout-variants',
    files: ['**/*.{js,mjs,jsx,ts,mts,tsx}'],
    ignores: ['**/*.{test,spec}.{js,mjs,jsx,ts,mts,tsx}', '**/__tests__/**'],
    rules: { 'flamingo/no-mixed-layout-variants': 'error' },
  },

  // A page has breadcrumbs, never a back button — see ./rules/page-back.js. A file that holds a real step inside a window
  // says so in a comment at its top.
  {
    name: 'flamingo/base/page-back',
    files: ['**/*.{jsx,tsx}'],
    ignores: ['**/*.{test,spec}.{jsx,tsx}', '**/__tests__/**'],
    rules: { 'flamingo/no-page-back': 'error' },
  },

  // A class that styles nothing (no Tailwind utility, no stylesheet) — see ./rules/dead-classes.js. An app that
  // defines classes in its own CSS passes its stylesheets as `css` in a later block.
  {
    name: 'flamingo/base/dead-classes',
    files: ['**/*.{js,mjs,jsx,ts,mts,tsx}'],
    ignores: ['**/*.{test,spec}.{js,mjs,jsx,ts,mts,tsx}', '**/__tests__/**', '**/*.stories.{js,jsx,ts,tsx,mdx}'],
    rules: { 'flamingo/no-dead-class': 'error' },
  },

  // A link is followed through the lib's navigation executor only — see ./rules/navigation.js.
  {
    name: 'flamingo/base/navigation',
    files: ['**/*.{js,mjs,jsx,ts,mts,tsx}'],
    ignores: ['**/*.{test,spec}.{js,mjs,jsx,ts,mts,tsx}', '**/__tests__/**'],
    rules: { 'flamingo/no-navigation-fallback': 'error' },
  },

  // A picture's `sizes` and quality come from the lib's image-size table — see ./rules/image-sizes.js. Tests and stories
  // draw no picture a reader waits on.
  {
    name: 'flamingo/base/image-sizes',
    files: ['**/*.{js,mjs,jsx,ts,mts,tsx}'],
    ignores: ['**/*.{test,spec}.{js,mjs,jsx,ts,mts,tsx}', '**/__tests__/**', '**/*.stories.{js,jsx,ts,tsx,mdx}'],
    rules: { 'flamingo/no-ad-hoc-image-size': 'error' },
  },

  // A copy goes through the one clipboard writer (`writeClipboard` / `useCopyToClipboard`) — see ./rules/clipboard.js.
  {
    name: 'flamingo/base/clipboard',
    files: ['**/*.{js,mjs,jsx,ts,mts,tsx}'],
    ignores: ['**/*.{test,spec}.{js,mjs,jsx,ts,mts,tsx}', '**/__tests__/**'],
    rules: { 'flamingo/no-direct-clipboard-write': 'error' },
  },

  // Type declaration files describe other people's shapes; most of the base
  // rules are noise there.
  {
    name: 'flamingo/base/declarations',
    files: ['**/*.d.ts'],
    rules: {
      'typescript/no-explicit-any': 'off',
      'typescript/no-empty-object-type': 'off',
      'no-unused-vars': 'off',
    },
  },

  // A `.cjs` file exists precisely to use `require`. Flagging it is noise, and
  // the TypeScript preset does exactly that by default.
  {
    name: 'flamingo/base/commonjs',
    files: ['**/*.cjs'],
    rules: { 'typescript/no-require-imports': 'off' },
  },

  // Build scripts, config files and tests run in Node and legitimately reach
  // for `require` and throwaway locals.
  {
    name: 'flamingo/base/tooling',
    files: [
      '**/*.config.{js,mjs,cjs,ts,mts,cts}',
      '**/scripts/**/*.{js,mjs,cjs,ts}',
      '**/*.{test,spec}.{js,mjs,cjs,jsx,ts,tsx}',
      '**/__tests__/**/*.{js,mjs,cjs,jsx,ts,tsx}',
    ],
    rules: {
      'typescript/no-require-imports': 'off',
      'typescript/no-explicit-any': 'off',
      'eslint-js/consistent-return': 'off',
    },
  },
];

export default base;
