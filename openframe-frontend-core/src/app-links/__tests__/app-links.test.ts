import { describe, expect, it } from 'vitest';

import {
  APP_LINK_CASES,
  type AppLink,
  appLink,
  appLinkCookieDomain,
  appLinkInBrowserUrl,
  appLinkSite,
  appLinkTransport,
  appLinkUrl,
  commandLink,
  commandOf,
  desktopAppUrl,
  isWorkspaceHost,
  openAppLink,
  parseAppLink,
} from '..';
import { getPlatformCanonicalUrl } from '../../platform-domains';

const PLAYBOOK = 'https://hub.openframe.ai/open/ai/playbook?name=%2Fopensec%20a-b';
const DOWNLOAD_ID = '0f8fad5b-d9cb-469f-a165-70867728950e';
const PHONE_APP = 'ai.openframe.mobile';
const STAGE = appLinkSite('https://openframe.miami');

function read(url: string): AppLink {
  const link = parseAppLink(url);
  if (!link) throw new Error(`not an open link: ${url}`);
  return link;
}

const accepted = [...APP_LINK_CASES.commands, ...APP_LINK_CASES.pages].map(({ url }) => url);

describe('the shared cases', () => {
  it.each(APP_LINK_CASES.commands)('reads the command of $url', ({ url, command }) => {
    expect(commandOf(read(url))).toBe(command);
  });

  it.each(APP_LINK_CASES.refusedCommands)('never takes free text for a command: %s', url => {
    expect(commandOf(read(url))).toBeNull();
  });

  it.each(APP_LINK_CASES.pages)('reads the page of $url', ({ url, address }) => {
    expect(read(url).address).toBe(address);
    expect(commandOf(read(url))).toBeNull();
  });

  it.each(APP_LINK_CASES.openOnly)('opens the app and nothing else for %s', url => {
    expect(read(url).address).toBeNull();
  });

  it.each(APP_LINK_CASES.notAppLinks)('is no open link: %s', url => {
    expect(parseAppLink(url)).toBeNull();
  });
});

describe('writing a link', () => {
  it('takes any address of the app, as its route registry writes it', () => {
    expect(appLink('/tickets/dialog?id=1&tab=chat')).toBe('https://hub.openframe.ai/open/tickets/dialog?id=1&tab=chat');
    expect(appLink('/customers', { source: 'email' })).toBe(
      'https://hub.openframe.ai/open/customers?link_source=email',
    );
  });

  it('writes a command, a space as %20', () => {
    expect(commandLink('/opensec a-b')).toBe(PLAYBOOK);
    expect(commandLink('/opensec a-b', { source: 'opensec', app: 'fae' })).toBe(
      `${PLAYBOOK}&link_source=opensec&link_app=fae`,
    );
  });

  it('writes the link that only opens the app for what its reader refuses', () => {
    const bare = 'https://hub.openframe.ai/open?link_source=card';
    expect(commandLink(`/a ${'b'.repeat(300)}`, { source: 'card' })).toBe(bare);
    expect(appLink('//evil.example/a', { source: 'card' })).toBe(bare);
    expect(appLink('/auth?devTicket=1', { source: 'card' })).toBe(bare);
  });

  it.each(accepted)('writes back what it read: %s', url => {
    expect(read(appLinkUrl(read(url)))).toEqual(read(url));
  });
});

describe('what any link may carry', () => {
  it('reads the app, the workspace, the source and the download, and leaves them out of the address', () => {
    expect(
      read(
        `https://hub.openframe.ai/open/tickets/dialog?id=1&link_tenant=ACME.openframe.ai&link_source=slack&link_download=${DOWNLOAD_ID}`,
      ),
    ).toEqual({
      app: 'console',
      tenant: 'acme.openframe.ai',
      source: 'slack',
      download: DOWNLOAD_ID,
      address: '/tickets/dialog?id=1',
    });
  });

  it('takes the app from the scheme, never from a parameter', () => {
    expect(read('openframe-console://ai/playbook?name=%2Fa&link_app=fae').app).toBe('console');
    expect(read('openframe-chat://open').app).toBe('fae');
  });

  it('leaves out a source and a download it cannot read', () => {
    expect(read('https://hub.openframe.ai/open?link_source=a%20b&link_download=x')).toEqual(openAppLink());
  });

  it.each([
    ['its id', `openframe-console://download?id=${DOWNLOAD_ID}`, DOWNLOAD_ID],
    ['a slash', `openframe-console://download/?id=${DOWNLOAD_ID}`, DOWNLOAD_ID],
    ['upper case', `openframe-console://DOWNLOAD?id=${DOWNLOAD_ID.toUpperCase()}`, DOWNLOAD_ID],
    ['no hyphens', `openframe-console://download?id=${DOWNLOAD_ID.replace(/-/g, '')}`, DOWNLOAD_ID],
    ['no id', 'openframe-console://download', null],
    ['an empty id', 'openframe-console://download?id=', null],
    ['not a UUID', 'openframe-console://download?id=not-a-uuid', null],
  ])('reads "Open the app" after a download with %s', (_, url, download) => {
    expect(read(url)).toEqual(openAppLink({ download }));
  });
});

