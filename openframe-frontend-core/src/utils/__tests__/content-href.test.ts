import { describe, expect, it, vi } from 'vitest';
import { type ComposeContentUrl, resolveContentHref } from '../content-href';

const row = { type: 'product_release', slug: 'v1-2-0' };
const URL_OF_ROW = 'https://www.flamingo.run/releases/v1-2-0';

describe('resolveContentHref', () => {
  it('is the address the server answers, naming no platform', () => {
    expect(resolveContentHref(undefined, { ...row, url: URL_OF_ROW })).toEqual({
      href: URL_OF_ROW,
      targetPlatform: null,
    });
  });

  it('is none for a record with no page, never a guessed path', () => {
    expect(resolveContentHref(undefined, { ...row, url: null })).toEqual({ href: '', targetPlatform: null });
  });

  it.each(['javascript:alert(1)', 'data:text/html,x', '//evil.test/x'])('is none for %s, which is no page', url => {
    expect(resolveContentHref(undefined, { ...row, url }).href).toBe('');
    const compose = vi.fn<ComposeContentUrl>(() => ({ href: '/releases/v1-2-0', targetPlatform: null }));
    resolveContentHref(compose, { ...row, url });
    expect(compose.mock.lastCall?.[0]).not.toHaveProperty('externalUrl');
  });

  it("is the host's own rule's answer when it has one", () => {
    const compose = vi.fn<ComposeContentUrl>(() => ({ href: '/releases/v1-2-0', targetPlatform: 'flamingo' }));
    const platforms = [{ name: 'flamingo' }];
    expect(resolveContentHref(compose, { ...row, platforms, url: URL_OF_ROW })).toEqual({
      href: '/releases/v1-2-0',
      targetPlatform: 'flamingo',
    });
    expect(compose).toHaveBeenCalledWith({
      type: 'product_release',
      identifier: 'v1-2-0',
      platforms,
      externalUrl: URL_OF_ROW,
    });
  });
});
