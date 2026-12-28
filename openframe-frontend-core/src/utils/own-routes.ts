/**
 * Where a page of our sites lives on THIS host. A host that mounts some of those pages at addresses of its own (the
 * OpenFrame app under `/help-center`, an embedder) declares them once, as its router would: the path a page has on our
 * sites, and its own route for it.
 *
 *   const ROUTES: OwnRoutes = {
 *     '/roadmap': '/help-center/roadmap',
 *     '/releases/:slug': slug => `/help-center/releases/detail?slug=${encodeURIComponent(slug)}`,
 *     '/knowledge-base/*': path => `/docs/${path}`,
 *   };
 *
 * The lib knows no page: it only matches an address to what the host declares, whichever of our sites the address names.
 * A page the host does not declare is not here, and its link keeps the address it has. Both questions a link asks read
 * the one table: a written address (`navigation.ownPage`) and a record (`makeEmbedderComposeContentUrl`).
 *
 * Pure and server-safe.
 */

import { type PlatformDomainKey, platformOfUrl } from '../platform-domains';
import { docRoutePath } from './doc-path-utils';

/**
 * The path on our sites → this host's route for it. The path is exact, or ends in `:name` (one segment, a record's slug)
 * or in `*` (a tree, the docs). It may name query parameters the address must have (`/roadmap-and-releases?tab=delivery`,
 * a page that is a tab there); the path that names the most of them wins. The route is an address, or a function of what
 * the last part matched (a slug as text, a tree's path encoded as an address carries it) and of the site the address
 * names (null for a record the server gave no address). It may answer null: this host has not that one, as for a page each
 * site writes for itself (the FAQs).
 */
export type OwnRoutes = Readonly<
  Record<`/${string}`, string | ((matched: string, site: PlatformDomainKey | null) => string | null)>
>;

/** Files and feeds beside the pages (`/stories/rss.xml`): no record's slug. */
const FILE = /\.(xml|json|txt|pdf)$/i;

/** The path's segments as text; null for an escape that is not valid (`%E0%A4%A`), which would throw. */
function segmentsOf(pathname: string): string[] | null {
  try {
    return pathname.split('/').filter(Boolean).map(decodeURIComponent);
  } catch {
    return null;
  }
}

/** What the pattern's last part matched ('' for an exact path), or null when the path is not the pattern's. */
function matchPath(pattern: string, segments: string[]): string | null {
  const parts = pattern.split('/').filter(Boolean);
  const last = parts[parts.length - 1] ?? '';
  const open = last === '*' || last.startsWith(':');
  const fixed = open ? parts.slice(0, -1) : parts;
  if (fixed.some((part, i) => part !== segments[i])) return null;
  const rest = segments.slice(fixed.length);
  if (!open) return rest.length === 0 ? '' : null;
  if (last === '*') return docRoutePath(...rest).slice(1) || null;
  const [value] = rest;
  return rest.length === 1 && !/^\.+$|[\\/?#]/.test(value) && !FILE.test(value) ? value : null;
}

/** The host's route with the address's own query (what the pattern did not name) and `#section`, else the route's own. */
function withRest(route: string, query: URLSearchParams, hash: string): string {
  const [address, section = ''] = route.split('#');
  const [path, own = ''] = address.split('?');
  const params = new URLSearchParams(own);
  const taken = new Set(params.keys());
  for (const [name, value] of query) if (!taken.has(name)) params.append(name, value);
  const text = params.toString();
  return `${path}${text ? `?${text}` : ''}${hash || (section && `#${section}`)}`;
}

/** This host's route of a path on our sites (`/releases/v1?x=1#notes`), or null when it declares none. */
export function ownRouteOfPath(
  address: string,
  routes: OwnRoutes,
  site: PlatformDomainKey | null = null,
): string | null {
  const url = new URL(address, 'https://path.invalid');
  const segments = segmentsOf(url.pathname);
  if (!segments) return null;
  let found: { route: string; named: string[] } | null = null;
  for (const [pattern, target] of Object.entries(routes)) {
    const [path, wanted = ''] = pattern.split('?');
    const named = [...new URLSearchParams(wanted)];
    if (found && named.length <= found.named.length) continue;
    if (named.some(([name, value]) => url.searchParams.get(name) !== value)) continue;
    const matched = matchPath(path, segments);
    if (matched === null) continue;
    const route = typeof target === 'string' ? target : target(matched, site);
    if (route) found = { route, named: named.map(([name]) => name) };
  }
  if (!found) return null;
  const query = new URLSearchParams(url.search);
  for (const name of found.named) query.delete(name);
  return withRest(found.route, query, url.hash);
}

/** This host's route of the page an absolute address names, when the address is on one of our sites; else null. */
export function ownRouteOf(href: string, routes: OwnRoutes): string | null {
  const site = platformOfUrl(href);
  if (!site) return null;
  const { pathname, search, hash } = new URL(href);
  return ownRouteOfPath(`${pathname}${search}${hash}`, routes, site);
}
