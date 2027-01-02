/**
 * Open links: one address that opens OpenFrame wherever the person is, at one place in it.
 *
 *   https://hub.openframe.ai/open/<an address inside the app>
 *   https://hub.openframe.ai/open/incidents/details?id=…
 *
 * What follows `/open` is the app's own address, as its address bar shows it, so there is no list of what a link can do:
 * the app that opens it knows its pages. The desktop apps' schemes carry the same address.
 *
 * Any website can write a link, so nothing in one is trusted: an address that is not one only opens the app, and the app
 * decides what a link may open. Pure and server-safe.
 */

import { queryString } from '../utils/query-string';
import { withQuery } from '../utils/search-params';
import { APP_SCHEMES, type AppLinkApp, isAppLinkApp } from './apps';
import { readDownloadId } from './download';
import { type AppLinkSite, appLinkSite } from './site';

/** The path every open link starts with, and the only one the phone apps claim. */
export const APP_LINK_PATH = '/open';

/** What any link may carry beside its address. */
export interface AppLinkContext {
  app: AppLinkApp;
  /** The workspace the link is about, by host; null = the one signed in. */
  tenant: string | null;
  /** Where it was clicked, for analytics only. */
  source: string | null;
  /** The desktop download it follows. */
  download: string | null;
}

export interface AppLink extends AppLinkContext {
  /** Where in the app, from the first slash; null = only open it. */
  address: string | null;
}

/** The names the context has in a link. Prefixed: a page of the app has parameters of its own (`source`, `tenant`). */
const CONTEXT = { app: 'link_app', tenant: 'link_tenant', source: 'link_source', download: 'link_download' } as const;

/** A link fits in one cookie, which is how the web carries it through sign-in. */
const LINK_MAX = 3072;

/** The desktop address "Open the app" uses after a download. It names the download and no place in the app. */
export const DOWNLOAD_ROUTE = 'download';
/** What the desktop shells answer themselves: their bare address, a sign-in's return and a notification's click. */
const SHELL_ROUTES: ReadonlySet<string> = new Set(['open', DOWNLOAD_ROUTE, 'auth', 'notify']);

const SEGMENT = /^[\w-][\w.-]*$/;
const TENANT = /^(?=.{1,253}$)[a-z0-9-]+(?:\.[a-z0-9-]+)+$/;
const SOURCE = /^[\w.-]{1,64}$/;

/** The address after `/open` or a scheme, or null when it is not one. Its first name is a host to a browser: any case. */
function readAddress(route: string, query: URLSearchParams): string | null {
  const [first = '', ...rest] = route.split('/');
  const segments = [first.toLowerCase(), ...rest];
  if (SHELL_ROUTES.has(segments[0]) || !segments.every(segment => SEGMENT.test(segment))) return null;
  return withQuery(`/${segments.join('/')}`, queryString([...query]));
}

/**
 * The link of what follows `/open`, on whatever host it was asked for (a page that serves links reads its own request),
 * or of what follows an app's scheme.
 */
export function readAppLink(after: string, params: URLSearchParams, schemeApp: AppLinkApp | null = null): AppLink {
  const tooLong = after.length + params.toString().length > LINK_MAX;
  const route = tooLong ? '' : after.replace(/\/$/, '');
  const query = new URLSearchParams(tooLong ? '' : params);
  const take = (name: string) => {
    const value = query.get(name);
    query.delete(name);
    return value;
  };
  const app = take(CONTEXT.app);
  const tenant = take(CONTEXT.tenant)?.toLowerCase() ?? null;
  const source = take(CONTEXT.source);
  const download = take(CONTEXT.download);
  // An app or a workspace that cannot be read is never dropped in silence: the address would open somewhere else.
  const refused = (app !== null && !isAppLinkApp(app)) || (tenant !== null && !TENANT.test(tenant));
  return {
    app: schemeApp ?? (app !== null && isAppLinkApp(app) ? app : 'console'),
    tenant: refused ? null : tenant,
    source: source && SOURCE.test(source) ? source : null,
    download: readDownloadId(route.toLowerCase() === DOWNLOAD_ROUTE ? query.get('id') : download),
    address: refused ? null : readAddress(route, query),
  };
}

/** Scheme, what follows it up to the query, and the query. Read by hand: browsers disagree on a custom scheme's host. */
const URL_PARTS = /^([a-z][a-z0-9+.-]*):\/\/([^?#]*)(?:\?([^#]*))?/i;

/**
 * The link an address is, or null for an address that is not an open link: one on this site's hub, on the published one
 * or on an app's scheme.
 */
export function parseAppLink(url: string | null | undefined, site: AppLinkSite = appLinkSite()): AppLink | null {
  const match = url ? URL_PARTS.exec(url) : null;
  if (!match) return null;
  const [, rawScheme = '', rest = '', search = ''] = match;
  const scheme = rawScheme.toLowerCase();
  const query = new URLSearchParams(search);
  for (const [app, itsScheme] of Object.entries(APP_SCHEMES)) {
    if (scheme === itsScheme) return readAppLink(rest, query, app as AppLinkApp);
  }
  if (scheme !== 'https') return null;
  const [host = '', ...path] = rest.split('/');
  const published = appLinkSite();
  const hosts = [site.hub, site.second, published.hub, published.second];
  if (!hosts.includes(host.toLowerCase()) || path[0] !== APP_LINK_PATH.slice(1)) return null;
  return readAppLink(path.slice(1).join('/'), query);
}

/** The page a link opens, without its parameters: what may be counted. */
export function appLinkPage({ address }: Pick<AppLink, 'address'>): string | null {
  return address?.split('?')[0] ?? null;
}

/** A link's address with its context, as every form of it carries them. `app` is left out where the scheme says it. */
export function addressWithContext({ address, ...context }: AppLink, { withApp }: { withApp: boolean }): string {
  const [path = '', query = ''] = (address ?? '').split('?');
  const carried = queryString({
    [CONTEXT.tenant]: context.tenant ?? undefined,
    [CONTEXT.source]: context.source ?? undefined,
    [CONTEXT.download]: context.download ?? undefined,
    [CONTEXT.app]: withApp && context.app !== 'console' ? context.app : undefined,
  });
  return withQuery(path, [query, carried].filter(Boolean).join('&'));
}

/** The https address of a link, on the published hub or on the host given. */
export function appLinkUrl(link: AppLink, host: string = appLinkSite().hub): string {
  return `https://${host}${APP_LINK_PATH}${addressWithContext(link, { withApp: true })}`;
}

/** The link that only opens the app. */
export function openAppLink(context: Partial<AppLinkContext> = {}): AppLink {
  return { app: 'console', tenant: null, source: null, download: null, ...context, address: null };
}

/**
 * THE link anyone writes, to any place in the app: `appLink('/incidents/details?id=…', { source: 'email' })`. An address
 * its own reader would refuse gives the link that only opens the app.
 */
export function appLink(address: string, context: Partial<AppLinkContext> = {}): string {
  const url = appLinkUrl({ ...openAppLink(context), address });
  return parseAppLink(url)?.address ? url : appLinkUrl(openAppLink(context));
}
