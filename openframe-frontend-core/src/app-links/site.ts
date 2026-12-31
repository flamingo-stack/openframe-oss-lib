/**
 * The addresses open links live on, all from one: the sign-in address of an OpenFrame (`openframe.ai`). Its workspaces
 * and its hub are names under it. The default is the platform registry's, with its env override; an app that runs in
 * several environments passes the one it was configured with.
 */

import { getPlatformCanonicalUrl, getPlatformProductionUrl, hostOf } from '../platform-domains';

export interface AppLinkSite {
  /** The sign-in address. Every workspace is a name under it, and cookies are shared across it. */
  shared: string;
  /** Where the hub answers `/open`. */
  hub: string;
  /** iOS keeps a link to the page's own domain in Safari, so the launch page's button goes to our website instead. */
  second: string | null;
}

export function appLinkSite(signInUrl: string = getPlatformProductionUrl('openframe-dashboard')): AppLinkSite {
  const shared = hostOf(signInUrl) ?? '';
  const isPublic = shared === hostOf(getPlatformCanonicalUrl('openframe-dashboard'));
  return { shared, hub: `hub.${shared}`, second: isPublic ? hostOf(getPlatformCanonicalUrl('flamingo')) : null };
}

/** Whether a host is a customer's workspace: under the site's domain, and not the hub's own address. */
export function isWorkspaceHost(host: string, { shared, hub }: AppLinkSite): boolean {
  return host !== hub && /^[a-z0-9-]+(?:\.[a-z0-9-]+)+$/.test(host) && host.endsWith(`.${shared}`);
}

/** The domain a cookie is set on so all of the site reads it; undefined on any other host, which keeps it to itself. */
export function appLinkCookieDomain(host: string, { shared }: AppLinkSite): string | undefined {
  return host === shared || host.endsWith(`.${shared}`) ? `.${shared}` : undefined;
}
