/**
 * The SINGLE content-href authority for every embeddable surface: the `ChatRuntime.composeContentUrl` seam. Page views
 * (onboarding catalog and detail, product releases) AND chat surfaces (entity cards, source chips, search results) all
 * resolve a content link through this one function, so a given content type lands in the SAME place wherever it is
 * rendered.
 *
 * The server answers every record's address (its `url`); a composer only decides whether this host has a page of its
 * own for the record. ONE composer for a host that embeds the hub's content, `makeEmbedderComposeContentUrl`; the hub
 * wires its own (cross-platform topology) to the same seam. Pure and server-safe (no React, no browser APIs).
 *
 *   composeContentUrl: makeEmbedderComposeContentUrl({
 *     contentOrigin: HUB_PUBLIC_ORIGIN,
 *     routes: { '/onboarding-guides/:slug': slug => `/guides/${slug}`, '/knowledge-base/*': path => `/docs/${path}` },
 *   })
 */

import { platformOfUrl } from '../platform-domains';
import { TRUST_CENTER_PAGE_PATH } from '../types/trust-center';
import { buildTicketOpenHref, DEV_SECTION_PARAM_KEYS, DEV_SECTION_PATHS } from './dev-sections/dev-section-param-keys';
import { docRoutePath } from './doc-path-utils';
import { faqItemAnchor } from './faq-anchor';
import { canonicalContentRefType } from './list-url';
import { type OwnRoutes, ownRouteOfPath } from './own-routes';
import { SECURITY_STORY_BASE_PATH } from './security-story-url';

/** Input to the unified content-href seam. ONE object covers both callers:
 *  page views pass `type` + `identifier` (the slug); chat rows pass `type` +
 *  `identifier` (the primary-key id) + `externalUrl` (the canonical hub URL,
 *  from which the slug is recovered for in-app routing). */
export interface ComposeContentUrlInput {
  /** The content's CANONICAL documentType (e.g. `'product_release'`, `'blog_post'`). A rail-vocab alias
   *  (`'blog_post_existing'`) is canonicalized by the caller via `canonicalContentRefType` before it reaches the seam:
   *  a host names its pages against the canonical vocabulary, so an alias would miss them. */
  type: string;
  /** Content identifier. Page views pass the slug; chat rows pass the
   *  primary-key id (the slug is recovered from `externalUrl` when hosted). */
  identifier: string;
  /** Path segment when there is no `externalUrl` to recover the slug from: a doc's tree path, which
   *  `resolveSourceRowCTA` passes for a doc row with no url. `identifier` must stay the primary key (that is what
   *  `overrides` deep-link on), hence a separate field rather than overloading it. */
  slug?: string | null;
  /** Hydrated platform junction from the list APIs, for a composer that places a record by the platform it belongs to
   *  (the hub's). The embedder composer reads the server's address instead. */
  platforms?: Array<{ name?: string }>;
  /** The record's address as the server answers it (a chat row's or a list row's `url`). A record the host has a page
   *  for opens there; any other opens this address verbatim (authoritative). */
  externalUrl?: string | null;
  /** Platform that owns `externalUrl` (chat rows), for a composer that places a record by platform (the hub's). */
  targetPlatform?: string | null;
}

/** What the seam resolves a content reference to. */
export interface ComposedContentUrl {
  href: string;
  targetPlatform: string | null;
}

/** The unified `composeContentUrl` seam shape on `ChatRuntime`. ALWAYS returns
 *  a tuple (never null) — the seam type is non-nullable and callers read
 *  `.href` unconditionally. */
export type ComposeContentUrl = (input: ComposeContentUrlInput) => ComposedContentUrl;

/** The last segment of a detail page's address (`https://hub/releases/my-release` → `my-release`): the record's slug.
 *  Null for an address of one segment or none (a list page), and for a malformed one. */
export function detailSlugOf(url: string): string | null {
  try {
    // Resolve against a dummy base so relative inputs parse too.
    const segments = new URL(url, 'https://_.local').pathname.split('/').filter(Boolean);
    return segments.length > 1 ? segments[segments.length - 1] : null;
  } catch {
    return null;
  }
}

const searched = (path: string) => (id: string) => `${path}?${DEV_SECTION_PARAM_KEYS.search}=${encodeURIComponent(id)}`;
const under = (path: string) => (slug: string) => `${path}/${encodeURIComponent(slug)}`;
const ticket = (id: string) => buildTicketOpenHref(DEV_SECTION_PATHS.tickets, id);

