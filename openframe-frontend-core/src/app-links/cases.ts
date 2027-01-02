/**
 * THE accepted and refused open links. The library's tests, the hub's launch page, the web app and Fae all run them, so
 * they cannot read a link differently.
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

/** Links that write a command, with the command. */
const commands: { url: string; command: string }[] = [
  ...[
    ['%2Fdisk-cleanup', '/disk-cleanup'],
    ['%2Fopensec%20a-b&link_source=opensec', '/opensec a-b'],
    // A command, then words: kept as they came, for the person to read before sending.
    ['%2Fdisk-cleanup%20free%20up%20space%20on%20drive%20C', '/disk-cleanup free up space on drive C'],
    // Words in any script, with their marks, punctuation and spaces, are kept as written.
    [
      encodeURIComponent('/disk-cleanup диск क्या don’t — ドライブ\u3000C\u00a0:'),
      '/disk-cleanup диск क्या don’t — ドライブ\u3000C\u00a0:',
    ],
  ].flatMap(([query, command = '']) => both(`ai/playbook?name=${query}`).map(url => ({ url, command }))),
  { url: 'openframe-console://AI/playbook/?name=%2Fopensec+a-b', command: '/opensec a-b' },
  { url: 'openframe-chat://ai/playbook?name=%2Fslow-laptop', command: '/slow-laptop' },
  { url: https('ai/playbook?name=%2Fslow-laptop&link_app=fae'), command: '/slow-laptop' },
];

/** A website writes these links, so what is not a command never reaches the message box. */
const refusedCommands: string[] = [
  'ai/playbook',
  'ai/playbook?name=',
  'ai/playbook?name=delete%20every%20device',
  'ai/playbook?name=%2F',
  'ai/playbook?name=%2F%20delete%20every%20device',
  'ai/playbook?name=%2Fa%0Adelete%20every%20device',
  `ai/playbook?name=%2Fdisk-cleanup%20${BIDI_OVERRIDE}evorppa`,
  `ai/playbook?name=%2Fdisk-cleanup%20delete${ZERO_WIDTH_SPACE}`,
  `ai/playbook?name=%2Fdisk-cleanup%20${BYTE_ORDER_MARK}delete`,
  `ai/playbook?name=%2Fdisk-cleanup%20${TAG_LETTER}`,
  `ai/playbook?name=%2Fdisk-cleanup%20C%3A${HANGUL_FILLER}${HANGUL_FILLER}`,
  `ai/playbook?name=%2Fdisk-cleanup%20a${LINE_SEPARATOR}b`,
  `ai/playbook?name=%2Fa%20${'b'.repeat(300)}`,
  `ai/playbook?name=%2F${'a'.repeat(65)}`,
].flatMap(both);

/** Links to a page, with its address in the app: any page, and everything its own address bar can hold. */
const pages: { url: string; address: string }[] = [
  ['customers', '/customers'],
  ['tickets/dialog?id=6710f2', '/tickets/dialog?id=6710f2'],
  ['Devices/details/?id=TWFjaGluZTox%3D%3D&tab=os', '/devices/details?id=TWFjaGluZTox%3D%3D&tab=os'],
  ['incidents?severity=HIGH&severity=CRITICAL', '/incidents?severity=HIGH&severity=CRITICAL'],
  // The page's own `source` stays the page's.
  ['software?source=agent&link_source=email', '/software?source=agent'],
  [
    'help-center/knowledge-base/getting-started/First-steps.md',
    '/help-center/knowledge-base/getting-started/First-steps.md',
  ],
].flatMap(([route = '', address = '']) => both(route).map(url => ({ url, address })));

/** Ours, so the app opens, and with no address in them: nothing else happens. */
const openOnly: string[] = [
  ...[
    '',
    'open',
    'download',
    // The desktop shells answer these themselves, a sign-in's return among them.
    'auth?devTicket=1',
    'notify?payload=1',
    `ai/playbook?name=%2Fa&link_source=${'b'.repeat(4000)}`,
    'incidents/../auth',
    'incidents/%2e%2e/auth',
    '/evil.example/a',
    'incidents%5C..%5Cauth',
    'https%3A%2F%2Fevil.example',
    // A workspace that cannot be read: the page would open in another one.
    'tickets/dialog?id=1&link_tenant=javascript%3Aalert(1)',
  ].flatMap(both),
  https('ai/playbook?name=%2Fa&link_app=other'),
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
  'https://hub.evil.example/open/ai/playbook?name=%2Fa',
  'https://acme.openframe.ai/open/ai/playbook?name=%2Fa',
  '/open/ai/playbook?name=%2Fa',
  `javascript${':'}alert(1)`,
];

export const APP_LINK_CASES = { commands, refusedCommands, pages, openOnly, notAppLinks } as const;
