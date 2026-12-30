import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { executeNavigationImperative } from '../../../chat/utils/execute-navigation';
import { ListSearchBar, type ListSearchBarProps } from '../list-search-bar';

vi.mock('../../../chat/utils/execute-navigation', async importOriginal => ({
  ...(await importOriginal<object>()),
  executeNavigationImperative: vi.fn(),
}));

interface Answer {
  names: string[];
}
const onSearch = vi.fn();
const fetchMock = vi.fn<typeof fetch>();
const bar = (props: Partial<ListSearchBarProps<Answer>> = {}) => (
  <ListSearchBar<Answer> placeholder="Search" search="" onSearch={onSearch} {...props} />
);
const SUGGEST: ListSearchBarProps<Answer>['suggest'] = {
  urlOf: (words, limit) => `/api/items?q=${words}&limit=${limit}`,
  itemsOf: ({ names }) =>
    names.map(name => ({ sourceId: `record://blog_post/${name}`, title: name, href: `/items/${name}` })),
  emptyText: 'No item found',
};
const field = () => screen.getByRole('textbox');
const type = (value: string) => fireEvent.change(field(), { target: { value } });

beforeEach(() => {
  vi.clearAllMocks();
  fetchMock.mockImplementation(() => Promise.resolve(Response.json({ names: ['one', 'two'] })));
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

describe("a list's search bar", () => {
  it('searches on Enter, trimmed, and takes the search off as soon as the field is empty', () => {
    render(bar());
    type(' two words ');
    expect(onSearch).not.toHaveBeenCalled();
    fireEvent.keyDown(field(), { key: 'Enter' });
    expect(onSearch).toHaveBeenLastCalledWith('two words');
    type('');
    expect(onSearch).toHaveBeenLastCalledWith('');
  });

  it('shows a search applied elsewhere, and keeps what is being typed otherwise', () => {
    const { rerender } = render(bar({ search: 'first' }));
    expect(field()).toHaveValue('first');
    type('being typed');
    rerender(bar({ search: 'first' }));
    expect(field()).toHaveValue('being typed');
    rerender(bar({ search: '' }));
    expect(field()).toHaveValue('');
  });

  it('asks for nothing and offers nothing without suggestions', async () => {
    render(bar());
    type('something');
    await new Promise(resolve => setTimeout(resolve, 400));
    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument();
  });

  it("offers the list's own first results, each opening where its card leads, in a new tab when asked", async () => {
    render(bar({ suggest: SUGGEST }));
    type('on');
    const options = await screen.findAllByRole('option');
    expect(String(fetchMock.mock.calls[0][0])).toBe('/api/items?q=on&limit=5');
    fireEvent.click(options[1]);
    expect(vi.mocked(executeNavigationImperative)).toHaveBeenLastCalledWith(
      expect.objectContaining({ href: '/items/two', clickedForNewTab: false }),
    );
    type('one');
    fireEvent.click((await screen.findAllByRole('option'))[0], { metaKey: true });
    expect(vi.mocked(executeNavigationImperative)).toHaveBeenLastCalledWith(
      expect.objectContaining({ href: '/items/one', clickedForNewTab: true }),
    );
    expect(onSearch).not.toHaveBeenCalled();
  });

  it('says when there is none', async () => {
    fetchMock.mockImplementation(() => Promise.resolve(Response.json({ names: [] })));
    render(bar({ suggest: SUGGEST }));
    type('zz');
    expect(await screen.findByText('No item found')).toBeInTheDocument();
  });
});
