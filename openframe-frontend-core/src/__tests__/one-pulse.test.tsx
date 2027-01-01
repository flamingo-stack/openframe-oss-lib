/* oxlint-disable testing-library/no-container, testing-library/no-node-access -- A loading state is aria-hidden
 * skeleton shapes: what is under test is that the shapes are there (the skeleton surface) and that one surface never
 * pulses inside another, which `screen` cannot reach. */
/**
 * ONE pulse in the library: `animate-pulse` is written only in `skeleton-surface.ts` (`SKELETON_SURFACE_CLASS`
 * for a loading shape, `LIVE_PULSE_CLASS` for a live indicator), no animation duration is set by hand, and a
 * skeleton never pulses inside another one.
 */
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { render } from '@testing-library/react';
import postcss from 'postcss';
import tailwindcss from 'tailwindcss';
import { describe, expect, it } from 'vitest';
import config from '../../tailwind.config';
import { UnifiedSkeleton } from '../components/loading/unified-skeleton';
import { NavigationSidebarGroupedSkeleton } from '../components/navigation/navigation-sidebar-grouped';
import { TextHold } from '../components/ui/layout-hold';
import {
  LIVE_PULSE_CLASS,
  SKELETON_SURFACE_CLASS,
  SKELETON_SURFACE_UTILITIES,
} from '../components/ui/skeleton-surface';

const SRC = join(__dirname, '..');

/** The CSS the preset builds for `classes`, as one flat string. */
async function cssOf(classes: string) {
  const result = await postcss([
    tailwindcss({ ...config, content: [{ raw: `<div class="${classes}"></div>`, extension: 'html' }], safelist: [] }),
  ]).process('@tailwind components; @tailwind utilities;', { from: undefined });
  return result.css.replace(/\s+/g, ' ');
}
const OWNER = join('components', 'ui', 'skeleton-surface.ts');

function sourceFiles(dir: string): string[] {
  return readdirSync(dir).flatMap(name => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return name === '__tests__' || name === 'node_modules' ? [] : sourceFiles(path);
    return /\.(tsx?|css)$/.test(name) ? [path] : [];
  });
}

describe('one pulse', () => {
  const files = sourceFiles(SRC).map(path => ({ path: relative(SRC, path), text: readFileSync(path, 'utf8') }));

  it('writes `animate-pulse` only in skeleton-surface.ts', () => {
    const offenders = files
      .filter(f => f.path !== OWNER && /(?<![\w-])animate-pulse(?![\w-])/.test(f.text))
      .map(f => f.path);
    expect(offenders).toEqual([]);
  });

  it('sets no pulse timing of its own', () => {
    const offenders = files
      .filter(f => /animate-\[pulse|animation:\s*pulse\s|['"]pulse\s+\d/.test(f.text))
      .map(f => f.path);
    expect(offenders).toEqual([]);
  });

  it('both pulses are the same animation, and reduced motion stops both', async () => {
    expect(LIVE_PULSE_CLASS).toBe('animate-pulse motion-reduce:animate-none');
    expect(SKELETON_SURFACE_UTILITIES).toContain('animate-pulse');
    const surface = await cssOf(SKELETON_SURFACE_CLASS);
    const live = await cssOf(LIVE_PULSE_CLASS);
    const pulse = /animation: (pulse [^;}]*[^;} ])/;
    expect(surface.match(pulse)?.[1]).toBe(live.match(pulse)?.[1]);
    expect(surface).toContain('@keyframes pulse');
    expect(surface).toMatch(/@media \(prefers-reduced-motion: reduce\) \{ \.ods-skeleton \{ animation: none;? \}/);
  });

  it('draws a surface with one class, and a utility beside it still wins', async () => {
    expect(SKELETON_SURFACE_CLASS).toBe('ods-skeleton');
    const css = await cssOf(`${SKELETON_SURFACE_CLASS} bg-transparent animate-none`);
    expect(css).toMatch(/\.ods-skeleton \{[^}]*background-color: [^}]*var\(--color-bg-skeleton\)/);
    // Components come before utilities, so the caller's utility is the later rule of the same weight.
    expect(css.indexOf('.ods-skeleton {')).toBeLessThan(css.indexOf('.bg-transparent {'));
    expect(css.indexOf('.ods-skeleton {')).toBeLessThan(css.indexOf('.animate-none {'));
  });

  it('times no skeleton surface by a transition: `duration-*` sets the pulse duration too', () => {
    // tailwindcss-animate makes `duration-*` set `animation-duration` beside the
    // transition's, so a fade class on a skeleton runs its pulse at the fade's speed.
    const { container } = render(<NavigationSidebarGroupedSkeleton />);
    const surfaces = [...container.querySelectorAll('.ods-skeleton')];
    expect(surfaces.length).toBeGreaterThan(1);
    for (const surface of surfaces) expect(surface.className).not.toMatch(/(?:^|\s)duration-/);
  });

  it('a surface stops the pulse of every surface inside it', async () => {
    expect(await cssOf(SKELETON_SURFACE_CLASS)).toContain('.ods-skeleton .ods-skeleton { animation: none');
    const { container } = render(
      <TextHold>
        words <UnifiedSkeleton as="span" className="w-8" />
      </TextHold>,
    );
    const surfaces = container.querySelectorAll('.ods-skeleton');
    expect(surfaces).toHaveLength(2);
    // The inner one is a descendant of a surface, which `.ods-skeleton .ods-skeleton` reaches.
    expect(surfaces[1]?.parentElement?.closest('.ods-skeleton')).toBe(surfaces[0]);
  });

  it('draws no block skeleton inside a <p> (the parser would split the paragraph)', () => {
    const paragraph = /<p\b[^>]*>((?:(?!<\/p>)[\s\S]){0,400}?)<\/p>/g;
    const block =
      /<(TextLineSkeleton|TextSkeleton\.\w+|UnifiedSkeleton|MediaSkeleton\.\w+|InteractiveSkeleton\.\w+|div)\b(?![^>]*as="span")/;
    const offenders = files
      .filter(f => f.path.endsWith('.tsx'))
      .filter(f => [...f.text.matchAll(paragraph)].some(m => block.test(m[1] ?? '')))
      .map(f => f.path);
    expect(offenders).toEqual([]);
  });

  it('a skeleton takes no children', () => {
    // @ts-expect-error a skeleton is a shape, never a frame
    const element = <UnifiedSkeleton>inside</UnifiedSkeleton>;
    expect(element).toBeTruthy();
  });
});
