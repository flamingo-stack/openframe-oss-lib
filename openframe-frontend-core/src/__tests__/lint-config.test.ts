/** No list of paths in the lint config may go stale in silence: a block's dead path is refused, the typed files are tsconfig's. */
import { existsSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterAll, describe, expect, it } from 'vitest';
import { defineLint } from '../../oxlint-config/define.js';
import { typeCheckedIn } from '../../oxlint-config/type-checked.js';
import { exports } from '../../package.json';

const root = mkdtempSync(join(tmpdir(), 'lint-config-'));
afterAll(() => rmSync(root, { recursive: true, force: true }));
writeFileSync(join(root, 'here.ts'), '');

const rules = { 'no-var': 'off' };

describe('defineLint', () => {
  it('refuses a block that names a file which is gone, and says which', () => {
    const blocks = [{ files: ['here.ts', 'src/moved.ts'], rules }];
    expect(() => defineLint({ root, blocks })).toThrow('src/moved.ts');
    expect(() => defineLint({ root, blocks: [{ files: ['**/*.ts'], ignores: ['gone.ts'], rules }] })).toThrow(
      'gone.ts',
    );
  });

  it('takes a file that is there, and a pattern whatever it matches', () => {
    const files = ['here.ts', 'nowhere/**/*.ts', '*.{a,b}', '.storybook/main.@(js|ts)'];
    expect(defineLint({ root, blocks: [{ files, rules }] }).overrides).toHaveLength(1);
  });
});

describe('typeCheckedIn', () => {
  it('reads the files of the project from its tsconfig', () => {
    const tsconfig = join(root, 'tsconfig.json');
    writeFileSync(
      tsconfig,
      JSON.stringify({
        include: ['src/**/*', 'app', '**/*.ts', 'lib/**', '**', 'types/*'],
        exclude: ['node_modules', 'src/stories/**'],
      }),
    );
    for (const block of typeCheckedIn(tsconfig)) {
      expect(block.files).toEqual([
        'src/**/*.{ts,tsx,mts,cts}',
        'app/**/*.{ts,tsx,mts,cts}',
        '**/*.ts',
        'lib/**/*.{ts,tsx,mts,cts}',
        '**/*.{ts,tsx,mts,cts}',
        'types/*.{ts,tsx,mts,cts}',
      ]);
      expect(block.ignores).toEqual(['node_modules/**', 'src/stories/**']);
    }
  });
});

it('exports only config files that are there', () => {
  const targets = Object.entries(exports).filter(([name]) => /^\.\/(oxlint|eslint|prettier)-config/.test(name));
  expect(targets.length).toBeGreaterThan(10);
  expect(targets.filter(([, file]) => !existsSync(String(file)))).toEqual([]);
});
