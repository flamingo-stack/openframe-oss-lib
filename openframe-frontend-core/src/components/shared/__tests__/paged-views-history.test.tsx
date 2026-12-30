import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { mockPush, mockReplace, setMockSearchParams } from '../../../../vitest.setup';
import type { ProductReleaseListResponse } from '../../../types/product-release';
import { ProductReleasesView } from '../product-release/product-releases-view';
import { STORY } from '../security-story/__tests__/fixtures';
import { SecurityStoriesView } from '../security-story/security-stories-view';

const RELEASES = {
  data: [{ id: 1, slug: 'v1', title: 'First', version: '1.0', summary: '', release_date: '2026-01-01' }],
  count: 60,
} as unknown as ProductReleaseListResponse;

const pushState = vi.spyOn(window.history, 'pushState');
afterEach(() => setMockSearchParams(new URLSearchParams()));

describe('a shared list', () => {
  it.each([
    ['stories', <SecurityStoriesView key="stories" initialData={{ data: [STORY], count: 60 }} />],
    ['releases', <ProductReleasesView key="releases" initialData={RELEASES} />],
  ])('leaves turning the %s to the pager, which keeps the search', (_, view) => {
    setMockSearchParams(new URLSearchParams('search=mail'));
    pushState.mockClear();
    render(view);
    fireEvent.click(screen.getByRole('link', { name: 'Page 2' }));
    expect(pushState.mock.calls).toEqual([[null, '', '/?search=mail&page=2']]);
    expect(mockPush).not.toHaveBeenCalled();
    expect(mockReplace).not.toHaveBeenCalled();
  });
});
