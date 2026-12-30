/**
 * Open links: one address that opens OpenFrame wherever the person is, with what it was about.
 *
 *   https://hub.openframe.ai/open/<subject>/<verb>?<params>
 *
 * `appLink` writes the only form anyone publishes. `parseAppLink` reads that form and the desktop apps' own schemes,
 * which carry the same action and parameters. `appLinkTransport` is how the launch page hands a link to an installed app.
 *
 * Any website can write a link, so nothing in one is trusted: an action or a value the registry refuses only opens the
 * app. Pure and server-safe.
 */

import { hostOf } from '../platform-domains';
import { queryString } from '../utils/query-string';
import { withQuery } from '../utils/search-params';
import type { VisitorOs } from '../utils/visitor-os';
import { APP_LINK_ENVIRONMENTS, type AppLinkEnvironment, appLinkEnvironmentOf } from './environments';
import {
  APP_LINK_ACTIONS,
  type AppLinkAction,
  type AppLinkApp,
  type AppLinkParams,
  appLinkActionSpec,
} from './registry';

/** The path every open link starts with, and the only one the phone apps claim. */
export const APP_LINK_PATH = '/open';

/** The scheme each desktop app registers. */
export const APP_SCHEMES: Readonly<Record<AppLinkApp, string>> = {
  console: 'openframe-console',
  fae: 'openframe-chat',
};

/** A link fits in one cookie, which is how the web carries it through sign-in. */
const LINK_MAX = 3072;

/** The desktop route that only brings the Console up. Released: it also carries an install's download id. */
const DOWNLOAD_ROUTE = 'download';
/** The routes that name no action. */
const BARE_ROUTES: ReadonlySet<string> = new Set(['', 'open', DOWNLOAD_ROUTE]);

/** What any link may carry beside its action. No action can use these names. */
interface AppLinkContext {
  app: AppLinkApp;
  /** The workspace the link is about, by host; null = the one signed in. */
  tenant: string | null;
  /** Where it was clicked, for analytics only. */
  source: string | null;
  /** The id of the desktop download it follows, for the app to send with a sign-up. */
  download: string | null;
}

export type AppLinkTarget = {
  [A in AppLinkAction]: { action: A; kind: (typeof APP_LINK_ACTIONS)[A]['kind']; params: AppLinkParams<A> };
}[AppLinkAction];

/** A link that only opens the app: it names no action, or (`understood: false`) one this version refuses. */
export interface AppLinkOpenOnly {
  action: null;
  kind: null;
  understood: boolean;
}

export type AppLink = AppLinkContext & (AppLinkTarget | AppLinkOpenOnly);

const TENANT = /^(?=.{1,253}$)[a-z0-9-]+(?:\.[a-z0-9-]+)+$/;
const SOURCE = /^[\w.-]{1,64}$/;
const UUID = /^[0-9a-f]{8}-?(?:[0-9a-f]{4}-?){3}[0-9a-f]{12}$/i;

/** A download id in the lowercase hyphenated form the gateway records, or null. */
function downloadId(raw: string | null): string | null {
  if (!raw || !UUID.test(raw)) return null;
  return raw
    .toLowerCase()
    .replace(/-/g, '')
    .replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5');
}

/** The registry's reading of an action: its target, or null when the action, the app or a value is refused. */
function readTarget(action: string, query: URLSearchParams, app: AppLinkApp): AppLinkTarget | null {
  const spec = appLinkActionSpec(action);
  if (!spec?.apps.includes(app)) return null;
  const params: Record<string, string> = {};
  for (const [name, read] of Object.entries(spec.params)) {
    const raw = query.get(name);
    const value = raw === null ? null : read(raw);
    if (value === null) return null;
    params[name] = value;
  }
  return { action, kind: spec.kind, params } as AppLinkTarget;
}

