import { describe, expect, it } from 'vitest';

import {
  APP_LINK_ACTIONS,
  APP_LINK_CASES,
  APP_LINK_ENVIRONMENTS,
  type AppLink,
  appLink,
  appLinkEnvironmentOf,
  appLinkEnvironmentOfApp,
  appLinkInBrowserUrl,
  appLinkTransport,
  appLinkUrl,
  openAppLink,
  parseAppLink,
} from '..';
import { getPlatformCanonicalUrl } from '../../platform-domains';

const PLAYBOOK = 'https://hub.openframe.ai/open/ai/playbook?name=%2Fopensec%20a-b';
const DOWNLOAD_ID = '0f8fad5b-d9cb-469f-a165-70867728950e';

function read(url: string): AppLink {
  const link = parseAppLink(url);
  if (!link) throw new Error(`not an open link: ${url}`);
  return link;
}

describe('the shared cases', () => {
  it.each(APP_LINK_CASES.accepted)('reads $url', ({ url, action, params }) => {
    expect(read(url)).toMatchObject({ action, params });
  });

  it.each(APP_LINK_CASES.openOnly)('opens the app and nothing else for %s', url => {
    expect(read(url)).toMatchObject({ action: null, understood: false });
  });

  it.each(APP_LINK_CASES.notAppLinks)('is no open link: %s', url => {
    expect(parseAppLink(url)).toBeNull();
  });

  it('has an accepted case for every action, so a new one cannot ship without', () => {
    expect(new Set(APP_LINK_CASES.accepted.map(({ action }) => action))).toEqual(
      new Set(Object.keys(APP_LINK_ACTIONS)),
    );
  });
});

describe('writing a link', () => {
  it('writes the published address, a space as %20', () => {
    expect(appLink('ai/playbook', { name: '/opensec a-b' })).toBe(PLAYBOOK);
    expect(appLink('ai/playbook', { name: '/opensec a-b' }, { source: 'opensec', app: 'fae' })).toBe(
      `${PLAYBOOK}&source=opensec&app=fae`,
    );
  });

  it('writes the link that only opens the app for a value its reader refuses', () => {
    expect(appLink('ai/playbook', { name: `/a ${'b'.repeat(300)}` }, { source: 'card' })).toBe(
      'https://hub.openframe.ai/open?source=card',
    );
  });

  it.each(APP_LINK_CASES.accepted)('writes back what it read: $url', ({ url }) => {
    const link = read(url);
    expect(read(appLinkUrl(link))).toEqual(link);
  });
});

describe('what any link may carry', () => {
  it('reads the app, the workspace, the source and the download', () => {
    expect(
      read(
        `https://hub.openframe.ai/open/ticket/view?id=1&tenant=ACME.openframe.ai&source=slack&download=${DOWNLOAD_ID}`,
      ),
    ).toMatchObject({ app: 'console', tenant: 'acme.openframe.ai', source: 'slack', download: DOWNLOAD_ID });
  });

  it('takes the app from the scheme, never from a parameter', () => {
    expect(read('openframe-console://ai/playbook?name=%2Fa&app=fae').app).toBe('console');
    expect(read('openframe-chat://open').app).toBe('fae');
  });

  it('leaves out a source and a download it cannot read', () => {
    expect(read('https://hub.openframe.ai/open?source=a%20b&download=x')).toEqual(openAppLink());
  });

  it.each([
    ['the released link', `openframe-console://download?id=${DOWNLOAD_ID}`, DOWNLOAD_ID],
    ['upper case', `openframe-console://DOWNLOAD?id=${DOWNLOAD_ID.toUpperCase()}`, DOWNLOAD_ID],
    ['no hyphens', `openframe-console://download?id=${DOWNLOAD_ID.replace(/-/g, '')}`, DOWNLOAD_ID],
    ['no id', 'openframe-console://download', null],
    ['an empty id', 'openframe-console://download?id=', null],
    ['not a UUID', 'openframe-console://download?id=not-a-uuid', null],
    ['another name', `openframe-console://download?download=${DOWNLOAD_ID}`, null],
  ])('reads a download link with %s', (_, url, download) => {
    expect(read(url)).toMatchObject({ action: null, understood: true, download });
  });
});

