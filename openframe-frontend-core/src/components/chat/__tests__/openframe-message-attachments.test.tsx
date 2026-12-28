/**
 * A sent OpenFrame message's files: file tiles first, then the 112px image grid; an image opens the lightbox, any
 * other file goes to the host's `onOpenAttachment`. An image with no picture of its own is drawn at the address the
 * host resolves (`resolveAttachmentPreview`), or as a file. Drawn under a user bubble only when the message carries them.
 */

import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { OpenFrameMessageAttachment } from '../../../chat-protocol/attachment-profiles';
import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { FileImageIcon } from '../../icons-v2-generated/documents';
import { ChatMessageEnhanced } from '../chat-message-enhanced';
import { ChatMessageList } from '../chat-message-list';
import { OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS } from '../hooks/use-openframe-attachment-previews';
import { OpenFrameMessageAttachments, singlePictureBoxStyle } from '../openframe-message-attachments';

const attachments: OpenFrameMessageAttachment[] = [
  { id: 'f1', name: 'dns-trace.log', mediaType: 'text/plain', size: 24 * 1024 },
  {
    id: 'i1',
    name: 'screen-0921-1142.png',
    mediaType: 'image/png',
    thumbnailUrl: '/thumbs/i1',
    previewUrl: '/full/i1',
  },
  { id: 'i2', name: 'event-viewer.png', mediaType: 'image/png', thumbnailUrl: '/thumbs/i2' },
  { id: 'f2', name: 'speed-up-checklist.pdf', mediaType: 'application/pdf' },
];

describe('OpenFrameMessageAttachments: one picture at its own shape', () => {
  const banner: OpenFrameMessageAttachment = {
    id: 'b1',
    name: 'banner.png',
    mediaType: 'image/png',
    thumbnailUrl: '/thumbs/b1',
    width: 713,
    height: 45,
  };
  const boxOf = (name: string) => screen.getByRole('button', { name: `Open ${name}` });

  it('draws the only picture of known size at its own shape, never wider than itself or taller than the cap', () => {
    render(<OpenFrameMessageAttachments attachments={[banner]} />);
    const box = boxOf('banner.png');
    expect(box).not.toHaveClass('h-28');
    expect(box.style.aspectRatio).toBe('713 / 45');
    // The floor is its own height: a 45px banner is never enlarged to 80.
    expect(box.style.minHeight).toBe('45px');
  });

  it('sizes the box by the column, its own width and the width the height cap allows', () => {
    // jsdom drops a CSS `min()` width, so the rule is read where it is made.
    expect(singlePictureBoxStyle({ width: 713, height: 45 }).width).toBe(`min(100%, 713px, ${(320 * 713) / 45}px)`);
  });

  it('caps a long screenshot at the height cap by narrowing it, and floors a panorama at the minimum side', () => {
    render(
      <OpenFrameMessageAttachments
        attachments={[
          { id: 't1', name: 'tall.png', mediaType: 'image/png', thumbnailUrl: '/t', width: 1080, height: 5000 },
        ]}
      />,
    );
    expect(singlePictureBoxStyle({ width: 1080, height: 5000 }).width).toBe(
      `min(100%, 1080px, ${(320 * 1080) / 5000}px)`,
    );
    expect(boxOf('tall.png').style.minHeight).toBe('80px');
  });

  it('keeps the square grid for several pictures, and for a picture of unknown size', () => {
    const { unmount } = render(
      <OpenFrameMessageAttachments attachments={[banner, { ...banner, id: 'b2', name: 'second.png' }]} />,
    );
    expect(boxOf('banner.png')).toHaveClass('h-28', 'w-28');
    expect(boxOf('banner.png').style.aspectRatio).toBe('');
    unmount();
    render(<OpenFrameMessageAttachments attachments={[{ ...banner, width: undefined, height: undefined }]} />);
    expect(boxOf('banner.png')).toHaveClass('h-28', 'w-28');
  });
});

