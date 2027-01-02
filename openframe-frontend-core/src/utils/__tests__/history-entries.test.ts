import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  entriesBehind,
  entriesFromHere,
  entryUrl,
  historyEntries,
  pageOf,
  subscribeToHistory,
} from '../history-entries';

const BASE = 'https://tenant.example/';

/** What identifies a page in history, shared by the page's Back and the header's crumbs. */
describe('history entries', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('names a page by its path and its id: a trailing slash and its own params do not change it', () => {
    const page = (url: string) => {
      const parsed = entryUrl(url, BASE);
      if (!parsed) throw new Error(`Not a URL: ${url}`);
      return pageOf(parsed);
    };
    expect(page('/devices/details/?id=1&tab=logs')).toBe(page('/devices/details?id=1'));
    expect(page('/devices/details?id=1')).not.toBe(page('/devices/details?id=2'));
    expect(page('/devices/?page=3')).toBe('/devices?');
  });

  it('names a page by another param when its record opens on its list own path', () => {
    const page = (url: string) => pageOf(new URL(url, BASE), 'story');
    expect(page('/admin/stories?story=1')).not.toBe(page('/admin/stories'));
    expect(page('/admin/stories?page=2')).toBe(page('/admin/stories'));
  });

  it('reads no URL from an entry that has none or does not parse', () => {
    expect(entryUrl(null)).toBeNull();
    expect(entryUrl('not a url')).toBeNull();
    expect(entryUrl('/devices', BASE)?.pathname).toBe('/devices');
  });

  it('lists the entries and the current index where the Navigation API is, none where it is missing', () => {
    expect(historyEntries()).toBeNull();
    const entries = [{ url: `${BASE}devices` }, { url: `${BASE}devices/details?id=1` }];
    vi.stubGlobal('navigation', { currentEntry: { index: 1 }, entries: () => entries });
    expect(historyEntries()).toEqual({ entries, index: 1 });
  });

  describe('the walk back', () => {
    const at = (...urls: (string | null)[]) => ({
      entries: urls.map(url => ({ url: url && new URL(url, BASE).href })),
      index: urls.length - 1,
    });
    const seen = (walk: Iterable<{ url: URL; steps: number }>) =>
      [...walk].map(({ url, steps }) => [url.pathname, steps]);

    it('starts at the page on screen, or right behind it', () => {
      const history = at('/devices', '/customers', '/tickets');
      expect(seen(entriesFromHere(history, BASE))).toEqual([
        ['/tickets', 0],
        ['/customers', 1],
        ['/devices', 2],
      ]);
      expect(seen(entriesBehind(history, BASE))).toEqual([
        ['/customers', 1],
        ['/devices', 2],
      ]);
    });

    it('says which entries behind show the page on screen', () => {
      const history = at('/devices?id=2', '/devices?id=1', '/devices?id=1&page=2');
      expect([...entriesBehind(history, BASE)].map(({ isHere }) => isHere)).toEqual([true, false]);
    });

    it.each([
      ['cannot be read', null],
      ["is another site's", 'https://elsewhere.example/devices'],
    ])('ends at an entry that %s', (_name, url) => {
      const history = at('/devices', url, '/customers', '/tickets');
      expect(seen(entriesBehind(history, BASE))).toEqual([['/customers', 1]]);
    });

    it('is empty when the page on screen cannot be read', () => {
      expect(seen(entriesFromHere(at('/devices', null), BASE))).toEqual([]);
      expect(seen(entriesFromHere({ entries: [], index: 0 }, BASE))).toEqual([]);
    });
  });

  it('says when the current entry changes: by the Navigation API, else by Back and Forward', () => {
    const onChange = vi.fn();
    const undo = subscribeToHistory(onChange);
    window.dispatchEvent(new PopStateEvent('popstate'));
    expect(onChange).toHaveBeenCalledTimes(1);
    undo();
    window.dispatchEvent(new PopStateEvent('popstate'));
    expect(onChange).toHaveBeenCalledTimes(1);

    const navigation = new EventTarget();
    vi.stubGlobal('navigation', navigation);
    const undoApi = subscribeToHistory(onChange);
    navigation.dispatchEvent(new Event('currententrychange'));
    window.dispatchEvent(new PopStateEvent('popstate'));
    expect(onChange).toHaveBeenCalledTimes(2);
    undoApi();
    navigation.dispatchEvent(new Event('currententrychange'));
    expect(onChange).toHaveBeenCalledTimes(2);
  });
});
