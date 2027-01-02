import { base } from './base.js';
import { reactHooks } from './presets.js';

/**
 * React without Next: Vite/Tauri apps.
 *
 * The hooks rules are the v7 set including the React Compiler-derived correctness rules (set-state-in-effect, refs,
 * purity, immutability), not just rules-of-hooks/exhaustive-deps.
 */
export const react = [
  ...base,
  // Every extension, not just jsx/tsx: hooks live in plain `.ts` files.
  { name: 'flamingo/react', files: ['**/*.{js,jsx,mjs,ts,tsx,mts,cts}'], rules: reactHooks },
  {
    // Off for the reason the same block in ./next gives.
    name: 'flamingo/react/severities',
    files: ['**/*.{js,jsx,mjs,ts,tsx,mts,cts}'],
    rules: { 'react/incompatible-library': 'off' },
  },
];

export default react;
