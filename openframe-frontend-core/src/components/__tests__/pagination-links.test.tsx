import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { registerNavigation } from '../../embed-shims/next-navigation';
import { Pagination } from '../pagination';
import { UnifiedPagination } from '../unified-pagination';

const href = (page: number) => (page <= 1 ? '/blog' : `/blog?page=${page}`);

describe('Pagination without page addresses (the behaviour every caller had)', () => {
  it('draws buttons only and changes the page on click', () => {
    const onPageChange = vi.fn<(page: number) => void>();
    render(<Pagination currentPage={2} totalPages={9} onPageChange={onPageChange} />);

    expect(screen.queryAllByRole('link')).toHaveLength(0);
    fireEvent.click(screen.getByRole('button', { name: 'Page 3' }));
    fireEvent.click(screen.getByRole('button', { name: 'Go to next page' }));
    fireEvent.click(screen.getByRole('button', { name: 'Go to previous page' }));
    expect(onPageChange.mock.calls.map(([page]) => page)).toEqual([3, 3, 1]);
    expect(screen.getByRole('button', { name: 'Page 2' }).getAttribute('aria-current')).toBe('page');
  });

  it('disables previous on the first page and next on the last', () => {
    const { rerender } = render(<Pagination currentPage={1} totalPages={3} onPageChange={() => {}} />);
    expect(screen.getByRole('button', { name: 'Go to previous page' })).toHaveProperty('disabled', true);
    rerender(<Pagination currentPage={3} totalPages={3} onPageChange={() => {}} />);
    expect(screen.getByRole('button', { name: 'Go to next page' })).toHaveProperty('disabled', true);
  });
});

describe('Pagination with page addresses', () => {
  it('draws every enabled control as a link to its page, with the same names', () => {
    render(<Pagination currentPage={3} totalPages={9} onPageChange={() => {}} getPageHref={href} />);

    const links: Record<string, string | null> = {};
    for (const link of screen.getAllByRole('link')) {
      links[link.getAttribute('aria-label') ?? ''] = link.getAttribute('href');
    }
    expect(links).toEqual({
      'Go to previous page': '/blog?page=2',
      'Page 1': '/blog',
      'Page 2': '/blog?page=2',
      'Page 3': '/blog?page=3',
      'Page 4': '/blog?page=4',
      'Page 9': '/blog?page=9',
      'Go to next page': '/blog?page=4',
    });
    expect(screen.getByRole('link', { name: 'Page 3' }).getAttribute('aria-current')).toBe('page');
    // The neighbours say which way they lead; a numbered page states no relation.
    expect(screen.getByRole('link', { name: 'Go to previous page' }).getAttribute('rel')).toBe('prev');
    expect(screen.getByRole('link', { name: 'Go to next page' }).getAttribute('rel')).toBe('next');
    expect(screen.getByRole('link', { name: 'Page 4' }).hasAttribute('rel')).toBe(false);
  });

  it('changes the page in place on a plain click and does not navigate', () => {
    const onPageChange = vi.fn();
    render(<Pagination currentPage={3} totalPages={9} onPageChange={onPageChange} getPageHref={href} />);

    const notPrevented = fireEvent.click(screen.getByRole('link', { name: 'Page 4' }));
    expect(notPrevented).toBe(false); // default prevented: the browser does not follow the link
    expect(onPageChange).toHaveBeenCalledWith(4);
  });

  it('leaves a new-tab click to the browser', () => {
    const onPageChange = vi.fn();
    render(<Pagination currentPage={3} totalPages={9} onPageChange={onPageChange} getPageHref={href} />);

    for (const modifier of [{ metaKey: true }, { ctrlKey: true }, { shiftKey: true }, { button: 1 }]) {
      expect(fireEvent.click(screen.getByRole('link', { name: 'Page 4' }), modifier)).toBe(true);
    }
    expect(onPageChange).not.toHaveBeenCalled();
  });

  it('keeps a disabled control a disabled button, never a link to a page that does not exist', () => {
    render(<Pagination currentPage={1} totalPages={3} onPageChange={() => {}} getPageHref={href} />);
    expect(screen.getByRole('button', { name: 'Go to previous page' })).toHaveProperty('disabled', true);
    expect(screen.queryByRole('link', { name: 'Go to previous page' })).toBeNull();
  });

  it('keeps the classes of the button it replaces', () => {
    const { unmount } = render(<Pagination currentPage={3} totalPages={9} onPageChange={() => {}} />);
    const asButton = screen.getByRole('button', { name: 'Page 4' }).className;
    const current = screen.getByRole('button', { name: 'Page 3' }).className;
    unmount();
    render(<Pagination currentPage={3} totalPages={9} onPageChange={() => {}} getPageHref={href} />);
    expect(screen.getByRole('link', { name: 'Page 4' }).className).toBe(asButton);
    expect(screen.getByRole('link', { name: 'Page 3' }).className).toBe(current);
  });
});

