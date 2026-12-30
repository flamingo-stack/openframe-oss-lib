import { readdirSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import {
  PAGE_SHELL_WIDTH_CLASS,
  SITE_FRAME_WIDTH_CLASS,
  SITE_INSET_END_CLASS,
  SITE_INSET_START_CLASS,
} from '../../../utils/site-frame';
import { ArticleDetailLayout, PageShell } from '../article-detail-layout';
import { PageContainer } from '../page-container';

const SRC = resolve(__dirname, '../../..');

/** Every component source, without its stories and tests. */
const sources = readdirSync(SRC, { recursive: true, encoding: 'utf8' }).filter(
  path => /\.tsx?$/.test(path) && !/__tests__|\.stories\.|\.test\.|^stories\//.test(path),
);

describe('the page frame', () => {
  it('is what the page shell, an article and a section stand in', () => {
    render(<PageShell>page</PageShell>);
    render(<ArticleDetailLayout>article</ArticleDetailLayout>);
    render(<PageContainer as="section">section</PageContainer>);
    expect(screen.getByText('page')).toHaveClass(PAGE_SHELL_WIDTH_CLASS, 'mx-auto');
    expect(screen.getByText('article')).toHaveClass(SITE_FRAME_WIDTH_CLASS, 'mx-auto');
    expect(screen.getByText('section')).toHaveClass(SITE_FRAME_WIDTH_CLASS, 'mx-auto');
  });

  it('insets a block that runs to the edges by the same column, from lg up', () => {
    for (const inset of [SITE_INSET_START_CLASS, SITE_INSET_END_CLASS]) {
      expect(inset).toMatch(/^lg:p[lr]-/);
      expect(inset).toContain('var(--site-content-width)');
    }
  });

  it('is one width, said once in the styles', () => {
    const styles = readdirSync(join(SRC, 'styles')).filter(name => name.endsWith('.css'));
    const stated = styles.flatMap(name =>
      [...readFileSync(join(SRC, 'styles', name), 'utf8').matchAll(/--site-content-width:\s*([^;]+);/g)].map(m => m[1]),
    );
    expect(stated).toEqual(['1440px']);
  });

  it('is the only page width: no component states one of its own, the column or an inset to it', () => {
    const own = sources.filter(
      path =>
        !path.endsWith('utils/site-frame.ts') &&
        /max-w-\[(calc\()?(1920|1760|1440|1360|1280|1200)px|--site-content-width/.test(
          readFileSync(join(SRC, path), 'utf8'),
        ),
    );
    expect(own).toEqual([]);
  });
});
