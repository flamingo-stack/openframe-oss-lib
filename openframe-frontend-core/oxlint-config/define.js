import { existsSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);

/**
 * The plugins that are JavaScript: this package's own rules, and the ones with no built-in version. Oxlint runs them
 * with the ESLint API. Each is named by its file, because Oxlint looks a bare name up from the config that uses it,
 * and an app does not install what this package does.
 *
 * `eslint-js` holds ESLint's own rules for the few Oxlint has not written yet; `next-js` and `import-js` are the
 * original plugins of `nextjs` and `import`, for one rule each.
 */
const JS_PLUGINS = {
  flamingo: () => fileURLToPath(new URL('./plugin.js', import.meta.url)),
  'eslint-js': () => require.resolve('oxlint-plugin-eslint'),
  'import-js': () => require.resolve('eslint-plugin-import'),
  'next-js': () => require.resolve('@next/eslint-plugin-next'),
  perfectionist: () => require.resolve('eslint-plugin-perfectionist'),
  relay: () => require.resolve('eslint-plugin-relay'),
  storybook: () => fileURLToPath(import.meta.resolve('eslint-plugin-storybook')),
  'testing-library': () => require.resolve('eslint-plugin-testing-library'),
};

/** Oxlint's built-in plugins that hold a rule of these layers. A plugin turns nothing on: a block does. */
const BUILT_IN_PLUGINS = ['typescript', 'import', 'react', 'jsx-a11y', 'nextjs', 'vitest'];

const ruleNames = blocks => blocks.flatMap(block => Object.keys(block.rules ?? {}));
const namespaceOf = rule => (rule.includes('/') ? rule.slice(0, rule.indexOf('/')) : null);

/**
 * A file pattern as Oxlint reads it. It knows `{a,b}` and not the `@(a|b)` some plugins write, and a pattern it does not
 * know matches nothing, in silence: the block's rules would never run.
 */
function glob(pattern) {
  const known = pattern.replace(/@\(([^()]*)\)/g, (_, options) => `{${options.split('|').join(',')}}`);
  if (/[@!?*+]\(.*\|/.test(known)) throw new Error(`lint config: Oxlint cannot read the pattern ${pattern}`);
  return known;
}

/** The paths of `blocks` that name one file which is not there: moved, renamed or deleted since the block was written. */
function deadPaths(blocks, root) {
  const named = blocks
    .flatMap(({ files, ignores = [] }) => [...files, ...ignores])
    .filter(path => !/[*{]|@\(/.test(path));
  return [...new Set(named)].filter(path => !existsSync(join(root, path)));
}

/**
 * An Oxlint config from an ordered list of blocks, each `{ name, files, ignores, rules }`: a later block wins over an
 * earlier one for the files both match, whoever wrote it. Oxlint applies `overrides` in exactly that order and its
 * top-level `rules` before all of them, so every block becomes an override and nothing is top level.
 *
 *   blocks         the layers of this package (`...next`, `...tests`) and the app's own blocks, in order.
 *   root           the config's own folder (`import.meta.dirname`). A block that names a file which is not there is refused.
 *   ignores        committed files no rule reads, such as generated ones. What git ignores is never read, so a build
 *                  folder is named in `.gitignore` and nowhere else.
 *   settings       plugin settings. Oxlint has them once for the whole run, never per block.
 *   jsPlugins      the app's own rules, `{ <name>: <file> }`.
 *   typeAware      turns on the rules that need types (`./type-checked`).
 *   maxWarnings    how many warnings still pass. Shared rules are never warnings.
 *   inlineDisables whether `eslint-disable` comments count. Off: a finding is fixed, or carried by a named block that
 *                  states its reason.
 *
 * @param {{ blocks: any[], root?: string, ignores?: string[], settings?: object, jsPlugins?: Record<string, string>,
 *   typeAware?: boolean, maxWarnings?: number, inlineDisables?: boolean }} config
 */
export function defineLint({
  blocks,
  root,
  ignores = [],
  settings = {},
  jsPlugins = {},
  typeAware = false,
  maxWarnings,
  inlineDisables = false,
}) {
  const used = new Set(ruleNames(blocks).map(namespaceOf));
  const known = new Set([null, ...BUILT_IN_PLUGINS, ...Object.keys(JS_PLUGINS), ...Object.keys(jsPlugins)]);
  const unknown = [...used].filter(name => !known.has(name));
  if (unknown.length) throw new Error(`lint config: no plugin for ${unknown.map(name => `${name}/*`).join(', ')}`);
  const dead = root ? deadPaths(blocks, root) : [];
  if (dead.length)
    throw new Error(`lint config: these files are gone, take them off or name the new path: ${dead.join(', ')}`);
  return {
    plugins: BUILT_IN_PLUGINS,
    jsPlugins: [
      ...Object.entries(JS_PLUGINS).flatMap(([name, file]) => (used.has(name) ? [{ name, specifier: file() }] : [])),
      ...Object.entries(jsPlugins).map(([name, specifier]) => ({ name, specifier })),
    ],
    // A rule runs because a block names it, never because a release of Oxlint moved it into a category.
    categories: { correctness: 'off' },
    env: { builtin: true, browser: true, node: true },
    settings,
    options: {
      ...(typeAware ? { typeAware } : {}),
      ...(maxWarnings === undefined ? {} : { maxWarnings }),
      reportUnusedDisableDirectives: inlineDisables ? 'warn' : 'error',
      respectEslintDisableDirectives: inlineDisables,
    },
    ignorePatterns: ignores,
    overrides: blocks
      .filter(block => block.rules)
      .map(({ files, ignores: except, rules }) => ({
        files: files.map(glob),
        ...(except ? { excludeFiles: except.map(glob) } : {}),
        rules,
      })),
  };
}
