import { describe, expect, it } from 'vitest';
import type { ChatRuntime } from '../../../../contexts/chat-runtime-context';
import { ownRouteOf } from '../../../../utils/own-routes';
import type { SearchResult } from '../../../ui/search-input';
import { resolveSearchResultAction } from '../resolve-search-result-action';

const HUB = 'https://www.flamingo.run';

/** The Help Center's own pages, under `/help-center`. */
const ownPage = (href: string) =>
  ownRouteOf(href, {
    '/onboarding-guides/:slug': slug => `/help-center/onboarding-guides/${slug}`,
    '/bug-fixes-and-enhancements': '/help-center/bug-fixes',
  });

/** A chat runtime in `mode`, for the `openframe` source. */
const runtimeIn = (mode: 'host' | 'embed'): ChatRuntime =>
  ({ navigation: { mode, defaultContentOrigin: HUB, ownPage }, source: 'openframe' }) as unknown as ChatRuntime;

/** A row for a guide the hub owns, shaped like `mapRecordSearchResults` emits. */
const guideRow: SearchResult = {
  id: 'onboarding-guides/deploy-first-device',
  title: 'Deploy your first device',
  path: 'onboarding-guides/deploy-first-device',
  metadata: {
    url: `${HUB}/onboarding-guides/deploy-first-device`,
    sourceId: 'record://onboarding_guide/guide-123',
  },
};

describe('resolveSearchResultAction', () => {
  it("no runtime → the server's url verbatim, the lib's default rule (another origin → new tab)", () => {
    expect(resolveSearchResultAction(guideRow, 'openframe', null)).toEqual({
      kind: 'navigate-new-tab',
      href: `${HUB}/onboarding-guides/deploy-first-device`,
      targetPlatform: 'flamingo',
    });
  });

  it('a page the host has → its own route, in this tab', () => {
    expect(resolveSearchResultAction(guideRow, 'openframe', runtimeIn('host'))).toEqual({
      kind: 'navigate-same-tab',
      href: '/help-center/onboarding-guides/deploy-first-device',
      targetPlatform: null,
      hostRoute: true,
    });
  });

  it("the host's own page stays same-tab even in embed mode", () => {
    // `decideNewTab` forces new-tab under embed; an in-app path must not be
    // handed to window.open — the short-circuit runs before that decision.
    expect(resolveSearchResultAction(guideRow, 'openframe', runtimeIn('embed'))).toEqual({
      kind: 'navigate-same-tab',
      href: '/help-center/onboarding-guides/deploy-first-device',
      targetPlatform: null,
      hostRoute: true,
    });
  });

  it("a record inside a list → the host's list, opened at it", () => {
    const row: SearchResult = {
      id: 'delivery-1',
      title: 'Fix the thing',
      metadata: {
        url: `${HUB}/bug-fixes-and-enhancements?search=abc123`,
        sourceId: 'record://delivery_item/abc123',
      },
    };
    expect(resolveSearchResultAction(row, 'openframe', runtimeIn('host'))).toEqual({
      kind: 'navigate-same-tab',
      href: '/help-center/bug-fixes?search=abc123',
      targetPlatform: null,
      hostRoute: true,
    });
  });

  it('a page the host has not → the server address, in a new tab, naming no platform', () => {
    const row: SearchResult = {
      id: 'blog-1',
      title: 'Hello',
      metadata: {
        url: `${HUB}/blog/hello`,
        sourceId: 'record://blog_post/blog-1',
      },
    };
    expect(resolveSearchResultAction(row, 'openframe', runtimeIn('host'))).toEqual({
      kind: 'navigate-new-tab',
      href: `${HUB}/blog/hello`,
      targetPlatform: null,
    });
  });

  it('a row naming no record → its url, by the same rule', () => {
    const row: SearchResult = {
      id: 'x',
      title: 'Untyped',
      metadata: { url: `${HUB}/somewhere` },
    };
    expect(resolveSearchResultAction(row, 'openframe', runtimeIn('host'))).toEqual({
      kind: 'navigate-new-tab',
      href: `${HUB}/somewhere`,
      targetPlatform: null,
    });
  });

  it('no url → ask-ai / noop fallbacks', () => {
    expect(
      resolveSearchResultAction(
        {
          id: 'cap-1',
          title: 'Cap Table',
          metadata: { sourceId: 'record://cap_table/row-9' },
        },
        'company-hub',
        runtimeIn('host'),
      ),
    ).toEqual({
      kind: 'ask-ai',
      detail: {
        source: 'company-hub',
        ref: { type: 'cap_table', id: 'row-9', title: 'Cap Table', url: null },
      },
    });

    expect(resolveSearchResultAction({ id: 'empty', title: 'Empty' }, 'openframe', runtimeIn('host'))).toEqual({
      kind: 'noop',
    });
  });
});
