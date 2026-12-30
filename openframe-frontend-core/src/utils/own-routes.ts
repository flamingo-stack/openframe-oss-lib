/**
 * Where a page of our sites lives on THIS host. A host that shows some of those pages at addresses of its own (the
 * OpenFrame app under `/help-center`, an embedder) has routes for them, each under the path the page has on our sites:
 *
 *   '/roadmap'            → '/help-center/roadmap'
 *   '/releases/:slug'     → slug => `/help-center/releases/detail?slug=${encodeURIComponent(slug)}`
 *   '/knowledge-base/*'   → path => `/docs/${path}`
 *
 * The lib knows no page. An app of ours reads them off its own route registry (`mountedRoutes`), so a page added there
 * needs nothing here; an embedder we know nothing about writes them. ONE question reads them, for a record, a link in an
 * answer and a link in a document alike: `navigation.ownPage`, asked by the one link decision (`navLinkTarget`).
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
 * names. It may answer null: this host has not that one, as for a page each site writes for itself (the FAQs).
 */
export type OwnRoutes = Readonly<
  Record<`/${string}`, string | ((matched: string, site: PlatformDomainKey) => string | null)>
>;

/** A record's page under its list, in an app that cannot prerender a page per slug: the slug is a query parameter. */
const DETAIL = '/detail';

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

/** This host's route of the page an absolute address names, when the address is on one of our sites; else null. */
export function ownRouteOf(href: string, routes: OwnRoutes): string | null {
  const site = platformOfUrl(href);
  if (!site) return null;
  const url = new URL(href);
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

/**
 * The routes of an app that mounts our pages under one path of its own (`/help-center`), each at the path it has on our
 * sites, read off the app's route registry: nothing is listed twice, and a page added to the registry opens in the app.
 *
 *   '/help-center/roadmap'                             the page `/roadmap`
 *   slug => '/help-center/releases/detail?slug=' + …   a release, `/releases/:slug`
 *   path => '/help-center/knowledge-base/' + path      a tree, `/knowledge-base/*`
 */
export function mountedRoutes(
  mount: `/${string}`,
  pages: Readonly<Record<string, string | ((value: string) => string)>>,
): OwnRoutes {
  const routes: Record<`/${string}`, string | ((value: string) => string)> = {};
  const add = (route: string, suffix: '' | '/:slug' | '/*', target: string | ((value: string) => string)) => {
    if (route.startsWith(`${mount}/`)) routes[`${route.slice(mount.length)}${suffix}` as `/${string}`] = target;
  };
  for (const page of Object.values(pages)) {
    if (typeof page === 'string') {
      add(page, '', page);
      continue;
    }
    // The page with nothing filled in: the list it is under, then `/detail?slug=` for a record or `/` for a tree.
    const [path] = page('').split('?');
    if (path.endsWith(DETAIL)) add(path.slice(0, -DETAIL.length), '/:slug', page);
    else if (path.endsWith('/')) add(path.slice(0, -1), '/*', page);
  }
  return routes;
}
