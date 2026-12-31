import { afterEach, describe, expect, it, vi } from 'vitest';
import { entryUrl, historyEntries, pageOf } from '../history-entries';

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
});
