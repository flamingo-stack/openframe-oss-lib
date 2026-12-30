/** A name an answer links once is a link everywhere the answer names it, through the real message and markdown engine. */
import { render, screen } from '@testing-library/react';
import type React from 'react';
import { describe, expect, it } from 'vitest';

import type { ChatPart } from '../../../chat-protocol/chat-message';
import { ChatMessageEnhanced } from '../chat-message-enhanced';

const NavLinkAnchor = ({ href, children }: React.AnchorHTMLAttributes<HTMLAnchorElement>) => (
  <a href={href}>{children}</a>
);
const renderRecordChip = ({ type, id, label }: { type: string; id: string; label: string }) => (
  <a href={`/${type}/${id}`}>{label}</a>
);
const ACME = '[Acme North](record://organization/o-1)';

function linksOf(parts: ChatPart[] | string, role: 'assistant' | 'user' = 'assistant', isTyping = false) {
  render(
    <ChatMessageEnhanced
      role={role}
      parts={typeof parts === 'string' ? [{ type: 'text', text: parts }] : parts}
      isTyping={isTyping}
      renderRecordChip={renderRecordChip}
      NavLinkAnchor={NavLinkAnchor}
    />,
  );
  return screen.queryAllByRole('link').map(link => `${link.textContent} -> ${link.getAttribute('href')}`);
}
const times = (count: number, link: string) => Array(count).fill(link);

describe('a name an answer links once', () => {
  it('is a link in every place it stands, before and after the one the answer wrote', () => {
    const text = [
      '## Handover for Acme North',
      'Acme North comes first, and **Acme North** is urgent.',
      '| Customer | Note |\n| --- | --- |\n| Acme North | belongs to Acme North |',
      `- [ ] Ask ${ACME}\n- Acme North's printer`,
      '> (Acme North), "Acme North" and Acme North.',
    ].join('\n\n');
    expect(linksOf(text)).toEqual(times(10, 'Acme North -> /organization/o-1'));
  });

  it.each([
    ['a device by its hostname', '[web-01](record://device/m-1)', 'Restart web-01.', 'web-01 -> /device/m-1'],
    [
      'a one-word customer',
      '[Default](record://organization/o-2)',
      'Run it for Default only.',
      'Default -> /organization/o-2',
    ],
    [
      'a script with brackets in its name',
      '[Clear Temp (30 days)](record://script/s-1)',
      'Run Clear Temp (30 days) now.',
      'Clear Temp (30 days) -> /script/s-1',
    ],
    ['a page of the app', '[Add Device](/devices/new)', 'Open Add Device first.', 'Add Device -> /devices/new'],
    ['a name written as code', '[web-01](record://device/m-1)', 'Restart `web-01`.', 'web-01 -> /device/m-1'],
  ])('covers %s', (_what, link, mention, expected) => {
    expect(linksOf(`${link} is it.\n\n${mention}`)).toEqual(times(2, expected));
  });

  it('is a link in the other parts of the message, and while it is still being written', () => {
    const parts: ChatPart[] = [
      { type: 'text', text: `${ACME} first.` },
      { type: 'text', text: 'Then Acme North again.\n\nAnd Acme North' },
    ];
    expect(linksOf(parts, 'assistant', true)).toEqual(times(3, 'Acme North -> /organization/o-1'));
  });

  it.each([
    ['part of a longer name', 'Acme Northern, web-010, my-web-01, web-01.acme.com, admin@web-01 and C:\\web-01\\x.'],
    ['other letters', 'By default, acme north is a phrase.'],
    ['a code block', '```\nssh web-01\n```'],
    ['words beside it in inline code', 'Run `ping web-01`.'],
    [
      'an existing link',
      '[about Acme North](https://example.com/a) and <a href="https://example.com/b">Acme North</a>.',
    ],
  ])('never links %s', (_what, text) => {
    const links = linksOf(`${ACME} and [web-01](record://device/m-1).\n\n${text}`);
    expect(links.filter(link => !link.includes('example.com'))).toEqual([
      'Acme North -> /organization/o-1',
      'web-01 -> /device/m-1',
    ]);
  });

  it('reads the longer of two names', () => {
    const text = `${ACME} and [Acme](record://organization/o-9).\n\nAcme North, then Acme.`;
    expect(linksOf(text).slice(2)).toEqual(['Acme North -> /organization/o-1', 'Acme -> /organization/o-9']);
  });

  it('leaves a name of two records as text, and a phrase or a one-word page name too', () => {
    const text = [
      `${ACME} and [Acme North](record://ticket/t-1), [this chat](record://chat/c-1), [Open](/tickets).`,
      'Acme North, this chat, Open.',
    ].join('\n\n');
    expect(linksOf(text)).toHaveLength(4);
  });

  it("leaves the user's own words alone, and an answer with no link", () => {
    expect(linksOf(`${ACME}, so Acme North.`, 'user')).toHaveLength(1);
  });
});