describe('handing a link to an installed app', () => {
  const link = read(`${PLAYBOOK}&source=opensec`);

  it('keeps the address Consoles already released know', () => {
    expect(appLinkTransport(link, 'mac')).toBe('openframe-console://ai/playbook?name=%2Fopensec%20a-b&source=opensec');
    expect(appLinkTransport(openAppLink({ download: DOWNLOAD_ID }), 'windows')).toBe(
      `openframe-console://download?id=${DOWNLOAD_ID}`,
    );
    expect(appLinkTransport(openAppLink(), 'mac')).toBe('openframe-console://download');
  });

  it('opens Fae on a computer only', () => {
    const fae = read(`${PLAYBOOK}&app=fae`);
    expect(appLinkTransport(fae, 'windows')).toBe('openframe-chat://ai/playbook?name=%2Fopensec%20a-b');
    expect(appLinkTransport(openAppLink({ app: 'fae' }), 'mac')).toBe('openframe-chat://open');
    expect(appLinkTransport(fae, 'ios')).toBeNull();
    expect(appLinkTransport(fae, 'android')).toBeNull();
  });

  it('goes to the second domain on iOS, where there is one', () => {
    expect(appLinkTransport(link, 'ios')).toBe(
      'https://www.flamingo.run/open/ai/playbook?name=%2Fopensec%20a-b&source=opensec',
    );
    expect(appLinkTransport(link, 'ios', 'stage')).toBeNull();
  });

  it('names the app and the way back on Android', () => {
    const intent = appLinkTransport(link, 'android', 'stage') ?? '';
    expect(intent).toMatch(
      /^intent:\/\/hub\.openframe\.miami\/open\/ai\/playbook\?name=%2Fopensec%20a-b&source=opensec#Intent;/,
    );
    expect(intent).toContain(';package=ai.openframe.mobile.stage;');
    expect(decodeURIComponent(/S\.browser_fallback_url=([^;]*);end$/.exec(intent)?.[1] ?? '')).toBe(
      'https://hub.openframe.miami/open/ai/playbook?name=%2Fopensec%20a-b&source=opensec',
    );
  });

  it('lets nothing in a link end the Android address', () => {
    const intent = appLinkTransport(read(appLink('ai/playbook', { name: '/a ;end#Intent;package=evil' })), 'android');
    expect(intent?.split('#')).toHaveLength(2);
    expect(intent?.split(';package=')).toHaveLength(2);
  });

  /** The address an app is opened with: Chrome turns the Android form back into the https one. */
  const received = (address: string) => address.replace(/^intent:(.*)#Intent;.*$/, 'https:$1');

  it.each(APP_LINK_CASES.accepted)('says the same thing on every system: $url', ({ url }) => {
    const asked = read(url);
    const systems =
      asked.app === 'fae' ? (['mac', 'windows'] as const) : (['mac', 'windows', 'ios', 'android'] as const);
    for (const system of systems) expect(read(received(appLinkTransport(asked, system) ?? '')), system).toEqual(asked);
  });

  it('has none on Linux or a system it does not know', () => {
    expect(appLinkTransport(link, 'linux')).toBeNull();
    expect(appLinkTransport(link, null)).toBeNull();
  });
});

it('knows the environment a host serves links for', () => {
  expect(appLinkEnvironmentOf('hub.openframe.ai')).toBe('production');
  expect(appLinkEnvironmentOf('WWW.flamingo.run')).toBe('production');
  expect(appLinkEnvironmentOf('hub.qa.openframe.build')).toBe('qa');
  expect(appLinkEnvironmentOf('acme.openframe.ai')).toBeNull();
});

describe('a link an app cannot open itself', () => {
  it('goes to the hub route no app claims, and keeps the whole link', () => {
    const link = read('https://hub.openframe.ai/open/ticket/view?id=a%2Bb&tenant=acme.openframe.ai');
    const url = new URL(appLinkInBrowserUrl(link));
    expect(url.pathname).toBe('/api/open/continue');
    expect(parseAppLink(url.searchParams.get('link'))).toEqual(link);
  });

  it('stays on its own environment, the link it carries included', () => {
    const url = new URL(appLinkInBrowserUrl(read('https://hub.openframe.ai/open/ticket/view?id=1'), 'stage'));
    expect(url.host).toBe('hub.openframe.miami');
    expect(new URL(url.searchParams.get('link') ?? '').host).toBe('hub.openframe.miami');
  });

  it.each([
    ['openframe.ai', 'production'],
    ['acme.openframe.ai', 'production'],
    ['acme.openframe.miami', 'stage'],
    ['acme.qa.openframe.build', 'qa'],
    ['localhost', null],
    ['notopenframe.ai', null],
  ])('%s belongs to %s', (host, environment) => {
    expect(appLinkEnvironmentOfApp(host)).toBe(environment);
  });
});

it('publishes on the hub the platform registry knows', () => {
  expect(`https://${APP_LINK_ENVIRONMENTS.production.host}`).toBe(getPlatformCanonicalUrl('openframe'));
  expect(`https://${APP_LINK_ENVIRONMENTS.production.secondHost}`).toBe(getPlatformCanonicalUrl('flamingo'));
});
