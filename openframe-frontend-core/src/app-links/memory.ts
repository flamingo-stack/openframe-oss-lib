/**
 * What a browser remembers for open links. Every cookie is set for the environment's whole domain (`.openframe.ai`), so
 * the launch page, the sign-in pages and every workspace share them, and each page writes its own.
 *
 * Any workspace can write them, so a reader trusts none: a value is read only through `readAppLinkMemory`. None of them
 * signs anyone in.
 */

import { type AppLink, appLinkUrl, parseAppLink } from './app-link';
import { APP_LINK_ENVIRONMENTS, type AppLinkEnvironment, appLinkEnvironmentOfApp } from './environments';

export const APP_LINK_COOKIES = {
  /** The desktop Console was used from this browser. */
  app: 'of_app',
  /** The workspace last signed in here, by host. */
  workspace: 'of_workspace',
  /** "Always do this": `app` or `browser`. */
  openIn: 'of_open_in',
  /** The link itself, waiting for sign-in, sign-up, the setup or an install. */
  link: 'of_open',
  /** Written by the OpenFrame gateway: a desktop installer was downloaded here. Only its presence is read. */
  download: 'of_src',
} as const;

const DAY_SECONDS = 24 * 60 * 60;
/** A year: these are choices, and a link opened now and then keeps them. */
export const APP_LINK_MEMORY_SECONDS = 365 * DAY_SECONDS;
/** How long a link waits for someone to finish signing up. */
export const APP_LINK_WAIT_SECONDS = DAY_SECONDS;

export type AppLinkOpenIn = 'app' | 'browser';

export interface AppLinkMemory {
  appUsed: boolean;
  appDownloaded: boolean;
  workspace: string | null;
  openIn: AppLinkOpenIn | null;
  /** The waiting link. */
  link: AppLink | null;
}

/** Whether a host is a customer's workspace of this environment: under its domain, and not the hub's own address. */
export function isWorkspaceHost(host: string, environment: AppLinkEnvironment): boolean {
  const { host: hub, sharedHost } = APP_LINK_ENVIRONMENTS[environment];
  if (host === hub || host === sharedHost || host.startsWith('.')) return false;
  return /^[a-z0-9.-]{1,253}$/.test(host) && appLinkEnvironmentOfApp(host) === environment;
}

/** What this browser remembers. `cookie` answers one cookie's decoded value. */
export function readAppLinkMemory(
  cookie: (name: string) => string | null | undefined,
  environment: AppLinkEnvironment = 'production',
): AppLinkMemory {
  const workspace = cookie(APP_LINK_COOKIES.workspace)?.toLowerCase();
  const openIn = cookie(APP_LINK_COOKIES.openIn);
  return {
    appUsed: cookie(APP_LINK_COOKIES.app) === '1',
    appDownloaded: !!cookie(APP_LINK_COOKIES.download),
    workspace: workspace && isWorkspaceHost(workspace, environment) ? workspace : null,
    openIn: openIn === 'app' || openIn === 'browser' ? openIn : null,
    link: parseAppLink(cookie(APP_LINK_COOKIES.link)),
  };
}

/** The value `of_open` keeps a link as. */
export const waitingLinkValue = (link: AppLink): string => appLinkUrl(link);
