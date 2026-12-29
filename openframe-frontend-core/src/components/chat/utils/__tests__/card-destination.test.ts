/**
 * The server answers every record's url, and that is where its card and its chip open, whoever carries it. A host with a
 * rule of its own for an address (the hub) answers another: one for every card type, and `hostRoute` is true only for a
 * relative route it claimed. The rule here is the shape the hub wires; its own suite pins the real one.
 */

import { describe, expect, it } from 'vitest';
import { platformOfUrl } from '../../../../platform-domains';
import type { ComposeContentUrl } from '../../../../utils/content-href';
import { buildListUrl } from '../../../../utils/list-url';
import { DOC_TABLE_TYPES } from '../../../../utils/source-grouping';
import type { ChatRef } from '../../chat-ref.types';
import { CHAT_CARD_REGISTRY } from '../../entity-cards/dispatch';
import { resolveCardDestination } from '../card-destination';
import { stripSameOriginToPath } from '../chat-nav-resolution';
import { resolveSourceRowCTA, type SourceRowContext } from '../source-row-cta';

const FLAMINGO = 'https://www.flamingo.run';

/** A record with only its identity, as a card mounts it before its row loads. */
const bare = (type: string, id: string): ChatRef => ({ type, id, title: id, url: null });

/** Ref-only types: nothing exists server-side to fetch, so nothing to open. */
const REF_ONLY = new Set(['deleted_data', 'video']);
const TYPES = Object.keys(CHAT_CARD_REGISTRY).filter(type => !REF_ONLY.has(type));

/** The url the one server rule answers for a record of `type`. A doc's id is its tree path. */
const answerOf = (type: string): { id: string; url: string } => {
  const isDoc = (DOC_TABLE_TYPES as readonly string[]).includes(type);
  const id = isDoc ? 'guides/getting-started/install.md' : '42';
  return { id, url: `${FLAMINGO}/${type}/${id}` };
};

/** The hub: its own platform relative, any other verbatim. */
const hubCompose: ComposeContentUrl = ({ externalUrl }) => {
  if (!externalUrl) return { href: '', targetPlatform: null };
  const owner = platformOfUrl(externalUrl);
  return owner === 'flamingo'
    ? { href: new URL(externalUrl).pathname, targetPlatform: 'flamingo' }
    : { href: externalUrl, targetPlatform: owner };
};

describe('resolveCardDestination: the server contract', () => {
  const ctx: SourceRowContext = {};

  it('covers the whole registry', () => {
    expect(TYPES.length).toBeGreaterThan(40);
    for (const type of REF_ONLY) expect(Object.keys(CHAT_CARD_REGISTRY)).toContain(type);
  });

  it.each(TYPES)('%s: the url on the source part and the url on the row are one destination', type => {
    const { id, url } = answerOf(type);
    expect(CHAT_CARD_REGISTRY[type].contentRefType, 'a linkable card type must be fetchable').toBeTruthy();
    expect(buildListUrl(CHAT_CARD_REGISTRY[type].contentRefType ?? '', ['1']), 'and have a list endpoint').toBeTruthy();
    const onRef = resolveCardDestination({ chatRef: { ...bare(type, id), url }, ctx });
    const onRow = resolveCardDestination({ chatRef: bare(type, id), item: { url }, ctx });
    expect(onRef).toEqual({ url, targetPlatform: null, path: null, hostRoute: false });
    expect(onRow).toEqual(onRef);
  });

  it.each([...REF_ONLY])('%s is ref-only: no row to fetch', type => {
    expect(CHAT_CARD_REGISTRY[type].contentRefType).toBeFalsy();
  });

  it("the ref's own url wins over the fetched row", () => {
    const chatRef = { ...bare('financial_kpi', 'k-1'), url: `${FLAMINGO}/admin/financials` };
    const out = resolveCardDestination({ chatRef, item: { url: 'https://elsewhere.test/x' }, ctx });
    expect(out.url).toBe(`${FLAMINGO}/admin/financials`);
  });

  it('a record with no url has no destination, before its row loads and after', () => {
    expect(resolveCardDestination({ chatRef: bare('onboarding_guide', 'g'), ctx }).url).toBeNull();
    expect(resolveCardDestination({ chatRef: bare('faq', '7'), item: { id: 7 }, ctx }).url).toBeNull();
    expect(
      resolveCardDestination({ chatRef: bare('hubspot_ticket_anon', '1'), item: { url: null }, ctx }).url,
    ).toBeNull();
  });

  it('refuses an unsafe url', () => {
    const out = resolveCardDestination({
      chatRef: bare('financial_kpi', 'k-1'),
      item: { url: 'javascript:alert(1)' },
      ctx,
    });
    expect(out).toMatchObject({ url: null, hostRoute: false });
  });
});

describe.each([
  ['the hub', { composeContentUrl: hubCompose }],
  ['an embedder', {}],
])('resolveCardDestination: chip and card on %s', (_host, ctx: SourceRowContext) => {
  it.each(TYPES)('%s: one href, on the ref and on the row', type => {
    const { id, url } = answerOf(type);
    const chip = resolveSourceRowCTA(
      { documentType: type, id, title: 'T', externalUrl: url, targetPlatform: platformOfUrl(url) },
      ctx,
    );
    const onRef = resolveCardDestination({ chatRef: { ...bare(type, id), url }, ctx });
    const onRow = resolveCardDestination({ chatRef: bare(type, id), item: { url }, ctx });
    expect(chip.href).toBeTruthy();
    expect(onRef.url).toBe(chip.href);
    expect(onRow.url).toBe(chip.href);
    expect(onRef.targetPlatform).toBe(chip.targetPlatform);
    // A relative href out of the composer can only be a route the host claimed.
    expect(onRef.hostRoute).toBe(!/^https?:/.test(chip.href ?? ''));
    expect(onRow.hostRoute).toBe(onRef.hostRoute);
  });
});

describe('resolveCardDestination: what a host claims', () => {
  it("the hub's own platform stays on the preview: relative, the host's route", () => {
    const url = `${FLAMINGO}/blog/a`;
    expect(stripSameOriginToPath('/blog/a')).toBe('/blog/a');
    const out = resolveCardDestination({
      chatRef: { ...bare('blog_post', '1'), url },
      ctx: { composeContentUrl: hubCompose },
    });
    expect(out).toMatchObject({ url: '/blog/a', targetPlatform: 'flamingo', hostRoute: true });
  });
});
