import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { ImageGalleryModal } from '../image-gallery-modal';

const IMAGES = ['/a.png', '/b.png', '/c.png'];

/** What the gallery announces about the image shown. */
const galleryStatus = () => within(screen.getByRole('dialog')).getByRole('status');

describe('ImageGalleryModal', () => {
  it('loops with its arrows and the arrow keys: back from the first image is the last, next from the last is the first', () => {
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} />);
    expect(screen.getByText('1 / 3')).toBeTruthy();

    fireEvent.click(screen.getByLabelText('Previous image'));
    expect(screen.getByText('3 / 3')).toBeTruthy();

    fireEvent.click(screen.getByLabelText('Next image'));
    expect(screen.getByText('1 / 3')).toBeTruthy();

    fireEvent.keyDown(document, { key: 'ArrowLeft' });
    expect(screen.getByText('3 / 3')).toBeTruthy();
    fireEvent.keyDown(document, { key: 'ArrowRight' });
    expect(screen.getByText('1 / 3')).toBeTruthy();
  });

  it('shows no arrows for a single image, and the arrow keys step nowhere', () => {
    const onNavigate = vi.fn();
    render(<ImageGalleryModal images={['/a.png']} isOpen onClose={vi.fn()} onNavigate={onNavigate} />);
    expect(screen.queryByLabelText('Previous image')).toBeNull();
    expect(screen.queryByLabelText('Next image')).toBeNull();
    fireEvent.keyDown(document, { key: 'ArrowLeft' });
    fireEvent.keyDown(document, { key: 'ArrowRight' });
    expect(onNavigate).not.toHaveBeenCalled();
  });

  it('has no Close or Download button by default', () => {
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} />);
    expect(screen.queryByRole('button', { name: 'Close' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Download' })).toBeNull();
  });

  it('opts in to a Close button', () => {
    const onClose = vi.fn();
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={onClose} showCloseButton />);
    fireEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('button', { name: 'Download' })).toBeNull();
  });

  it('opts in to a Download button, called with the index of the image shown', () => {
    const onDownload = vi.fn();
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} initialIndex={1} onDownload={onDownload} />);
    fireEvent.click(screen.getByRole('button', { name: 'Download' }));
    expect(onDownload).toHaveBeenLastCalledWith(1);
    fireEvent.click(screen.getByLabelText('Next image'));
    fireEvent.click(screen.getByRole('button', { name: 'Download' }));
    expect(onDownload).toHaveBeenLastCalledWith(2);
    expect(screen.queryByRole('button', { name: 'Close' })).toBeNull();
  });

  it('draws a box for an image the caller is still asking for, and the failure for one it cannot show', () => {
    render(<ImageGalleryModal images={[{ status: 'pending' }, { status: 'unavailable' }]} isOpen onClose={vi.fn()} />);
    expect(screen.getByText('Loading image')).toBeInTheDocument();
    expect(screen.queryByRole('img')).toBeNull();
    fireEvent.click(screen.getByLabelText('Next image'));
    expect(galleryStatus()).toHaveTextContent('Failed to load image');
    expect(screen.queryByText('Download original file')).toBeNull();
  });

  it('draws the failure in place of an image that does not load, and the next image as usual', () => {
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} />);
    fireEvent.error(screen.getByAltText('Screenshot 1'));
    expect(screen.queryByAltText('Screenshot 1')).toBeNull();
    expect(galleryStatus()).toHaveTextContent('Failed to load image');
    expect(screen.getByRole('link', { name: 'Download original file' })).toHaveAttribute('href', '/a.png');

    fireEvent.click(screen.getByLabelText('Next image'));
    expect(screen.getByAltText('Screenshot 2')).toBeVisible();
    expect(screen.queryByText('Failed to load image')).toBeNull();
  });

  it('offers no link to an image that did not load when the caller has a Download of its own', () => {
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} onDownload={vi.fn()} />);
    fireEvent.error(screen.getByAltText('Screenshot 1'));
    expect(galleryStatus()).toHaveTextContent('Failed to load image');
    expect(screen.queryByText('Download original file')).toBeNull();
  });

  it('tells the caller each image it steps to, not the one it opens on', () => {
    const onNavigate = vi.fn();
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} onNavigate={onNavigate} />);
    expect(onNavigate).not.toHaveBeenCalled();
    fireEvent.click(screen.getByLabelText('Previous image'));
    expect(onNavigate).toHaveBeenLastCalledWith(2);
    fireEvent.keyDown(document, { key: 'ArrowRight' });
    expect(onNavigate).toHaveBeenLastCalledWith(0);
    expect(onNavigate).toHaveBeenCalledTimes(2);
  });

  it('tells the caller of a step before the image stepped to is drawn', () => {
    const shownAtCall: (string | null)[] = [];
    const onNavigate = vi.fn(() => {
      shownAtCall.push(screen.queryByRole('img')?.getAttribute('src') ?? null);
    });
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} onNavigate={onNavigate} />);
    fireEvent.click(screen.getByLabelText('Next image'));
    fireEvent.keyDown(document, { key: 'ArrowRight' });
    expect(shownAtCall).toEqual(['/a.png', '/b.png']);
  });

  it('does not tell the caller of the image it opens on when opened again', () => {
    const onNavigate = vi.fn();
    const { rerender } = render(
      <ImageGalleryModal images={IMAGES} isOpen={false} onClose={vi.fn()} onNavigate={onNavigate} />,
    );
    rerender(<ImageGalleryModal images={IMAGES} isOpen initialIndex={1} onClose={vi.fn()} onNavigate={onNavigate} />);
    expect(screen.getByText('2 / 3')).toBeInTheDocument();
    expect(onNavigate).not.toHaveBeenCalled();
  });

  it('draws the image stepped to in a picture of its own, never the previous picture at a new address', () => {
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} />);
    const first = screen.getByAltText('Screenshot 1');

    fireEvent.click(screen.getByLabelText('Next image'));
    expect(screen.getByAltText('Screenshot 2')).not.toBe(first);
  });

  it('loads an image that did not load again when it is stepped back to', () => {
    render(<ImageGalleryModal images={IMAGES} isOpen onClose={vi.fn()} />);
    fireEvent.error(screen.getByAltText('Screenshot 1'));
    expect(galleryStatus()).toHaveTextContent('Failed to load image');

    fireEvent.click(screen.getByLabelText('Next image'));
    fireEvent.click(screen.getByLabelText('Previous image'));
    expect(screen.getByAltText('Screenshot 1')).toHaveAttribute('src', '/a.png');
    expect(galleryStatus().textContent).toBe('');
  });

  it('announces a step to an image the caller is asking for in the same status region', () => {
    render(<ImageGalleryModal images={['/a.png', { status: 'pending' }]} isOpen onClose={vi.fn()} />);
    const status = galleryStatus();
    expect(status.textContent).toBe('');

    fireEvent.click(screen.getByLabelText('Next image'));
    expect(galleryStatus()).toBe(status);
    expect(status).toHaveTextContent('Loading image');
  });

  it('announces the failure of an image it was loading in the same status region', () => {
    const { rerender } = render(<ImageGalleryModal images={[{ status: 'pending' }]} isOpen onClose={vi.fn()} />);
    const status = galleryStatus();
    expect(status).toHaveTextContent('Loading image');
    rerender(<ImageGalleryModal images={[{ status: 'unavailable' }]} isOpen onClose={vi.fn()} />);
    expect(galleryStatus()).toBe(status);
    expect(status).toHaveTextContent('Failed to load image');
  });
});
