import { base } from './base.js';
import { nextRecommended, reactHooks } from './presets.js';

/** Next.js applications: `base` plus the Next, React, accessibility and import rules. */
export const next = [
  ...base,
  {
    name: 'flamingo/next/recommended',
    files: ['**/*.{js,jsx,mjs,ts,tsx,mts,cts}'],
    rules: { ...nextRecommended, ...reactHooks },
  },

  {
    name: 'flamingo/next',
    files: ['**/*.{js,jsx,mjs,ts,tsx,mts,cts}'],
    rules: {
      // Off since 2026-08-25. This is not a defect report — it is React
      // Compiler telling you it declined to memoize a component because a
      // third-party hook (`useReactTable`) returns functions it cannot prove
      // stable. There is no edit that clears it short of dropping the library,
      // so at `error` it is a permanent baseline entry that never shrinks, and
      // §2.6 rules out anything that reports a missed optimisation rather than
      // a bug. The correctness half of the react-hooks v7 family (refs,
      // purity, set-state-in-effect, immutability) stays at `error`.
      'react/incompatible-library': 'off',

      // Off since 2026-08-24. Apostrophes and quotes in user-facing copy: every
      // hit is a false positive on a string a designer wrote, and the fix
      // (`&apos;`) makes the source harder to read than the problem it solves.
      // Revisit if the repos ever render untrusted copy through JSX text.
      'react/no-unescaped-entities': 'off',

      // The react-hooks v7 correctness family (set-state-in-effect, refs,
      // purity, immutability, preserve-manual-memoization, static-components)
      // is left at the plugin's own `error`. Across the four repos these fire
      // 828 times and every sample inspected was a genuine render-correctness
      // bug — 78% of all blocking findings, and the single strongest argument
      // for linting with the React Compiler's rules.
    },
  },
];

export default next;
