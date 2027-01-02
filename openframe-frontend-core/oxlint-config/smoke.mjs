#!/usr/bin/env node
/**
 * Plants mistakes and checks that the shared lint config reports every one of them.
 *
 * A lint config fails silently: a rule that no longer runs looks exactly like clean code. Oxlint calls its support for
 * JavaScript plugins alpha and keeps it out of its version promises, and this package's own rules are such plugins, so an
 * upgrade has to show that each plugin still reports. Run it after any change here or to an `oxlint*` version.
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readdirSync, realpathSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

import { flamingoPlugin } from './plugin.js';

const require = createRequire(import.meta.url);

/** Every layer is importable from the package: an app that cannot reach one gets an error about `exports`, not about lint. */
const { exports } = require('../package.json');
const INTERNAL = ['as-errors.js', 'define.js'];
const unexported = readdirSync(new URL('.', import.meta.url))
  .filter(file => file.endsWith('.js') && !INTERNAL.includes(file))
  .filter(file => exports[`./oxlint-config/${file.slice(0, -3)}`] !== `./oxlint-config/${file}`);
if (unexported.length) {
  console.error(`lint config: package.json exports no entry for ${unexported.join(', ')}`);
  process.exitCode = 1;
}

/** One file per case: its code, and the rules that have to report it. */
const PLANTED = {
  'src/page.tsx': [
    `import b from './b';
import { useEffect, useRef, useState } from 'react';
import * as everything from './c';
import { missing } from 'a-package-nobody-declared';
let never = 1;
var old = eval('1');
export function Page({ name, rows }: { name: string; rows: any }) {
  const ref = useRef(0);
  const [value, setValue] = useState(0);
  useEffect(() => { setValue(rows.length); }, []);
  ref.current = value;
  if (name == 'x') return <a href="/y">{rows.map((r: string) => <i>{r}</i>)}</a>;
  return <div role="checkbox"><style>{name}</style><img src={name} /><form className="bg-not-a-class" /></div>;
}
export const used = [b, everything, missing, never, old];
`,
    [
      'eslint(eqeqeq)',
      'eslint(no-eval)',
      'eslint(no-var)',
      'eslint(prefer-const)',
      'flamingo(no-dead-class)',
      'flamingo(no-inline-style-element)',
      'import(no-namespace)',
      'import-js(no-extraneous-dependencies)',
      'jsx-a11y(role-has-required-aria-props)',
      'next(no-html-link-for-pages)',
      'next(no-img-element)',
      'perfectionist(sort-imports)',
      'react(jsx-key)',
      'react(refs)',
      'react(set-state-in-effect)',
      'react-hooks(exhaustive-deps)',
      'typescript(no-explicit-any)',
    ],
  ],
  'src/own-rules.tsx': [
    `import * as Popover from '@radix-ui/react-popover';
import { executeNavigation, Image, usePanelStore } from './d';
import { c } from './c';
export function Panel({ go }: { go: (href: string) => void }) {
  const panel = usePanelStore();
  executeNavigation('/x', { fallbackNavigate: go });
  return (
    <form className="md:p-4 content-md:p-6">
      <a href="https://example.com">{panel.name}</a>
      <Image src="/x.png" alt="" sizes="100vw" />
      <Panel backButton={go} />
      <Popover.Portal />
    </form>
  );
}
export { c };
`,
    [
      'flamingo(no-ad-hoc-image-size)',
      'flamingo(no-mixed-layout-variants)',
      'flamingo(no-navigation-fallback)',
      'flamingo(no-page-back)',
      'flamingo(no-raw-anchor)',
      'flamingo(no-raw-form)',
      'flamingo(no-re-export)',
      'flamingo(no-whole-store-subscription)',
      'flamingo(popup-portal-container)',
    ],
  ],
  'src/plain.ts': [
    `/* eslint-disable */
import unused from './b';
import { total } from './total-min';
export function both(flag: boolean) {
  if (flag) return 1;
}
export const go = () => { window.location.assign('about'); };
export const copy = (text: string) => navigator.clipboard.writeText(text);
export const read = (row: { name: string }) => [row['name'], total];
`,
    [
      'eslint(no-unused-vars)',
      'eslint-js(consistent-return)',
      'flamingo(no-direct-clipboard-write)',
      'flamingo(disable-says-why)',
      'flamingo(no-unread-file)',
      'next-js(no-location-assign-relative-destination)',
      'typescript(dot-notation)',
    ],
  ],
  'src/typed.ts': [
    `declare const loose: any;
export async function late() { start(); }
export function start() { late(); return loose.a.b; }
`,
    ['typescript(no-floating-promises)', 'typescript(no-unsafe-member-access)', 'typescript(require-await)'],
  ],
  'src/relay.tsx': [
    "import { graphql, useFragment } from 'react-relay';\nexport function Row({ row }: { row: never }) {\n" +
      '  useFragment(graphql`fragment relay_row on Row { name }`, row);\n  return null;\n}\n',
    ['relay(unused-fields)'],
  ],
  'src/page.test.tsx': [
    `import { render } from '@testing-library/react';
import { expect, it } from 'vitest';
it('says nothing', () => { render(<p />); });
it('reads the markup', () => { const { container } = render(<p />); expect(container.querySelector('p')).toBeTruthy(); });
`,
    ['testing-library(no-container)', 'testing-library(no-node-access)', 'vitest(expect-expect)'],
  ],
  'src/Row.stories.tsx': [`export const Row = {};\n`, ['storybook(default-exports)']],
};

