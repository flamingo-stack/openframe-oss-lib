/**
 * The Help Center header's size is ONE host decision (`HelpCenterTitleSizeProvider`): every Help Center surface reads
 * it with `useHelpCenterTitleSize()` and hands it to `PageLayout`, and no component under `src/components` hard-codes
 * `titleSize="h1"` again. Static on purpose: some of these surfaces need a whole host to render, and a literal that
 * comes back on any of them silently pins the hub's size on OpenFrame.
 */
import { readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

const COMPONENTS = path.resolve(__dirname, '..');

const SURFACES = [
  'docs/doc-viewer.tsx',
  'faq/faq-document-page.tsx',
  'help-center-pages/download-apps-page.tsx',
  'help-center-pages/trust-center-page.tsx',
  'onboarding-guides/onboarding-guide-detail-view.tsx',
  'shared/dev-section/dev-section-page.tsx',
  'shared/legal-document/legal-document-page.tsx',
  'shared/product-release/release-detail-page.tsx',
];

const read = (relative: string) => readFileSync(path.join(COMPONENTS, relative), 'utf8');

/** Every non-test `.ts`/`.tsx` source under `dir`. */
function sources(dir: string): string[] {
  return readdirSync(dir).flatMap(name => {
    const full = path.join(dir, name);
    if (statSync(full).isDirectory()) return name === '__tests__' ? [] : sources(full);
    return /\.tsx?$/.test(name) && !/\.(test|spec|stories)\.tsx?$/.test(name) ? [full] : [];
  });
}

/** A line that is comment prose (JSDoc `*` or `//`), not code. */
const isComment = (line: string) => /^\s*(\*|\/\/|\/\*)/.test(line);

describe('Help Center title size: one host decision', () => {
  it.each(SURFACES)('%s reads the size from the provider and hands it to PageLayout', file => {
    const source = read(file);
    expect(source).toMatch(
      /import \{ useHelpCenterTitleSize \} from '(\.\.\/)+contexts\/help-center-title-size-context';/,
    );
    expect(source).toMatch(/const titleSize = useHelpCenterTitleSize\(\);/);
    expect(source).toContain('titleSize={titleSize}');
  });

  it('no component under src/components hard-codes titleSize="h1" outside comments', () => {
    const offenders = sources(COMPONENTS).flatMap(file =>
      readFileSync(file, 'utf8')
        .split('\n')
        .map((line, index) => ({ line, at: `${path.relative(COMPONENTS, file)}:${index + 1}` }))
        .filter(({ line }) => line.includes('titleSize="h1"') && !isComment(line))
        .map(({ at }) => at),
    );
    expect(offenders).toEqual([]);
  });
});