describe('OpenFrameMessageAttachments', () => {
  it('draws the file tiles first, then the image grid, aligned to the message side', () => {
    render(<OpenFrameMessageAttachments attachments={attachments} align="end" />);
    const [files, images] = screen.getAllByRole('list');
    expect(files).toHaveAccessibleName('Attached files');
    expect(images).toHaveAccessibleName('Attached images');
    expect(files).toHaveClass('justify-end');
    expect(within(files).getByRole('group', { name: 'dns-trace.log, file, 24 KB' })).toBeInTheDocument();
    // An unknown size reads as the type.
    expect(within(files).getByRole('group', { name: 'speed-up-checklist.pdf, file, PDF' })).toBeInTheDocument();
    expect(
      within(images)
        .getAllByRole('img')
        .map(img => img.getAttribute('src')),
    ).toEqual(['/thumbs/i1', '/thumbs/i2']);
  });

  it('has no × and no token count on a sent tile', () => {
    render(<OpenFrameMessageAttachments attachments={attachments} onOpenAttachment={() => {}} />);
    expect(screen.queryByRole('button', { name: /^Remove / })).toBeNull();
    expect(screen.queryByText(/tokens/)).toBeNull();
  });

  it('hands a file click to the host', () => {
    const onOpen = vi.fn();
    render(<OpenFrameMessageAttachments attachments={attachments} onOpenAttachment={onOpen} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open speed-up-checklist.pdf' }));
    expect(onOpen).toHaveBeenCalledWith(attachments[3]);
  });

  it('opens an image in the lightbox, at its full picture, and closes it', () => {
    const onOpen = vi.fn();
    render(<OpenFrameMessageAttachments attachments={attachments} onOpenAttachment={onOpen} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open screen-0921-1142.png' }));
    expect(onOpen).not.toHaveBeenCalled();
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', '/full/i1');
    expect(screen.getByRole('button', { name: 'Next image' })).toBeInTheDocument();
    fireEvent.keyDown(document, { key: 'Escape' });
    expect(screen.queryByAltText('Screenshot 1')).toBeNull();
  });

  it('gives the lightbox a Close button and a Download that hands the image shown to the host', () => {
    const onOpen = vi.fn();
    render(<OpenFrameMessageAttachments attachments={attachments} onOpenAttachment={onOpen} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open screen-0921-1142.png' }));
    fireEvent.click(screen.getByRole('button', { name: 'Download' }));
    expect(onOpen).toHaveBeenLastCalledWith(attachments[1]);
    fireEvent.click(screen.getByRole('button', { name: 'Next image' }));
    fireEvent.click(screen.getByRole('button', { name: 'Download' }));
    expect(onOpen).toHaveBeenLastCalledWith(attachments[2]);
    fireEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(screen.queryByAltText('Screenshot 2')).toBeNull();
  });

  it('offers no Download in the lightbox when the host cannot open files, but still the Close', () => {
    render(<OpenFrameMessageAttachments attachments={attachments} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open screen-0921-1142.png' }));
    expect(screen.queryByRole('button', { name: 'Download' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Close' })).toBeInTheDocument();
  });

  it('treats an image with no picture as a file', () => {
    const onOpen = vi.fn();
    const bare = { id: 'i3', name: 'raw.png', mediaType: 'image/png' };
    const { container } = render(<OpenFrameMessageAttachments attachments={[bare]} onOpenAttachment={onOpen} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open raw.png' }));
    expect(onOpen).toHaveBeenCalledWith(bare);
    // Led by the image icon, not the generic file icon.
    const imageIcon = render(<FileImageIcon size={24} className="text-ods-text-secondary" />).container.innerHTML;
    expect(container.innerHTML).toContain(imageIcon);
  });
});

/** The resolver's answer for an attachment, as a host's signed link would read. */
const linkOf = (attachment: OpenFrameMessageAttachment, version = 1) =>
  `https://storage.example/${attachment.id}?v=${version}`;

/** Past the backend's 15-minute link, and so past the store's freshness. */
const LAPSED = 16 * 60_000;

/** Lets the resolver's answer (a few promise hops) reach the store and the thread. */
const settle = () =>
  act(async () => {
    for (let hop = 0; hop < 5; hop++) await Promise.resolve();
  });

interface HeldCall {
  done: (url: string) => void;
  fail: (error: Error) => void;
}

/** A resolver the test answers by hand, call by call. */
function heldResolver() {
  const calls: HeldCall[] = [];
  const resolve = vi.fn(
    (_: OpenFrameMessageAttachment) =>
      new Promise<string>((done, fail) => {
        calls.push({ done, fail });
      }),
  );
  return { resolve, calls };
}

/** What the lightbox announces about the image shown. */
const lightboxStatus = () => within(screen.getByRole('dialog')).getByRole('status');

// The store is module-wide and keyed by attachment id: each test uses ids of its own.
describe('OpenFrameMessageAttachments with a host that resolves pictures', () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it('draws a box while the host resolves a bare image, then its thumbnail at the answer, asked once', async () => {
    let answer: (url: string) => void = () => {};
    const resolve = vi.fn(
      (_: OpenFrameMessageAttachment) =>
        new Promise<string>(done => {
          answer = done;
        }),
    );
    const bare = { id: 'p1', name: 'shot.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();

    const images = screen.getByRole('list', { name: 'Attached images' });
    expect(screen.queryByRole('list', { name: 'Attached files' })).toBeNull();
    const cell = within(images).getByRole('listitem');
    expect(within(cell).queryByRole('button')).toBeNull();
    expect(cell.innerHTML).toContain('ods-skeleton');
    expect(cell.innerHTML).toContain('h-28 w-28');

    await act(() => Promise.resolve(answer('https://storage.example/p1')));
    const thumbnail = within(images).getByRole('img', { name: 'shot.png' });
    expect(thumbnail).toHaveAttribute('src', 'https://storage.example/p1');
    expect(thumbnail).toHaveAttribute('width', '112');
    expect(resolve).toHaveBeenCalledTimes(1);
    expect(resolve).toHaveBeenCalledWith(bare);
  });

  it('opens the resolved pictures in the lightbox, steps through them, and downloads the one shown', async () => {
    const onOpen = vi.fn();
    const first = { id: 'p2a', name: 'a.png', mediaType: 'image/png' };
    const second = { id: 'p2b', name: 'b.webp', mediaType: 'image/webp' };
    render(
      <OpenFrameMessageAttachments
        attachments={[first, second]}
        onOpenAttachment={onOpen}
        resolveAttachmentPreview={attachment => Promise.resolve(linkOf(attachment))}
      />,
    );
    await settle();

    fireEvent.click(screen.getByRole('button', { name: 'Open a.png' }));
    expect(onOpen).not.toHaveBeenCalled();
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', linkOf(first));
    fireEvent.click(screen.getByRole('button', { name: 'Next image' }));
    expect(screen.getByAltText('Screenshot 2')).toHaveAttribute('src', linkOf(second));
    fireEvent.click(screen.getByRole('button', { name: 'Download' }));
    expect(onOpen).toHaveBeenLastCalledWith(second);
    fireEvent.click(screen.getByRole('button', { name: 'Previous image' }));
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', linkOf(first));
  });

  it('draws the file tile when the host has no picture, and hands its click to the host', async () => {
    const onOpen = vi.fn();
    const bare = { id: 'p3', name: 'gone.png', mediaType: 'image/png' };
    render(
      <OpenFrameMessageAttachments
        attachments={[bare]}
        onOpenAttachment={onOpen}
        resolveAttachmentPreview={() => Promise.reject(new Error('TYPE_NOT_ALLOWED'))}
      />,
    );
    await settle();

    expect(screen.queryByRole('list', { name: 'Attached images' })).toBeNull();
    const files = screen.getByRole('list', { name: 'Attached files' });
    fireEvent.click(within(files).getByRole('button', { name: 'Open gone.png' }));
    expect(onOpen).toHaveBeenCalledWith(bare);
  });

  it('asks once for an image shown twice or shown again, and anew once the answer is stale and let go', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p4', name: 'twice.png', mediaType: 'image/png' };
    const shown = () => (
      <>
        <OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />
        <OpenFrameMessageAttachments attachments={[{ ...bare }]} resolveAttachmentPreview={resolve} />
      </>
    );
    const view = render(shown());
    await settle();
    expect(resolve).toHaveBeenCalledTimes(1);
    expect(screen.getAllByRole('img', { name: 'twice.png' }).map(img => img.getAttribute('src'))).toEqual([
      linkOf(bare, 1),
      linkOf(bare, 1),
    ]);

    view.unmount();
    const { unmount } = render(shown());
    expect(screen.getAllByRole('img', { name: 'twice.png' })).toHaveLength(2);
    expect(resolve).toHaveBeenCalledTimes(1);

    unmount();
    act(() => {
      vi.advanceTimersByTime(OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS);
    });
    render(shown());
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.getAllByRole('img', { name: 'twice.png' })[0]).toHaveAttribute('src', linkOf(bare, 2));
  });

  it('keeps a picture shown past its lifetime, and asks again only when a thread mounts after it was let go', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p5', name: 'open.png', mediaType: 'image/png' };
    const view = render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();

    act(() => {
      vi.advanceTimersByTime(OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS);
    });
    // A thread re-read maps the same files into new objects, with a new inline resolver.
    view.rerender(
      <OpenFrameMessageAttachments attachments={[{ ...bare }]} resolveAttachmentPreview={a => resolve(a)} />,
    );
    await settle();
    expect(resolve).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('img', { name: 'open.png' })).toHaveAttribute('src', linkOf(bare, 1));

    view.unmount();
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.getByRole('img', { name: 'open.png' })).toHaveAttribute('src', linkOf(bare, 2));
  });

  it('asks again once when the picture does not load, then draws the file', async () => {
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p6', name: 'expired.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();

    fireEvent.error(screen.getByRole('img', { name: 'expired.png' }));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    const retried = screen.getByRole('img', { name: 'expired.png' });
    expect(retried).toHaveAttribute('src', linkOf(bare, 2));
    expect(retried).toBeVisible();

    fireEvent.error(retried);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.queryByRole('img', { name: 'expired.png' })).toBeNull();
    const files = screen.getByRole('list', { name: 'Attached files' });
    expect(within(files).getByRole('group', { name: 'expired.png, image, PNG' })).toBeInTheDocument();
  });

  it('draws the file when the host answers again with the address that did not load', async () => {
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) => Promise.resolve(linkOf(attachment)));
    const bare = { id: 'p7', name: 'same.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();

    fireEvent.error(screen.getByRole('img', { name: 'same.png' }));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.queryByRole('img', { name: 'same.png' })).toBeNull();
    expect(screen.getByRole('list', { name: 'Attached files' })).toBeInTheDocument();
  });

  it('opens a picture whose link lapsed at a new link: a box until it comes, never the old one, by the clock alone', async () => {
    // No timer runs: a laptop that slept past the link's life.
    vi.useFakeTimers({ toFake: ['Date'] });
    const answers: ((url: string) => void)[] = [];
    const resolve = vi.fn(
      (_: OpenFrameMessageAttachment) =>
        new Promise<string>(done => {
          answers.push(done);
        }),
    );
    const bare = { id: 'p8', name: 'lapsed.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();
    answers[0](linkOf(bare, 1));
    await settle();

    // Fresh: the lightbox opens at once, at the thumbnail's link, and asks nothing.
    fireEvent.click(screen.getByRole('button', { name: 'Open lapsed.png' }));
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', linkOf(bare, 1));
    fireEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(resolve).toHaveBeenCalledTimes(1);

    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.click(screen.getByRole('button', { name: 'Open lapsed.png' }));
    // From its first frame the lightbox draws its box, never the lapsed link.
    expect(screen.queryByAltText('Screenshot 1')).toBeNull();
    expect(screen.getByText('Loading image')).toBeInTheDocument();
    // The thumbnail keeps the picture it drew.
    expect(screen.getByAltText('lapsed.png')).toHaveAttribute('src', linkOf(bare, 1));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);

    answers[1](linkOf(bare, 2));
    await settle();
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', linkOf(bare, 2));
    expect(screen.getByAltText('lapsed.png')).toHaveAttribute('src', linkOf(bare, 2));
  });

  it('asks first for the link of an image stepped to in the lightbox once it lapsed', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const first = { id: 'p9a', name: 'first.png', mediaType: 'image/png' };
    const second = { id: 'p9b', name: 'second.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[first, second]} resolveAttachmentPreview={resolve} />);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);

    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.click(screen.getByRole('button', { name: 'Open first.png' }));
    await settle();
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', linkOf(first, 3));

    fireEvent.click(screen.getByRole('button', { name: 'Next image' }));
    expect(screen.queryByAltText('Screenshot 2')).toBeNull();
    expect(screen.getByText('Loading image')).toBeInTheDocument();
    await settle();
    expect(screen.getByAltText('Screenshot 2')).toHaveAttribute('src', linkOf(second, 4));
    expect(resolve).toHaveBeenCalledTimes(4);
  });

  it('keeps the thumbnail and shows the failure in the lightbox when the host has no new link, and asks on the next opening', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    let refuse = false;
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      refuse ? Promise.reject(new Error('NETWORK')) : Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p10', name: 'refused.png', mediaType: 'image/png' };
    render(
      <OpenFrameMessageAttachments
        attachments={[bare]}
        onOpenAttachment={vi.fn()}
        resolveAttachmentPreview={resolve}
      />,
    );
    await settle();

    vi.setSystemTime(Date.now() + LAPSED);
    refuse = true;
    fireEvent.click(screen.getByRole('button', { name: 'Open refused.png' }));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(lightboxStatus()).toHaveTextContent('Failed to load image');
    expect(screen.getByAltText('refused.png')).toHaveAttribute('src', linkOf(bare, 1));

    fireEvent.click(screen.getByRole('button', { name: 'Close' }));
    refuse = false;
    fireEvent.click(screen.getByRole('button', { name: 'Open refused.png' }));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(3);
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', linkOf(bare, 3));
  });

  it('asks again each time a thumbnail does not load at a link that lapsed, and never draws the file for it', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p11', name: 'late.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();

    /** One round: the link lapses, the thumbnail does not load at it, and it is drawn at the next link it asked for. */
    const failAtLapsedLink = async (nextVersion: number) => {
      vi.setSystemTime(Date.now() + LAPSED);
      fireEvent.error(screen.getByAltText('late.png'));
      await settle();
      expect(resolve).toHaveBeenCalledTimes(nextVersion);
      expect(screen.getByAltText('late.png')).toHaveAttribute('src', linkOf(bare, nextVersion));
    };

    await failAtLapsedLink(2);
    await failAtLapsedLink(3);
    expect(screen.queryByRole('list', { name: 'Attached files' })).toBeNull();
  });

  it('holds the lightbox images in place when one is drawn as a file while it is open', async () => {
    const onOpen = vi.fn();
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const first = { id: 'p12a', name: 'gone.png', mediaType: 'image/png' };
    const second = { id: 'p12b', name: 'kept.png', mediaType: 'image/png' };
    render(
      <OpenFrameMessageAttachments
        attachments={[first, second]}
        onOpenAttachment={onOpen}
        resolveAttachmentPreview={resolve}
      />,
    );
    await settle();
    fireEvent.click(screen.getByRole('button', { name: 'Open kept.png' }));

    // The first image fails twice at a fresh link: it turns into a file under the open lightbox.
    fireEvent.error(screen.getByAltText('gone.png'));
    await settle();
    fireEvent.error(screen.getByAltText('gone.png'));
    await settle();
    expect(screen.getByRole('list', { name: 'Attached files' })).toBeInTheDocument();

    expect(screen.getByText('2 / 2')).toBeInTheDocument();
    expect(screen.getByAltText('Screenshot 2')).toHaveAttribute('src', linkOf(second, 2));
    fireEvent.click(screen.getByRole('button', { name: 'Download' }));
    expect(onOpen).toHaveBeenLastCalledWith(second);
    fireEvent.click(screen.getByRole('button', { name: 'Previous image' }));
    expect(lightboxStatus()).toHaveTextContent('Failed to load image');
  });

  it('asks for the link of the image stepped back to when an image before it was drawn as a file', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const gone = { id: 'p13a', name: 'gone.png', mediaType: 'image/png' };
    const kept = { id: 'p13b', name: 'kept.png', mediaType: 'image/png' };
    const last = { id: 'p13c', name: 'last.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[gone, kept, last]} resolveAttachmentPreview={resolve} />);
    await settle();
    fireEvent.click(screen.getByRole('button', { name: 'Open last.png' }));
    fireEvent.error(screen.getByAltText('gone.png'));
    await settle();
    fireEvent.error(screen.getByAltText('gone.png'));
    await settle();
    expect(screen.getByRole('list', { name: 'Attached files' })).toBeInTheDocument();

    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.click(screen.getByRole('button', { name: 'Previous image' }));
    expect(screen.queryByAltText('Screenshot 2')).toBeNull();
    expect(screen.getByText('Loading image')).toBeInTheDocument();
    await settle();
    expect(screen.getByAltText('Screenshot 2')).toHaveAttribute('src', linkOf(kept, 5));
  });

  it('asks once for a lapsed picture opened again before its new link came', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const { resolve, calls } = heldResolver();
    const bare = { id: 'p14', name: 'twice.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();
    calls[0].done(linkOf(bare, 1));
    await settle();

    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.click(screen.getByRole('button', { name: 'Open twice.png' }));
    await settle();
    fireEvent.click(screen.getByRole('button', { name: 'Close' }));
    fireEvent.click(screen.getByRole('button', { name: 'Open twice.png' }));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.getByText('Loading image')).toBeInTheDocument();
  });

  it('keeps asking for a lapsed picture across a thread that remounts, and draws the answer it waited for', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const { resolve, calls } = heldResolver();
    const bare = { id: 'p15', name: 'remount.png', mediaType: 'image/png' };
    const thread = <OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />;
    const { unmount } = render(thread);
    await settle();
    calls[0].done(linkOf(bare, 1));
    await settle();

    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.click(screen.getByRole('button', { name: 'Open remount.png' }));
    await settle();
    unmount();
    render(thread);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    calls[1].done(linkOf(bare, 2));
    await settle();
    expect(screen.getByAltText('remount.png')).toHaveAttribute('src', linkOf(bare, 2));
  });

  it('keeps the answer it asked for when the drop timer of the lapsed link fires after the thread let go', async () => {
    // The browser's timers lag the wall clock after a sleep: the link lapsed by the clock while its timer is still due.
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    const { resolve, calls } = heldResolver();
    const bare = { id: 'p22', name: 'slept.png', mediaType: 'image/png' };
    const thread = <OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />;
    const { unmount } = render(thread);
    await settle();
    calls[0].done(linkOf(bare, 1));
    await settle();

    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.click(screen.getByRole('button', { name: 'Open slept.png' }));
    await settle();
    unmount();
    vi.advanceTimersByTime(OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS);
    calls[1].done(linkOf(bare, 2));
    await settle();

    render(thread);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.getByAltText('slept.png')).toHaveAttribute('src', linkOf(bare, 2));
  });

  it.each<[string, string, (call: HeldCall, lapsed: string) => void]>([
    ['refuses', 'p16a', call => call.fail(new Error('NETWORK'))],
    ['answers with the lapsed link', 'p16b', (call, lapsed) => call.done(lapsed)],
  ])(
    'waits for the link the lightbox asked for when a thumbnail does not load at the lapsed one, and draws the file when the host %s',
    async (_, id, answer) => {
      vi.useFakeTimers({ toFake: ['Date'] });
      const { resolve, calls } = heldResolver();
      const bare = { id, name: 'joined.png', mediaType: 'image/png' };
      render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
      await settle();
      calls[0].done(linkOf(bare, 1));
      await settle();

      vi.setSystemTime(Date.now() + LAPSED);
      fireEvent.click(screen.getByRole('button', { name: 'Open joined.png' }));
      await settle();
      fireEvent.error(screen.getByAltText('joined.png'));
      await settle();
      expect(resolve).toHaveBeenCalledTimes(2);

      answer(calls[1], linkOf(bare, 1));
      await settle();
      expect(screen.getByRole('list', { name: 'Attached files' })).toBeInTheDocument();
    },
  );

  it('gives a picture one more ask at each link asked for past a lapse', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p17', name: 'blip.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();
    fireEvent.error(screen.getByAltText('blip.png'));
    await settle();
    expect(screen.getByAltText('blip.png')).toHaveAttribute('src', linkOf(bare, 2));

    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.click(screen.getByRole('button', { name: 'Open blip.png' }));
    await settle();
    expect(screen.getByAltText('blip.png')).toHaveAttribute('src', linkOf(bare, 3));
    fireEvent.error(screen.getByAltText('blip.png'));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(4);
    expect(screen.getByAltText('blip.png')).toHaveAttribute('src', linkOf(bare, 4));
    expect(screen.queryByRole('list', { name: 'Attached files' })).toBeNull();
  });

  it('keeps a thumbnail that recovered from a lapsed link when a later lightbox ask is refused', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    let refuse = false;
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      refuse ? Promise.reject(new Error('NETWORK')) : Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p18', name: 'recovered.png', mediaType: 'image/png' };
    render(<OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />);
    await settle();
    vi.setSystemTime(Date.now() + LAPSED);
    fireEvent.error(screen.getByAltText('recovered.png'));
    await settle();
    expect(screen.getByAltText('recovered.png')).toHaveAttribute('src', linkOf(bare, 2));

    vi.setSystemTime(Date.now() + LAPSED);
    refuse = true;
    fireEvent.click(screen.getByRole('button', { name: 'Open recovered.png' }));
    await settle();
    expect(resolve).toHaveBeenCalledTimes(3);
    expect(lightboxStatus()).toHaveTextContent('Failed to load image');
    expect(screen.getByAltText('recovered.png')).toHaveAttribute('src', linkOf(bare, 2));
    expect(screen.queryByRole('list', { name: 'Attached files' })).toBeNull();
  });

  it('asks anew for a picture let go while fresh once the clock alone says its link lapsed', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p19', name: 'slept.png', mediaType: 'image/png' };
    const thread = <OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />;
    const { unmount } = render(thread);
    await settle();
    unmount();
    vi.setSystemTime(Date.now() + LAPSED);
    render(thread);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.getByAltText('slept.png')).toHaveAttribute('src', linkOf(bare, 2));
  });

  it('asks again on the next mount for a picture whose first ask was refused while shown', async () => {
    let refuse = true;
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) =>
      refuse ? Promise.reject(new Error('NETWORK')) : Promise.resolve(linkOf(attachment, resolve.mock.calls.length)),
    );
    const bare = { id: 'p20', name: 'refused-first.png', mediaType: 'image/png' };
    const thread = <OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />;
    const { unmount } = render(thread);
    await settle();
    expect(screen.getByRole('list', { name: 'Attached files' })).toBeInTheDocument();
    unmount();
    refuse = false;
    render(thread);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
    expect(screen.getByAltText('refused-first.png')).toHaveAttribute('src', linkOf(bare, 2));
  });

  it('asks again on the next mount for a picture whose first ask was refused after every thread let go', async () => {
    const { resolve, calls } = heldResolver();
    const bare = { id: 'p21', name: 'refused-late.png', mediaType: 'image/png' };
    const thread = <OpenFrameMessageAttachments attachments={[bare]} resolveAttachmentPreview={resolve} />;
    const { unmount } = render(thread);
    await settle();
    unmount();
    calls[0].fail(new Error('NETWORK'));
    await settle();
    render(thread);
    await settle();
    expect(resolve).toHaveBeenCalledTimes(2);
  });

  it('never asks for a file, or for an image that has a picture of its own', async () => {
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) => Promise.resolve(linkOf(attachment)));
    render(<OpenFrameMessageAttachments attachments={attachments} resolveAttachmentPreview={resolve} />);
    await settle();
    expect(resolve).not.toHaveBeenCalled();
    expect(
      within(screen.getByRole('list', { name: 'Attached images' }))
        .getAllByRole('img')
        .map(img => img.getAttribute('src')),
    ).toEqual(['/thumbs/i1', '/thumbs/i2']);
  });
});