const OWN_RULES = Object.keys(flamingoPlugin.rules);
const expected = new Set(Object.values(PLANTED).flatMap(([, rules]) => rules));
const unplanted = OWN_RULES.filter(rule => !expected.has(`flamingo(${rule})`));
if (unplanted.length) {
  console.error(`lint config: no mistake is planted for ${unplanted.map(rule => `flamingo/${rule}`).join(', ')}`);
  process.exitCode = 1;
}

const packageRoot = fileURLToPath(new URL('..', import.meta.url));

// Outside the package: a lint of the package that runs beside this one would read the planted files. Oxlint finds its type
// checker through the linked node_modules.
const dir = realpathSync(mkdtempSync(join(tmpdir(), 'planted-lint-')));
symlinkSync(join(packageRoot, 'node_modules'), join(dir, 'node_modules'));
try {
  const write = (file, text) => {
    mkdirSync(dirname(join(dir, file)), { recursive: true });
    writeFileSync(join(dir, file), text);
  };
  for (const [file, [code]] of Object.entries(PLANTED)) write(file, code);
  write('src/b.ts', 'const b = 1;\nexport default b;\n');
  write('src/total-min.ts', 'export const total = 1;\n');
  write('src/c.ts', 'export const c = 1;\n');
  write(
    'src/d.ts',
    'export declare const executeNavigation: any;\nexport declare const Image: any;\nexport declare const usePanelStore: any;\n',
  );
  write('app/y/page.tsx', 'export default function Page() {\n  return null;\n}\n');
  write('package.json', '{ "name": "planted", "type": "module" }\n');
  write(
    'tsconfig.json',
    JSON.stringify({
      compilerOptions: { strict: true, jsx: 'react-jsx', module: 'esnext', moduleResolution: 'bundler' },
    }),
  );
  const layer = name => JSON.stringify(new URL(`./${name}.js`, import.meta.url).href);
  write(
    'oxlint.config.mjs',
    `import { defineLint } from ${layer('define')};
import next from ${layer('next')};
import relay from ${layer('relay')};
import storybook from ${layer('storybook')};
import tests, { testSettings } from ${layer('tests')};
import typeChecked from ${layer('type-checked')};
// Some of this package's own rules are turned on by the repository that wants them, not by a layer.
const own = { files: ['src/**/*.{ts,tsx}'], rules: ${JSON.stringify(Object.fromEntries(OWN_RULES.map(rule => [`flamingo/${rule}`, 'error'])))} };
export default defineLint({ blocks: [own, ...next, ...relay, ...storybook, ...tests, ...typeChecked], settings: testSettings, typeAware: true });
`,
  );

  const oxlint = join(dirname(require.resolve('oxlint/package.json')), 'bin', 'oxlint');
  let output;
  try {
    output = execFileSync(process.execPath, [oxlint, '-c', 'oxlint.config.mjs', '-f', 'json', 'src'], { cwd: dir });
  } catch (error) {
    output = error.stdout; // Findings end the run with 1, which is what is expected here.
  }
  let diagnostics;
  try {
    ({ diagnostics } = JSON.parse(output.toString()));
  } catch {
    throw new Error(`oxlint did not run:\n${output}`);
  }
  const silent = Object.entries(PLANTED).flatMap(([file, [, rules]]) => {
    const reported = new Set(diagnostics.filter(d => d.filename === file).map(d => d.code));
    return rules.filter(rule => !reported.has(rule)).map(rule => `${file}: ${rule}`);
  });
  if (silent.length) {
    console.error(`lint config: ${silent.length} planted mistakes were not reported:\n  ${silent.join('\n  ')}`);
    process.exitCode = 1;
  } else {
    const count = Object.values(PLANTED).reduce((sum, [, rules]) => sum + rules.length, 0);
    console.log(`lint config: all ${count} planted mistakes were reported`);
  }
} finally {
  rmSync(dir, { recursive: true, force: true });
}