/** A record opened by its id inside a list or a page: the page's path on our sites, opened at the record. */
const PATH_BY_ID: Readonly<Record<string, (id: string) => string>> = {
  roadmap_item: searched(DEV_SECTION_PATHS.roadmap),
  delivery_item: searched(DEV_SECTION_PATHS.delivery),
  faq: id => `/faqs#${faqItemAnchor(id)}`,
  hubspot_ticket: ticket,
  hubspot_ticket_self: ticket,
  trust_center: () => TRUST_CENTER_PAGE_PATH,
};

/** A record with a page of its own, for a page view that has its slug and no address. */
const PATH_BY_SLUG: Readonly<Record<string, (slug: string) => string>> = {
  onboarding_guide: under(DEV_SECTION_PATHS.onboarding),
  product_release: under(DEV_SECTION_PATHS.releases),
  security_advisory: under(SECURITY_STORY_BASE_PATH),
};

const entryOf = <T>(table: Readonly<Record<string, T>>, key: string): T | undefined =>
  Object.prototype.hasOwnProperty.call(table, key) ? table[key] : undefined;

/** The path of a record's page on our sites: by its type for the ones above, else the one its address names. */
function pathOfRecord(
  { type: rawType, identifier, slug, externalUrl }: ComposeContentUrlInput,
  contentOrigin: string,
): string | null {
  // A stray alias (`blog_post_existing`) must not miss the host's pages: the canonicalizer `buildListUrl` uses.
  const type = canonicalContentRefType(rawType);
  const byId = entryOf(PATH_BY_ID, type);
  if (byId) return byId(identifier);
  // A doc's id is its tree path, which the address's last segment would lose.
  if (type === 'markdown') return docRoutePath('/knowledge-base', slug?.trim() || identifier);
  const bySlug = entryOf(PATH_BY_SLUG, type);
  if (bySlug) return bySlug((externalUrl && detailSlugOf(externalUrl)) || slug?.trim() || identifier);
  if (!externalUrl || !(platformOfUrl(externalUrl) || externalUrl.startsWith(`${contentOrigin}/`))) return null;
  const { pathname, search, hash } = new URL(externalUrl);
  return `${pathname}${search}${hash}`;
}

/**
 * THE composer of a host that embeds the hub's content (the OpenFrame app's Help Center, the embedding example): a record
 * the host has a page for (`OwnRoutes`) opens there (a relative route, so it soft-navigates and stays on the host in
 * every mode); every other record opens the address the server answers, on the hub, in a new tab (`targetPlatform: null`:
 * an embedder is never a hub platform, so the tab decision is the origin's).
 */
export function makeEmbedderComposeContentUrl({
  contentOrigin,
  routes,
}: {
  /** The hub's public origin, for a record the server gave no address. */
  contentOrigin: string;
  routes: OwnRoutes;
}): ComposeContentUrl {
  return input => {
    const path = pathOfRecord(input, contentOrigin);
    // A record with neither a page here nor an address has no page of its own: the hub, never a guessed path.
    const href =
      (path && ownRouteOfPath(path, routes, platformOfUrl(input.externalUrl))) || input.externalUrl || contentOrigin;
    return { href, targetPlatform: null };
  };
}

/**
 * Default href shape when `runtime.composeContentUrl` is NOT wired
 * (single-platform embedders without cross-platform topology). Shared by
 * every catalog/detail view that composes a content link (onboarding guides,
 * product releases, …) so the no-composer fallback has ONE source — both
 * views pass their `basePath`-derived shape through here.
 */
export function buildDefaultHref(basePath: string, slug: string): { href: string; targetPlatform: string | null } {
  return { href: `${basePath}/${slug}`, targetPlatform: null };
}

/**
 * Resolve a content link via the host's `composeContentUrl` when wired, else the
 * same-origin `buildDefaultHref` fallback — the exact ternary every catalog/detail page
 * VIEW repeated. Centralizes the `composeContentUrl` input shape + the fallback in one
 * place so a future input-shape change lands once, not per view.
 */
export function resolveContentHref(
  composeContentUrl: ComposeContentUrl | undefined,
  args: {
    type: string;
    slug: string;
    basePath: string;
    platforms?: ComposeContentUrlInput['platforms'];
    /** The record's address as the server answers it (a list row's `url`), the same the chat's cards open. */
    url?: string | null;
  },
): { href: string; targetPlatform: string | null } {
  return composeContentUrl
    ? composeContentUrl({
        type: args.type,
        identifier: args.slug,
        platforms: args.platforms,
        ...(args.url ? { externalUrl: args.url } : {}),
      })
    : buildDefaultHref(args.basePath, args.slug);
}