describe('in the thread', () => {
  it('draws them under a user message that carries them', () => {
    render(
      <ChatMessageEnhanced
        role="user"
        parts={[{ type: 'text', text: 'Here are the files' }]}
        openframeAttachments={attachments}
      />,
    );
    expect(screen.getByTestId('openframe-message-attachments')).toBeInTheDocument();
  });

  it('draws nothing for a message without them', () => {
    render(<ChatMessageEnhanced role="user" parts={[{ type: 'text', text: 'Hi' }]} />);
    expect(screen.queryByTestId('openframe-message-attachments')).toBeNull();
  });

  it('reads them from the message metadata and forwards the open callback from the list', () => {
    const onOpen = vi.fn();
    const messages: ChatMessage[] = [
      {
        id: 'm1',
        role: 'user',
        parts: [{ type: 'text', text: 'Logs attached' }],
        metadata: { openframeAttachments: [attachments[0]] },
      },
    ];
    render(<ChatMessageList messages={messages} onOpenAttachment={onOpen} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open dns-trace.log' }));
    expect(onOpen).toHaveBeenCalledWith(attachments[0]);
  });

  it('forwards the picture resolver from the list to the message', async () => {
    const bare = { id: 't1', name: 'thread.png', mediaType: 'image/png' };
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) => Promise.resolve(linkOf(attachment)));
    const messages: ChatMessage[] = [
      {
        id: 'm2',
        role: 'user',
        parts: [{ type: 'text', text: 'Screenshot' }],
        metadata: { openframeAttachments: [bare] },
      },
    ];
    render(<ChatMessageList messages={messages} resolveAttachmentPreview={resolve} />);
    await settle();
    expect(resolve).toHaveBeenCalledWith(bare);
    expect(screen.getByRole('img', { name: 'thread.png' })).toHaveAttribute('src', linkOf(bare));
  });

  it('takes a resolver that arrives after the message first rendered', async () => {
    const bare = { id: 't2', name: 'late.png', mediaType: 'image/png' };
    const resolve = vi.fn((attachment: OpenFrameMessageAttachment) => Promise.resolve(linkOf(attachment)));
    const parts: ChatMessage['parts'] = [{ type: 'text', text: 'Screenshot' }];
    const openframeAttachments = [bare];
    const view = render(<ChatMessageEnhanced role="user" parts={parts} openframeAttachments={openframeAttachments} />);
    expect(screen.getByRole('list', { name: 'Attached files' })).toBeInTheDocument();

    view.rerender(
      <ChatMessageEnhanced
        role="user"
        parts={parts}
        openframeAttachments={openframeAttachments}
        resolveAttachmentPreview={resolve}
      />,
    );
    await settle();
    expect(resolve).toHaveBeenCalledWith(bare);
    expect(screen.getByRole('img', { name: 'late.png' })).toHaveAttribute('src', linkOf(bare));
  });
});
