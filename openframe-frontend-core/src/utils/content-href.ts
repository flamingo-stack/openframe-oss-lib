/**
 * Where a record's page is, for every surface that links one (the onboarding catalog, product releases, chat cards,
 * source chips, search results). The server answers every record's address (its `url`); nothing here builds one.
 *
 * Whether THIS host has the page itself is not asked here: the one link decision asks it of every address, a record's
 * and a written one alike (`navLinkTarget` → `navigation.ownPage`). A host with a rule of its own for an address (the
 * hub, which shows several sites' content) wires `ChatRuntime.composeContentUrl`; an embedder wires nothing.
 *
 * Pure and server-safe (no React, no browser APIs).
 */

/** Input to a host's own content-href rule. ONE object covers both callers: page views pass `type` + `identifier` (the
 *  slug), chat rows `type` + `identifier` (the primary-key id), and both the record's address as `externalUrl`. */
export interface ComposeContentUrlInput {
  /** The content's CANONICAL documentType (e.g. `'product_release'`, `'blog_post'`). A rail-vocab alias
   *  (`'blog_post_existing'`) is canonicalized by the caller via `canonicalContentRefType` before it reaches the seam:
   *  a host names its pages against the canonical vocabulary, so an alias would miss them. */
  type: string;
  /** Content identifier: the slug from a page view, the primary-key id from a chat row. */
  identifier: string;
  /** Hydrated platform junction from the list APIs, for a rule that places a record by the platform it belongs to. */
  platforms?: Array<{ name?: string }>;
  /** The record's address as the server answers it (a chat row's or a list row's `url`). */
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

/**
 * Where a page view's record opens: by the host's own rule when it wires one, else at the address the server answers.
 * A row with no address is a record of the page it is on, under that page's own path. No platform is named: the link
 * decision then asks whether this host has the page, and goes by the address's origin for the tab.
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
): ComposedContentUrl {
  return composeContentUrl
    ? composeContentUrl({
        type: args.type,
        identifier: args.slug,
        platforms: args.platforms,
        ...(args.url ? { externalUrl: args.url } : {}),
      })
    : { href: args.url || `${args.basePath}/${args.slug}`, targetPlatform: null };
}