function readRoute(route: string, query: URLSearchParams, schemeApp: AppLinkApp | null): AppLink {
  const named = query.get('app');
  const app = schemeApp ?? (named === 'fae' ? 'fae' : 'console');
  const tenant = query.get('tenant')?.toLowerCase() ?? null;
  const source = query.get('source');
  const action = route.replace(/^\/+|\/+$/g, '').toLowerCase();
  const bare = BARE_ROUTES.has(action);
  const context: AppLinkContext = {
    app,
    tenant: tenant && TENANT.test(tenant) ? tenant : null,
    source: source && SOURCE.test(source) ? source : null,
    download: downloadId(query.get(action === DOWNLOAD_ROUTE ? 'id' : 'download')),
  };
  // A value the link needs and cannot be read is never dropped in silence: the action would run somewhere else.
  const refused = (!!tenant && !context.tenant) || (named !== null && named !== 'fae' && named !== 'console');
  const target = bare || refused ? null : readTarget(action, query, app);
  return { ...context, ...(target ?? { action: null, kind: null, understood: bare && !refused }) };
}

/** Scheme, what follows it up to the query, and the query. Read by hand: browsers disagree on a custom scheme's host. */
const ADDRESS = /^([a-z][a-z0-9+.-]*):\/\/([^?#]*)(?:\?([^#]*))?/i;

/**
 * What an address asks OpenFrame to do, or null for an address that is not an open link. One that is, but asks for
 * something this version does not know or refuses, comes back as `action: null`: it opens the app and does nothing else.
 */
export function parseAppLink(url: string | null | undefined): AppLink | null {
  const match = url ? ADDRESS.exec(url) : null;
  if (!match) return null;
  const [, rawScheme = '', rest = '', search = ''] = match;
  const scheme = rawScheme.toLowerCase();
  // Too long to be one of ours: the app still opens, and nothing in it is read.
  const query = new URLSearchParams(match[0].length > LINK_MAX ? '' : search);
  if (scheme === APP_SCHEMES.console) return readRoute(rest, query, 'console');
  if (scheme === APP_SCHEMES.fae) return readRoute(rest, query, 'fae');
  if (scheme !== 'https') return null;
  const slash = rest.indexOf('/');
  const host = slash < 0 ? rest : rest.slice(0, slash);
  const path = slash < 0 ? '' : rest.slice(slash);
  if (!appLinkEnvironmentOf(host)) return null;
  if (path !== APP_LINK_PATH && !path.startsWith(`${APP_LINK_PATH}/`)) return null;
  return readRoute(path.slice(APP_LINK_PATH.length), query, null);
}

/** Where links are published: the hub's production address, whatever environment writes one. */
const PUBLISHED_ORIGIN = `https://${APP_LINK_ENVIRONMENTS.production.host}`;

/** A link's route and its query, as every form of it carries them. `app` is left out where the scheme says it. */
function routeOf(link: AppLink): { route: string; params: Record<string, string | undefined> } {
  return {
    route: link.action ?? '',
    params: {
      ...(link.action ? link.params : {}),
      tenant: link.tenant ?? undefined,
      source: link.source ?? undefined,
      download: link.download ?? undefined,
    },
  };
}

/** The https address of a link that was read, on the published address or on `origin`. */
export function appLinkUrl(link: AppLink, origin: string = PUBLISHED_ORIGIN): string {
  const { route, params } = routeOf(link);
  const path = route ? `${APP_LINK_PATH}/${route}` : APP_LINK_PATH;
  return withQuery(`${origin}${path}`, queryString({ ...params, app: link.app === 'fae' ? 'fae' : undefined }));
}

export type AppLinkOptions = Partial<AppLinkContext>;

const contextOf = (options: AppLinkOptions): AppLinkContext => ({
  app: options.app ?? 'console',
  tenant: options.tenant ?? null,
  source: options.source ?? null,
  download: options.download ?? null,
});

/** The link that only opens the app. */
export function openAppLink(options: AppLinkOptions = {}): AppLink {
  return { ...contextOf(options), action: null, kind: null, understood: true };
}

/**
 * THE link anyone writes: `appLink('ai/playbook', { name: '/disk-cleanup' }, { source: 'opensec' })`. A value its own
 * reader would refuse (a command that is too long) gives the link that only opens the app, never one that says so late.
 */
export function appLink<A extends AppLinkAction>(
  action: A,
  params: AppLinkParams<A>,
  options: AppLinkOptions = {},
): string {
  const written = { ...contextOf(options), action, kind: APP_LINK_ACTIONS[action].kind, params } as AppLink;
  const url = appLinkUrl(written);
  return parseAppLink(url)?.action === action ? url : appLinkUrl(openAppLink(options));
}

/**
 * The desktop app's own address for a link, for a button that opens an app the person has just downloaded; everything
 * else publishes `appLink`. A bare link keeps the released `download?id=` form every Console knows.
 */
export function desktopAppUrl(link: AppLink): string {
  const { route, params } = routeOf(link);
  if (route) return withQuery(`${APP_SCHEMES[link.app]}://${route}`, queryString(params));
  if (link.app === 'fae') return `${APP_SCHEMES.fae}://open`;
  return withQuery(`${APP_SCHEMES.console}://${DOWNLOAD_ROUTE}`, queryString({ id: params.download }));
}

/**
 * Chrome on Android opens this app, else the fallback address. Only for a tap. Any `;` in the query is encoded by
 * `queryString`, so nothing in a link can end the address and start an intent field of its own.
 */
function androidIntent(link: AppLink, environment: AppLinkEnvironment): string {
  const { host, phoneApp } = APP_LINK_ENVIRONMENTS[environment];
  const target = appLinkUrl(link, `https://${host}`);
  const fallback = encodeURIComponent(target);
  return `${target.replace(/^https:/, 'intent:')}#Intent;scheme=https;package=${phoneApp};S.browser_fallback_url=${fallback};end`;
}

function iosUrl(link: AppLink, environment: AppLinkEnvironment): string | null {
  const { secondHost } = APP_LINK_ENVIRONMENTS[environment];
  return secondHost && appLinkUrl(link, `https://${secondHost}`);
}

type Transport = (link: AppLink, environment: AppLinkEnvironment) => string | null;

/** How each system hands a link to its installed app. A system with no row has no app: it gets the web. */
const TRANSPORTS: Partial<Record<VisitorOs, Transport>> = {
  mac: desktopAppUrl,
  windows: desktopAppUrl,
  ios: (link, environment) => (link.app === 'console' ? iosUrl(link, environment) : null),
  android: (link, environment) => (link.app === 'console' ? androidIntent(link, environment) : null),
};

/**
 * The address that opens the installed app with this link, or null where there is none. For the launch page only;
 * everything else publishes `appLink`.
 */
export function appLinkTransport(
  link: AppLink,
  os: VisitorOs | null,
  environment: AppLinkEnvironment = 'production',
): string | null {
  return (os && TRANSPORTS[os]?.(link, environment)) ?? null;
}

/** The hub's route that sends a link on to the web. No app claims it, so a phone with the app stays in the browser. */
export const APP_LINK_CONTINUE_PATH = '/api/open/continue';

/** The address that opens a link in the browser, whatever is installed: for an app that cannot open it itself. */
export function appLinkInBrowserUrl(link: AppLink, environment: AppLinkEnvironment = 'production'): string {
  const origin = `https://${APP_LINK_ENVIRONMENTS[environment].host}`;
  return withQuery(`${origin}${APP_LINK_CONTINUE_PATH}`, queryString({ link: appLinkUrl(link, origin) }));
}

/** The environment whose hub answers `url`, for a page that serves links. Production for any other host (a preview). */
export function appLinkEnvironmentOfUrl(url: string): AppLinkEnvironment {
  return appLinkEnvironmentOf(hostOf(url)) ?? 'production';
}
