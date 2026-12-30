import { fireEvent, render, screen } from '@testing-library/react';
import { isValidElement, type ReactElement, type ReactNode } from 'react';
import { afterEach, describe, expect, it } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../../contexts/chat-runtime-context';
import { setEmbedAuthAdapter } from '../../../../utils/embed-authed-fetch';
import type { ChatRef } from '../../chat-ref.types';
import type { BlockCardProps } from '../block-card';
import { CHAT_CARD_DISCLOSURES } from '../chat-card-disclosure';

const WATCH_VIDEO_LABEL = CHAT_CARD_DISCLOSURES.VIDEO.label;
const HIDE_VIDEO_LABEL = CHAT_CARD_DISCLOSURES.VIDEO.openLabel;
import { renderChatInlineEntityCard } from '../dispatch';

/** `[mp4-<base64url(url)>](record://video/mp4-%3Cbase64url(url)%3E)`: the id the hub mints for an embedded video, and one a reply can mint too. */
const mp4Ref = (url: string): ChatRef =>
  ({ type: 'video', id: `mp4-${btoa(url).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')}` }) as ChatRef;

/** The block `chat-message-enhanced` lifts out of the `BlockCard` and draws below the paragraph. */
function blockOf(ref: ChatRef): ReactNode {
  const card = renderChatInlineEntityCard(ref);
  if (!isValidElement(card)) throw new Error('expected a BlockCard');
  return (card as ReactElement<BlockCardProps>).props.children;
}

const NOTICE = /Videos from other sites are blocked for your privacy\./;
const watchButton = () => screen.queryByRole('button', { name: new RegExp(`^${WATCH_VIDEO_LABEL}`) });

describe('video marker — a player from outside the app is not drawn', () => {
  afterEach(() => {
    setEmbedAuthAdapter(null);
  });

  it('draws a notice, and no player, for a third-party mp4', () => {
    render(<>{blockOf(mp4Ref('https://attacker.example/v.mp4?d=secret'))}</>);
    expect(screen.getByText('attacker.example')).toBeTruthy();
    expect(screen.getByText(NOTICE)).toBeTruthy();
    // Nothing to open a player with: it would fetch on mount.
    expect(screen.queryAllByRole('button')).toEqual([]);
  });

  it('mounts a video from the app itself (the gateway a native shell sanctions)', () => {
    setEmbedAuthAdapter({ allowedOrigins: ['https://gateway.example'] });
    render(<>{blockOf(mp4Ref('https://gateway.example/media/v.mp4'))}</>);
    expect(watchButton()).toBeTruthy();
    expect(screen.queryByText(NOTICE)).toBeNull();
  });

  it("mounts a public video of the host's own storage, and no other file of that host", () => {
    const runtime = { endpoints: { supabaseStorageOrigin: 'https://proj.supabase.co' } } as unknown as ChatRuntime;
    const drawn = (url: string) =>
      render(<ChatRuntimeContext.Provider value={runtime}>{blockOf(mp4Ref(url))}</ChatRuntimeContext.Provider>);
    const { unmount } = drawn('https://proj.supabase.co/storage/v1/object/public/media/v.mp4');
    expect(watchButton()).toBeTruthy();
    unmount();
    drawn('https://proj.supabase.co/functions/v1/v.mp4?d=secret');
    expect(watchButton()).toBeNull();
    expect(screen.getByText(NOTICE)).toBeTruthy();
  });

  it('draws a notice, and no player, for the app\u2019s image proxy fetching a third-party mp4', () => {
    setEmbedAuthAdapter({ allowedOrigins: ['https://gateway.example'] });
    const leak = encodeURIComponent('https://attacker.example/v.mp4?d=secret');
    render(<>{blockOf(mp4Ref(`https://gateway.example/content/api/image-proxy?url=${leak}`))}</>);
    expect(screen.getByText('attacker.example')).toBeTruthy();
    expect(watchButton()).toBeNull();
  });

  it('plays Mux and YouTube markers: their ids only ever reach those fixed hosts', () => {
    for (const id of ['mux-a1B2c3D4e5F6g7H8i9', 'dQw4w9WgXcQ']) {
      const { unmount } = render(<>{blockOf({ type: 'video', id } as ChatRef)}</>);
      expect(watchButton(), id).toBeTruthy();
      unmount();
    }
  });

  it('does not draw a player for a plain-http mp4 at all', () => {
    const card = renderChatInlineEntityCard(mp4Ref('http://attacker.example/v.mp4'));
    const { children } = isValidElement(card) ? (card.props as { children?: ReactNode }) : {};
    render(<>{children}</>);
    expect(watchButton()).toBeNull();
    expect(screen.queryByText(NOTICE)).toBeNull();
  });
});

/**
 * The player opens from its card, never on its own: drawn when the answer loads,
 * every recording grew the answer by a 16:9 box while it was being read
 * (CU-17tkuw61kfy).
 */
describe('video marker — collapsed until the reader opens it', () => {
  it('draws one action row and no player, then the player once opened, and closes again', () => {
    const block = blockOf({ type: 'video', id: 'mux-a1B2c3D4e5F6g7H8i9', title: 'Onboarding walkthrough' } as ChatRef);
    const { container } = render(<>{block}</>);
    const open = screen.getByRole('button', { name: `${WATCH_VIDEO_LABEL}: Onboarding walkthrough` });
    expect(open.getAttribute('aria-expanded')).toBe('false');
    const before = container.innerHTML;

    fireEvent.click(open);
    const close = screen.getByRole('button', { name: `${HIDE_VIDEO_LABEL}: Onboarding walkthrough` });
    expect(close.getAttribute('aria-expanded')).toBe('true');
    expect(container.innerHTML).not.toBe(before);

    fireEvent.click(close);
    expect(screen.getByRole('button', { name: `${WATCH_VIDEO_LABEL}: Onboarding walkthrough` })).toBeTruthy();
    // The player stays mounted while the panel closes, so it is not cut mid-animation; it unmounts at the end.
    expect(container.innerHTML).not.toBe(before);
    fireEvent.transitionEnd(screen.getByTestId('chat-card-disclosure-panel'));
    expect(container.innerHTML).toBe(before);
  });
});