describe('UnifiedPagination', () => {
  const at = (path: string, query: string) =>
    registerNavigation({ usePathname: () => path, useSearchParams: () => new URLSearchParams(query) });
  const pushState = vi.fn<History['pushState']>();
  beforeEach(() => {
    pushState.mockReset();
    vi.spyOn(window.history, 'pushState').mockImplementation(pushState);
  });
  const hrefOf = (name: string) => screen.getByRole('link', { name }).getAttribute('href');
  const click = (name: string) => fireEvent.click(screen.getByRole('link', { name }));

  it('puts the page in the address itself: a step Back returns from, and the address its link shows', () => {
    at('/blog', 'tags=guide');
    const { rerender } = render(<UnifiedPagination currentPage={1} totalPages={5} />);
    expect(hrefOf('Page 2')).toBe('/blog?tags=guide&page=2');
    expect(hrefOf('Page 1')).toBe('/blog?tags=guide');

    expect(click('Page 2')).toBe(false); // the browser does not follow the link
    expect(pushState).toHaveBeenLastCalledWith(null, '', '/blog?tags=guide&page=2');

    // The page already shown is no step.
    rerender(<UnifiedPagination currentPage={2} totalPages={5} />);
    click('Page 2');
    expect(pushState).toHaveBeenCalledTimes(1);

    // Page 1 is the list's own address.
    click('Page 1');
    expect(pushState).toHaveBeenLastCalledWith(null, '', '/blog?tags=guide');
  });

  it('keeps the page under the param the list names, and drops what described the page it left', () => {
    at('/revenue', 'env=prod&page=2&month=may&months_page=3');
    render(<UnifiedPagination currentPage={3} totalPages={5} pageParam="months_page" resetParams={['month']} />);
    expect(hrefOf('Page 4')).toBe('/revenue?env=prod&page=2&months_page=4');
    click('Page 1');
    expect(pushState).toHaveBeenLastCalledWith(null, '', '/revenue?env=prod&page=2');
  });

  it('opens the same address through the host for a list the server reads', () => {
    at('/leaderboard', '');
    const navigate = vi.fn();
    render(<UnifiedPagination currentPage={1} totalPages={5} navigate={navigate} />);
    click('Page 2');
    expect(navigate.mock.calls).toEqual([['/leaderboard?page=2']]);
    expect(pushState).not.toHaveBeenCalled();
  });

  it('leaves the address alone for a list that keeps its page in memory', () => {
    at('/devices', 'page=3');
    const onPageChange = vi.fn();
    render(<UnifiedPagination currentPage={1} totalPages={5} onPageChange={onPageChange} />);
    expect(screen.queryAllByRole('link')).toHaveLength(0);
    fireEvent.click(screen.getByRole('button', { name: 'Page 2' }));
    expect(onPageChange).toHaveBeenCalledWith(2);
    expect(pushState).not.toHaveBeenCalled();
  });

  it('renders nothing for a single page, as before', () => {
    const { container } = render(<UnifiedPagination currentPage={1} totalPages={1} />);
    expect(container.innerHTML).toBe('');
  });
});
