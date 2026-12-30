import { readdirSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { ArticleDetailLayout, PageShell } from '../article-detail-layout';
import { PageContainer } from '../page-container';
import { ARTICLE_FRAME_WIDTH_CLASS, PAGE_SHELL_WIDTH_CLASS, SITE_FRAME_WIDTH_CLASS } from '../site-frame';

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
    expect(screen.getByText('article')).toHaveClass(ARTICLE_FRAME_WIDTH_CLASS, 'mx-auto');
    expect(screen.getByText('section')).toHaveClass(SITE_FRAME_WIDTH_CLASS, 'mx-auto');
  });

  it('is the only page width: no component states one of its own', () => {
    const own = sources.filter(
      path =>
        !path.endsWith('layout/site-frame.ts') &&
        /max-w-\[(1920|1360|1280|1200)px\]/.test(readFileSync(join(SRC, path), 'utf8')),
    );
    expect(own).toEqual([]);
  });
});
