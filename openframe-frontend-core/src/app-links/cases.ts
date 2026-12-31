/**
 * THE accepted and refused open links. The library's tests, the hub's launch page and the web app's handler all run
 * them, so the three cannot read a link differently. The first two lists hold every case the desktop app's own parser
 * was tested with before it was deleted.
 *
 * Written with escapes, so an invisible character can be seen here.
 */

const https = (route: string) => `https://hub.openframe.ai/open/${route}`;
const both = (route: string) => [`openframe-console://${route}`, https(route)];
const BIDI_OVERRIDE = '%E2%80%AE';
const ZERO_WIDTH_SPACE = '%E2%80%8B';
const BYTE_ORDER_MARK = '%EF%BB%BF';
const TAG_LETTER = '%F3%A0%81%81';
const HANGUL_FILLER = '%E3%85%A4';
const LINE_SEPARATOR = '%E2%80%A8';

export interface AcceptedAppLinkCase {
  url: string;
  action: string;
  params: Record<string, string>;
}

const playbook = (query: string, name: string): AcceptedAppLinkCase[] =>
  both(`ai/playbook?name=${query}`).map(url => ({ url, action: 'ai/playbook', params: { name } }));

const accepted: AcceptedAppLinkCase[] = [
  ...playbook('%2Fdisk-cleanup', '/disk-cleanup'),
  ...playbook('%2Fopensec%20a-b&source=opensec', '/opensec a-b'),
  // A command, then words: kept as they came, for the person to read before sending.
  ...playbook('%2Fdisk-cleanup%20free%20up%20space%20on%20drive%20C', '/disk-cleanup free up space on drive C'),
  // Words in any script, with their marks, punctuation and spaces, are kept as written.
  ...playbook(
    encodeURIComponent('/disk-cleanup диск क्या don’t — ドライブ\u3000C\u00a0:'),
    '/disk-cleanup диск क्या don’t — ドライブ\u3000C\u00a0:',
  ),
  {
    url: 'openframe-console://AI/playbook/?name=%2Fopensec+a-b',
    action: 'ai/playbook',
    params: { name: '/opensec a-b' },
  },
  { url: 'openframe-chat://ai/playbook?name=%2Fslow-laptop', action: 'ai/playbook', params: { name: '/slow-laptop' } },
  { url: https('ai/playbook?name=%2Fslow-laptop&app=fae'), action: 'ai/playbook', params: { name: '/slow-laptop' } },
  { url: https('ticket/view?id=6710f2'), action: 'ticket/view', params: { id: '6710f2' } },
  { url: https('device/view?id=TWFjaGluZTox%3D%3D'), action: 'device/view', params: { id: 'TWFjaGluZTox==' } },
  ...both('page/view?path=%2Fincidents%2Fdetails%3Fid%3DSW5zaWdodDox%253D%26tab%3Dfixes').map(url => ({
    url,
    action: 'page/view',
    params: { path: '/incidents/details?id=SW5zaWdodDox%3D&tab=fixes' },
  })),
  { url: https('page/view?path=%2Fcustomers'), action: 'page/view', params: { path: '/customers' } },
];

/** Ours, so the app opens, and refused, so nothing in them is used. */
const openOnly: string[] = [
  // A website writes these links, so free text never reaches the message box.
  ...[
    'ai',
    'ai/playbook',
    'ai/playbook?name=',
    'ai/playbook?name=delete%20every%20device',
    'ai/playbook?name=%2F',
    'ai/playbook?name=%2F%20delete%20every%20device',
    'ai/playbook?name=%2Fa%0Adelete%20every%20device',
    'ai/chat?name=%2Fdisk-cleanup',
    `ai/playbook?name=%2Fdisk-cleanup%20${BIDI_OVERRIDE}evorppa`,
    `ai/playbook?name=%2Fdisk-cleanup%20delete${ZERO_WIDTH_SPACE}`,
    `ai/playbook?name=%2Fdisk-cleanup%20${BYTE_ORDER_MARK}delete`,
    `ai/playbook?name=%2Fdisk-cleanup%20${TAG_LETTER}`,
    `ai/playbook?name=%2Fdisk-cleanup%20C%3A${HANGUL_FILLER}${HANGUL_FILLER}`,
    `ai/playbook?name=%2Fdisk-cleanup%20a${LINE_SEPARATOR}b`,
    `ai/playbook?name=%2Fa%20${'b'.repeat(300)}`,
    `ai/playbook?name=%2F${'a'.repeat(65)}`,
    `ai/playbook?name=%2Fa&source=${'b'.repeat(4000)}`,
    // Actions no version knows yet.
    'ai/ask?text=hello',
    'script/run?id=1',
    'ticket/delete?id=1',
    'device/remote-shell?id=1',
    // Records named by something that is not an id.
    'ticket/view',
    'ticket/view?id=',
    'ticket/view?id=..%2F..%2Fsettings%3Fa',
    'device/view?id=a%20b',
    // A page named by something that is not an address inside the app.
    'page/view',
    'page/view?path=',
    'page/view?path=incidents',
    'page/view?path=%2F',
    'page/view?path=%2F%2Fevil.example%2Fa',
    'page/view?path=%2F%5Cevil.example',
    'page/view?path=https%3A%2F%2Fevil.example%2Fa',
    'page/view?path=javascript%3Aalert(1)',
    'page/view?path=%2Fincidents%2F..%2Fauth',
    'page/view?path=%2Fincidents%2F%252e%252e%2Fauth',
    'page/view?path=%2Fincidents%23a',
    'page/view?path=%2Fincidents%3Fid%3D1%0A2',
    `page/view?path=%2Fincidents%3Fid%3D${'a'.repeat(1100)}`,
    // A workspace that cannot be read: the action would run in another one.
    'ticket/view?id=1&tenant=javascript%3Aalert(1)',
  ].flatMap(both),
  https('ticket/view?id=1&app=fae'),
  https('ai/playbook?name=%2Fa&app=other'),
];

const notAppLinks: string[] = [
  '',
  'openframe://ai/playbook?name=%2Fa',
  'com.openframe.app://ai/playbook?name=%2Fa',
  'https://ai/playbook?name=%2Fa',
  'http://hub.openframe.ai/open/ai/playbook?name=%2Fa',
  'https://hub.openframe.ai/roadmap',
  'https://hub.openframe.ai/opening',
  'https://hub.openframe.ai.evil.example/open/ai/playbook?name=%2Fa',
  'https://evil.example/open/ai/playbook?name=%2Fa',
  'https://acme.openframe.ai/open/ai/playbook?name=%2Fa',
  '/open/ai/playbook?name=%2Fa',
  `javascript${':'}alert(1)`,
];

export const APP_LINK_CASES = { accepted, openOnly, notAppLinks } as const;
