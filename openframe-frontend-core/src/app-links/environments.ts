/**
 * The addresses an open link lives on, by OpenFrame environment, and the phone app that claims each. The native
 * projects (`App.entitlements`, `AndroidManifest.xml`) and the hub's two association files name the same ones.
 */

export type AppLinkEnvironment = 'production' | 'stage' | 'qa';

interface AppLinkAddresses {
  /** OpenFrame's sign-in and sign-up address. Every workspace is a name under it, and cookies are shared across it. */
  sharedHost: string;
  /** Where the hub answers `/open`. */
  host: string;
  /** iOS keeps a link to the page's own domain in Safari, so the launch page's button goes to this second one. */
  secondHost: string | null;
  /** The phone app of this environment: its iOS bundle id and its Android application id. */
  phoneApp: string;
}

export const APP_LINK_ENVIRONMENTS: Readonly<Record<AppLinkEnvironment, AppLinkAddresses>> = {
  production: {
    sharedHost: 'openframe.ai',
    host: 'hub.openframe.ai',
    secondHost: 'www.flamingo.run',
    phoneApp: 'ai.openframe.mobile',
  },
  stage: {
    sharedHost: 'openframe.miami',
    host: 'hub.openframe.miami',
    secondHost: null,
    phoneApp: 'ai.openframe.mobile.stage',
  },
  qa: {
    sharedHost: 'qa.openframe.build',
    host: 'hub.qa.openframe.build',
    secondHost: null,
    phoneApp: 'ai.openframe.mobile.dev',
  },
};

const ENVIRONMENT_BY_HOST = new Map(
  (Object.keys(APP_LINK_ENVIRONMENTS) as AppLinkEnvironment[]).flatMap(environment => {
    const { host, secondHost } = APP_LINK_ENVIRONMENTS[environment];
    return [host, ...(secondHost ? [secondHost] : [])].map(name => [name, environment] as const);
  }),
);

/** The environment a host serves open links for, or null for any other host. */
export function appLinkEnvironmentOf(host: string | null | undefined): AppLinkEnvironment | null {
  return ENVIRONMENT_BY_HOST.get(host?.toLowerCase() ?? '') ?? null;
}

/** The environment a host of OpenFrame itself belongs to: its sign-in address, or a workspace under it. */
export function appLinkEnvironmentOfApp(host: string | null | undefined): AppLinkEnvironment | null {
  const name = host?.toLowerCase() ?? '';
  const environments = Object.keys(APP_LINK_ENVIRONMENTS) as AppLinkEnvironment[];
  return (
    environments.find(environment => {
      const { sharedHost } = APP_LINK_ENVIRONMENTS[environment];
      return name === sharedHost || name.endsWith(`.${sharedHost}`);
    }) ?? null
  );
}
