/**
 * Where focus goes when the gallery closes (CU-17tkuw6eddf): back to the element that had it when the gallery opened
 * (the thumbnail), whichever way it closes; and Esc closes the gallery once, and nothing under it. (The backdrop
 * click goes through the same close; it has no role a query reaches, so the live check covers it.)
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ImageGalleryModal } from '../image-gallery-modal';

const IMAGES = ['/a.png', '/b.png'];

function Thread({ onClose, keepThumbnail = true }: { onClose?: () => void; keepThumbnail?: boolean }) {
  const [open, setOpen] = useState(false);
  return (
    <div>
      {(keepThumbnail || !open) && (
        <button type="button" onClick={() => setOpen(true)}>
          Thumbnail
        </button>
      )}
      <ImageGalleryModal
        images={IMAGES}
        isOpen={open}
        showCloseButton
        onClose={() => {
          onClose?.();
          setOpen(false);
        }}
      />
    </div>
  );
}

const thumbnail = () => screen.getByRole('button', { name: 'Thumbnail' });

function openFromThumbnail() {
  thumbnail().focus();
  fireEvent.click(thumbnail());
}

describe('ImageGalleryModal focus', () => {
  const listeners: ((event: KeyboardEvent) => void)[] = [];
  afterEach(() => {
    for (const listener of listeners.splice(0)) document.removeEventListener('keydown', listener);
  });

  it('the Close button puts focus back on the thumbnail', () => {
    render(<Thread />);
    openFromThumbnail();
    const close = screen.getByRole('button', { name: 'Close' });
    close.focus();
    fireEvent.click(close);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(thumbnail()).toHaveFocus();
  });

  it('Esc closes it once and puts focus back on the thumbnail', () => {
    const onClose = vi.fn();
    render(<Thread onClose={onClose} />);
    openFromThumbnail();
    const close = screen.getByRole('button', { name: 'Close' });
    close.focus();
    fireEvent.keyDown(close, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(thumbnail()).toHaveFocus();
  });

  it('Esc is not heard by a document listener under it (a sheet that closes on Esc)', () => {
    const sheetEscape = vi.fn();
    const listener = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !event.defaultPrevented) sheetEscape();
    };
    document.addEventListener('keydown', listener);
    listeners.push(listener);

    render(<Thread />);
    openFromThumbnail();
    fireEvent.keyDown(document, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(sheetEscape).not.toHaveBeenCalled();
  });

  it('an opener that left the page gets no focus, and nothing throws', () => {
    render(<Thread keepThumbnail={false} />);
    openFromThumbnail();
    expect(() => fireEvent.click(screen.getByRole('button', { name: 'Close' }))).not.toThrow();
    expect(screen.queryByRole('dialog')).toBeNull();
    // The thumbnail drawn after the close is a new element: the one that opened the gallery is gone, so none gets focus.
    expect(thumbnail()).not.toHaveFocus();
  });
});
