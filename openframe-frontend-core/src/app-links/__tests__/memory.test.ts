import { describe, expect, it } from 'vitest';

import { APP_LINK_COOKIES, appLinkUrl, parseAppLink, readAppLinkMemory } from '..';

const read = (cookies: Record<string, string>) => readAppLinkMemory(name => cookies[name]);

describe('what a browser remembers', () => {
  it('knows nothing in a new browser', () => {
    expect(read({})).toEqual({ appUsed: false, appDownloaded: false, workspace: null, openIn: null, link: null });
  });

  it('reads each cookie it was left', () => {
    const link = parseAppLink('openframe-console://ai/playbook?name=%2Fa&link_source=opensec');
    expect(
      read({
        [APP_LINK_COOKIES.app]: '1',
        [APP_LINK_COOKIES.download]: 'anything',
        [APP_LINK_COOKIES.workspace]: 'ACME.openframe.ai',
        [APP_LINK_COOKIES.openIn]: 'browser',
        [APP_LINK_COOKIES.link]: link ? appLinkUrl(link) : '',
      }),
    ).toEqual({ appUsed: true, appDownloaded: true, workspace: 'acme.openframe.ai', openIn: 'browser', link });
  });

  it('drops what another workspace could have forged', () => {
    const forged = read({
      [APP_LINK_COOKIES.workspace]: 'evil.example',
      [APP_LINK_COOKIES.openIn]: 'https://evil.example',
      [APP_LINK_COOKIES.link]: 'https://evil.example/open/ai/playbook?name=%2Fa',
    });
    expect(forged).toMatchObject({ workspace: null, openIn: null, link: null });
  });
});
