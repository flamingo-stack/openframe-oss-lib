/** No list of paths in the lint config can go stale: a block never names one file, and the typed files are tsconfig's. */
import { existsSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterAll, describe, expect, it } from 'vitest';
import { defineLint } from '../../oxlint-config/define.js';
import typeChecked, { typeCheckedIn } from '../../oxlint-config/type-checked.js';
import { exports } from '../../package.json';

const root = mkdtempSync(join(tmpdir(), 'lint-config-'));
afterAll(() => rmSync(root, { recursive: true, force: true }));

const rules = { 'no-var': 'off' };

describe('defineLint', () => {
  it('refuses a block that names one file, and says which', () => {
    expect(() => defineLint({ blocks: [{ files: ['**/*.ts', 'src/one.ts'], rules }] })).toThrow('src/one.ts');
    expect(() => defineLint({ blocks: [{ files: ['**/*.ts'], ignores: ['two.ts'], rules }] })).toThrow('two.ts');
  });

  it('takes a pattern, whatever it matches', () => {
    const files = ['nowhere/**/*.ts', '*.{a,b}', '.storybook/main.@(js|ts)'];
    expect(defineLint({ blocks: [{ files, rules }] }).overrides).toHaveLength(1);
  });
});

describe('typeCheckedIn', () => {
  it('reads the files of the project from its tsconfig', () => {
    const tsconfig = join(root, 'tsconfig.json');
    writeFileSync(
      tsconfig,
      JSON.stringify({
        include: ['src/**/*', 'app', '**/*.ts', 'lib/**', '**', 'types/*', '.storybook', 'next-env.d.ts'],
        exclude: ['node_modules', 'src/stories/**', '.next', '../outside', 'build.config.ts'],
      }),
    );
    const blocks = typeCheckedIn(tsconfig);
    expect(blocks).toHaveLength(typeChecked.length);
    expect(blocks.length).toBeGreaterThan(0);
    expect(() => defineLint({ blocks })).not.toThrow();
    for (const block of blocks) {
      expect(block.files).toEqual([
        'src/**/*.{ts,tsx,mts,cts}',
        'app/**/*.{ts,tsx,mts,cts}',
        '**/*.ts',
        'lib/**/*.{ts,tsx,mts,cts}',
        '**/*.{ts,tsx,mts,cts}',
        'types/*.{ts,tsx,mts,cts}',
        '.storybook/**/*.{ts,tsx,mts,cts}',
        'next-env.d.ts',
      ]);
      expect(block.ignores).toEqual([
        'node_modules/**',
        'src/stories/**',
        '.next/**',
        '../outside/**',
        'build.config.ts',
      ]);
    }
  });
});

it('exports only config files that are there', () => {
  const targets = Object.entries(exports).filter(([name]) => /^\.\/(oxlint|eslint|prettier)-config/.test(name));
  expect(targets.length).toBeGreaterThan(10);
  expect(targets.filter(([, file]) => !existsSync(String(file)))).toEqual([]);
});