describe('handing a link to an installed app', () => {
  const link = read(`${PLAYBOOK}&link_source=opensec`);

  it('is one address on a computer, the one a download opens too', () => {
    expect(appLinkTransport(link, 'mac')).toBe(
      'openframe-console://ai/playbook?name=%2Fopensec%20a-b&link_source=opensec',
    );
    const downloaded = openAppLink({ download: DOWNLOAD_ID });
    expect(appLinkTransport(downloaded, 'windows')).toBe(`openframe-console://download?id=${DOWNLOAD_ID}`);
    expect(desktopAppUrl(downloaded)).toBe(appLinkTransport(downloaded, 'mac'));
    expect(desktopAppUrl(openAppLink())).toBe('openframe-console://download');
  });

  it('opens Fae on a computer only', () => {
    const fae = read(`${PLAYBOOK}&link_app=fae`);
    expect(appLinkTransport(fae, 'windows')).toBe('openframe-chat://ai/playbook?name=%2Fopensec%20a-b');
    expect(appLinkTransport(openAppLink({ app: 'fae' }), 'mac')).toBe('openframe-chat://open');
    expect(appLinkTransport(fae, 'ios')).toBeNull();
    expect(appLinkTransport(fae, 'android', { phoneApp: PHONE_APP })).toBeNull();
  });

  it('goes to our website on iOS, where the app claims it too', () => {
    expect(appLinkTransport(link, 'ios')).toBe(
      'https://www.flamingo.run/open/ai/playbook?name=%2Fopensec%20a-b&link_source=opensec',
    );
    expect(appLinkTransport(link, 'ios', { site: STAGE })).toBeNull();
  });

  it('names the app and the way back on Android', () => {
    const intent = appLinkTransport(link, 'android', { site: STAGE, phoneApp: 'ai.openframe.mobile.stage' }) ?? '';
    expect(intent).toMatch(
      /^intent:\/\/hub\.openframe\.miami\/open\/ai\/playbook\?name=%2Fopensec%20a-b&link_source=opensec#Intent;/,
    );
    expect(intent).toContain(';package=ai.openframe.mobile.stage;');
    expect(decodeURIComponent(/S\.browser_fallback_url=([^;]*);end$/.exec(intent)?.[1] ?? '')).toBe(
      'https://hub.openframe.miami/open/ai/playbook?name=%2Fopensec%20a-b&link_source=opensec',
    );
    expect(appLinkTransport(link, 'android')).toBeNull();
  });

  it.each([commandLink('/a ;end#Intent;package=evil'), appLink('/customers?search=;end%23Intent;package=evil')])(
    'lets nothing in a link end the Android address: %s',
    url => {
      const intent = appLinkTransport(read(url), 'android', { phoneApp: PHONE_APP });
      expect(intent?.split('#')).toHaveLength(2);
      expect(intent?.split(';package=')).toHaveLength(2);
    },
  );

  /** The address an app is opened with: Chrome turns the Android form back into the https one. */
  const received = (address: string) => address.replace(/^intent:(.*)#Intent;.*$/, 'https:$1');

  it.each(accepted)('says the same thing on every system: %s', url => {
    const asked = read(url);
    const systems =
      asked.app === 'fae' ? (['mac', 'windows'] as const) : (['mac', 'windows', 'ios', 'android'] as const);
    for (const system of systems) {
      const address = appLinkTransport(asked, system, { phoneApp: PHONE_APP }) ?? '';
      expect(read(received(address)), system).toEqual(asked);
    }
  });

  it('has none on Linux or a system it does not know', () => {
    expect(appLinkTransport(link, 'linux')).toBeNull();
    expect(appLinkTransport(link, null)).toBeNull();
  });
});

describe('a link an app cannot open itself', () => {
  it('goes to the hub route no app claims, and keeps the whole link', () => {
    const link = read('https://hub.openframe.ai/open/tickets/dialog?id=a%2Bb&link_tenant=acme.openframe.ai');
    const url = new URL(appLinkInBrowserUrl(link));
    expect(url.origin + url.pathname).toBe('https://hub.openframe.ai/api/open/continue');
    expect(parseAppLink(url.searchParams.get('link'))).toEqual(link);
  });

  it('stays on its own site, the link it carries included', () => {
    const url = new URL(appLinkInBrowserUrl(read(PLAYBOOK), STAGE));
    expect(url.host).toBe('hub.openframe.miami');
    expect(new URL(url.searchParams.get('link') ?? '').host).toBe('hub.openframe.miami');
  });
});

describe('the site', () => {
  it('is published where the platform registry says', () => {
    const { hub, second } = appLinkSite();
    expect(`https://${hub}`).toBe(getPlatformCanonicalUrl('openframe'));
    expect(`https://${second}`).toBe(getPlatformCanonicalUrl('flamingo'));
  });

  it('is read off the sign-in address in any other environment, and reads published links too', () => {
    expect(appLinkSite('https://qa.openframe.build/')).toEqual({
      shared: 'qa.openframe.build',
      hub: 'hub.qa.openframe.build',
      second: null,
    });
    expect(parseAppLink('https://hub.openframe.miami/open/customers')).toBeNull();
    expect(parseAppLink('https://hub.openframe.miami/open/customers', STAGE)?.address).toBe('/customers');
    expect(parseAppLink('https://hub.openframe.ai/open/customers', STAGE)?.address).toBe('/customers');
  });

  it.each([
    ['acme.openframe.ai', true],
    ['hub.openframe.ai', false],
    ['openframe.ai', false],
    ['notopenframe.ai', false],
    ['acme.openframe.ai.evil.example', false],
    ['evil.example/.openframe.ai', false],
    ['.openframe.ai', false],
    ['acme.openframe.miami', false],
  ])('%s is one of its workspaces: %s', (host, expected) => {
    expect(isWorkspaceHost(host, appLinkSite())).toBe(expected);
  });

  it('shares its cookies with its own hosts only', () => {
    expect(appLinkCookieDomain('acme.openframe.ai', appLinkSite())).toBe('.openframe.ai');
    expect(appLinkCookieDomain('openframe.ai', appLinkSite())).toBe('.openframe.ai');
    expect(appLinkCookieDomain('localhost', appLinkSite())).toBeUndefined();
  });
});
