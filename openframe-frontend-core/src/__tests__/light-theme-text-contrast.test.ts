/**
 * The yellow text utilities are readable in the light theme (WCAG AA, 4.5:1), and stay the plain token in the dark one
 * and as a fill: `textColor` in tailwind.config.ts mixes in `--text-shade` of black (ods-colors.css).
 */
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import postcss from 'postcss';
import tailwindcss from 'tailwindcss';
import { beforeAll, describe, expect, it } from 'vitest';
import config from '../../tailwind.config';

const tokens = postcss.parse(readFileSync(resolve(__dirname, '../styles/ods-colors.css'), 'utf8'));

/** A token as the theme's scope class states it. */
function token(theme: 'dark' | 'light', name: string): string {
  let value = '';
  tokens.walkRules(rule => {
    if (rule.selectors.includes(`.theme-${theme}`)) rule.walkDecls(name, decl => void (value = decl.value));
  });
  if (!value) throw new Error(`${name} is not stated for the ${theme} theme`);
  return value;
}

const channels = (hex: string) => [1, 3, 5].map(i => Number.parseInt(hex.slice(i, i + 2), 16) / 255);
const luminance = (rgb: number[]) => {
  const [r, g, b] = rgb.map(c => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
const contrast = (a: number[], b: number[]) => {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
};

let css = '';
beforeAll(async () => {
  const raw =
    '<i class="text-ods-accent text-ods-link text-ods-warning text-ods-open-yellow text-ods-current bg-ods-accent text-ods-error text-ods-accent/50"></i>';
  const result = await postcss([tailwindcss({ ...config, content: [{ raw, extension: 'html' }] })]).process(
    '@tailwind utilities;',
    { from: undefined },
  );
  css = result.css;
});
const ruleOf = (className: string) => css.split(`.${className} {`)[1]?.split('}')[0] ?? '';

it('text on an always-dark ground is a shade no theme changes', () => {
  const declared: Record<string, string[]> = {};
  tokens.walkDecls(/^--/, decl => void (declared[decl.prop] ??= []).push(decl.value));
  expect(declared['--color-text-on-dark']).toEqual(['var(--ods-system-greys-light)']);
  expect(declared['--ods-system-greys-light']).toEqual([declared['--ods-system-greys-white'][0]]);
});

describe('yellow text', () => {
  it.each(['--ods-open-yellow-base', '--ods-attention-yellow-warning'])('%s is readable on a light page', name => {
    const shade = Number.parseFloat(token('light', '--text-shade')) / 100;
    const text = channels(token('light', name)).map(c => c * (1 - shade));
    expect(contrast(text, channels(token('light', '--ods-system-greys-background')))).toBeGreaterThanOrEqual(4.5);
  });

  it('is the plain token in the dark theme', () => {
    expect(token('dark', '--text-shade')).toBe('0%');
  });

  it.each(['accent', 'link', 'warning', 'open-yellow', 'current'])('text-ods-%s takes the shade', name => {
    expect(ruleOf(`text-ods-${name}`)).toContain('black var(--text-shade)');
  });

  it('leaves fills and the other colours alone, and keeps the opacity modifier', () => {
    expect(ruleOf('bg-ods-accent')).toMatch(/var\(--color-accent-primary\)/);
    expect(ruleOf('bg-ods-accent') + ruleOf('text-ods-error')).not.toContain('--text-shade');
    expect(ruleOf('text-ods-accent\\/50')).toContain('calc(0.5 * 100%)');
  });
});
