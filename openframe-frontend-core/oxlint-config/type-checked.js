import { readFileSync } from 'node:fs';

/**
 * Type-aware rules. **Required**, not optional — lint-spec §2.4.
 *
 * Kept as a separate layer only because it needs a tsconfig that covers the
 * linted files; every consumer must spread it.
 *
 * ## Why an explicit list and not `strictTypeChecked`
 *
 * Measured on this library (1 361 files): the full `strictTypeChecked` preset
 * reports **5 528 errors**, but its four most expensive rules are ones the spec
 * never asks for — `no-confusing-void-expression` (632),
 * `no-deprecated` (604), `restrict-template-expressions` (455),
 * `no-unnecessary-condition` (433). The set below is what §3.1, §3.2, §3.4 and
 * §3.5 actually require: ~1 451 findings, 26% of the preset's cost. §5.1 says
 * it in general — take a smaller base and add rules explicitly.
 *
 * `defineLint({ typeAware: true })` turns them on; they need the `oxlint-tsgolint` package, which holds TypeScript 7.
 */
export const typeChecked = [
  {
    name: 'flamingo/type-checked',
    files: ['**/*.{ts,mts,cts,tsx}'],
    rules: {
      // §3.2 — asynchrony. The highest-yield block in the whole spec: 117
      // findings here against 1 338 for §3.1 below, and every one is a lost
      // `await`, i.e. a race an agent wrote without noticing.
      'typescript/no-floating-promises': 'error',
      'typescript/no-misused-promises': ['error', { checksVoidReturn: { attributes: false } }],
      'typescript/await-thenable': 'error',
      'typescript/require-await': 'error',
      // 'in-try-catch', never a flat ban: `return await` inside try/catch is
      // what keeps the frame in the stack trace. §4 lists the flat ban as a
      // known mistake.
      'typescript/return-await': ['error', 'in-try-catch'],
      'typescript/switch-exhaustiveness-check': ['error', { considerDefaultExhaustiveForUnions: true }],
      'eslint-js/require-atomic-updates': 'error',

      // §3.1 — the unsafe family, taken whole. Half of it is useless: closing
      // `any` while leaving `!` just moves the escape route, and the spec says
      // so explicitly.
      'typescript/no-unsafe-assignment': 'error',
      'typescript/no-unsafe-member-access': 'error',
      'typescript/no-unsafe-argument': 'error',
      'typescript/no-unsafe-call': 'error',
      'typescript/no-unsafe-return': 'error',
      'typescript/no-unnecessary-type-assertion': 'error',
      'typescript/use-unknown-in-catch-callback-variable': 'error',

      // §3.5 — the type-aware half of the injection set.
      'no-implied-eval': 'off',
      'typescript/no-implied-eval': 'error',

      // §3.4 — full Biome `useLiteralKeys` parity; the TS-aware variant also
      // flags `obj['literal']` against a typed index signature.
      'eslint-js/dot-notation': 'off',
      'typescript/dot-notation': 'error',
    },
  },
];

const TYPESCRIPT = '{ts,tsx,mts,cts}';

/**
 * These rules for the files of the TypeScript project `tsconfig` (its path, plain JSON) describes, and no others: a file
 * outside the project has no types to ask about. tsconfig.json is the one place that says which files those are.
 */
export function typeCheckedIn(tsconfig) {
  const { include = ['**/*'], exclude = [] } = JSON.parse(readFileSync(tsconfig, 'utf8'));
  // `.next` is a folder and `next-env.d.ts` a file: what follows a leading dot is a name, not an extension.
  const isFile = path => /[^/]\.\w+$/.test(path);
  const files = include
    .map(path => path.replace(/(^|\/)\*\*$/, '$1**/*')) // `src/**` is every file under it, as `src/**/*` is
    .map(path => (isFile(path) ? path : path.endsWith('*') ? `${path}.${TYPESCRIPT}` : `${path}/**/*.${TYPESCRIPT}`));
  const ignores = exclude.map(path => (path.includes('*') || isFile(path) ? path : `${path}/**`));
  return typeChecked.map(block => ({ ...block, files, ignores, fromTsconfig: true }));
}

export default typeChecked;
