/**
 * How each system opens the installed app. "Open the app" after a download, the launch page and the web app's hand-offs
 * all read this one file.
 */

import { queryString } from '../utils/query-string';
import { withQuery } from '../utils/search-params';
import type { VisitorOs } from '../utils/visitor-os';
import { APP_SCHEMES } from './apps';
import { type AppLink, addressWithContext, appLinkUrl, DOWNLOAD_ROUTE } from './link';
import { type AppLinkSite, appLinkSite } from './site';

/**
 * The desktop app's own address for a link: for a click that opens an app known to be here. Everything else publishes
 * `appLink`. A link with no address is `download?id=`, which every Console knows.
 */
export function desktopAppUrl(link: AppLink): string {
  const scheme = `${APP_SCHEMES[link.app]}://`;
  if (link.address) return `${scheme}${addressWithContext(link, { withApp: false }).slice(1)}`;
  if (link.app === 'fae') return `${scheme}open`;
  return withQuery(`${scheme}${DOWNLOAD_ROUTE}`, queryString({ id: link.download ?? undefined }));
}

export interface AppLinkTransportOptions {
  site?: AppLinkSite;
  /** The phone app's Android application id. Without it an Android has no way to the app. */
  phoneApp?: string | null;
}

/**
 * Chrome on Android opens this app, else the fallback address. Only for a tap. Any `;` in the query is encoded, so
 * nothing in a link can end the address and start an intent field of its own.
 */
function androidIntent(link: AppLink, { hub }: AppLinkSite, phoneApp: string): string {
  const target = appLinkUrl(link, hub);
  const fallback = encodeURIComponent(target);
  return `${target.replace(/^https:/, 'intent:')}#Intent;scheme=https;package=${phoneApp};S.browser_fallback_url=${fallback};end`;
}

type Transport = (link: AppLink, site: AppLinkSite, phoneApp: string | null) => string | null;

/** A system with no row has no app: it gets the web. Fae runs on computers only. */
const TRANSPORTS: Partial<Record<VisitorOs, Transport>> = {
  mac: desktopAppUrl,
  windows: desktopAppUrl,
  ios: (link, { second }) => (link.app === 'console' && second ? appLinkUrl(link, second) : null),
  android: (link, site, phoneApp) => (link.app === 'console' && phoneApp ? androidIntent(link, site, phoneApp) : null),
};

/** The address that opens the installed app with this link, or null where there is none. */
export function appLinkTransport(
  link: AppLink,
  os: VisitorOs | null,
  { site = appLinkSite(), phoneApp = null }: AppLinkTransportOptions = {},
): string | null {
  return (os && TRANSPORTS[os]?.(link, site, phoneApp)) ?? null;
}

/** The hub's route that sends a link on to the web. No app claims it, so a phone with the app stays in the browser. */
export const APP_LINK_CONTINUE_PATH = '/api/open/continue';

/** The address that opens a link in the browser, whatever is installed: for an app that cannot open it itself. */
export function appLinkInBrowserUrl(link: AppLink, { hub }: AppLinkSite = appLinkSite()): string {
  return withQuery(`https://${hub}${APP_LINK_CONTINUE_PATH}`, queryString({ link: appLinkUrl(link, hub) }));
}
