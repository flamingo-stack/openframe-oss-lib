'use client';

/**
 * The files of a sent OpenFrame (Mingo, Fae) message, under its bubble (Figma `chat/user-message`, "show
 * attachments"): file tiles first (200×48, no ×, no token count), then a grid of 112px image thumbnails. An image opens
 * in the lightbox; any other file goes to the host (`onOpenAttachment`), which signs it and opens it. The lib never
 * builds a file's address: thumbnails are the host's, drawn by the boxed `Image` so the host's auth reaches them. An
 * image with no picture of its own gets one from the host (`resolveAttachmentPreview`), or is drawn as a file.
 *
 * A message whose ONLY picture states its size (`width`, `height`) draws it at its own shape instead of a square, the
 * way chat apps show a single picture: as wide as the column but never wider than the picture, at most
 * `SINGLE_IMAGE_MAX_HEIGHT` tall, never enlarged. Only an extreme panorama is cropped, and only down to a height of
 * `SINGLE_IMAGE_MIN_SIDE` (or its own height, if smaller), so a wide banner reads as a strip, not a square cut from its
 * middle. Its box is set from the size before the picture loads, so nothing moves. Several pictures, or one whose size
 * is unknown, keep the grid of squares.
 */

import { type CSSProperties, useMemo, useState } from 'react';
import {
  type OpenFrameMessageAttachment,
  OPENFRAME_MINGO_ATTACHMENT_PROFILE,
  isOpenFrameImageType,
  openFrameFileExtension,
} from '../../chat-protocol/attachment-profiles';
import Image from '../../embed-shims/next-image';
import { useImageFallback } from '../../hooks/use-image-fallback';
import { cn } from '../../utils/cn';
import { formatFileSize } from '../../utils/format';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import type { ImageGallerySlot } from '../ui/gallery-image';
import { ImageGalleryModal } from '../ui/image-gallery-modal';
import {
  type OpenFrameAttachmentPreview,
  retryOpenFrameAttachmentPreview,
  useOpenFrameAttachmentPreviews,
  viewOpenFrameAttachmentPreview,
} from './hooks/use-openframe-attachment-previews';
import { OpenFrameAttachmentTile } from './openframe-attachment-tile';

export interface OpenFrameMessageAttachmentsProps {
  attachments: readonly OpenFrameMessageAttachment[];
  /** The side of the message: `end` for the viewer's own (right-aligned), `start` for anyone else's. */
  align?: 'start' | 'end';
  /** A file was clicked (not an image with a picture, which opens in the lightbox). */
  onOpenAttachment?: (attachment: OpenFrameMessageAttachment) => void;
  /**
   * The picture of a sent image that has none of its own (no `thumbnailUrl`, no `previewUrl`): the host answers an
   * address it signs (its preview link), drawn as the thumbnail and in the lightbox. Asked once per attachment id
   * while the answer is fresh (about 10 minutes); a skeleton meanwhile, and the file tile when it rejects. Asked again
   * while the thread stays open: when the lightbox shows an image whose answer is older than that, and when a picture
   * does not load. So every call signs a new address. Absent: such an image is drawn as a file.
   */
  resolveAttachmentPreview?: (attachment: OpenFrameMessageAttachment) => Promise<string>;
  className?: string;
}

/** An image type with no picture of its own: drawn once the host resolves one. */
function lacksPicture(attachment: OpenFrameMessageAttachment): boolean {
  return isOpenFrameImageType(attachment.mediaType) && !attachment.thumbnailUrl && !attachment.previewUrl;
}

/** An image the thread can draw: an image type with a picture to draw, its own or the one the host resolved. */
function pictureOf(attachment: OpenFrameMessageAttachment, resolved?: string): string | undefined {
  return isOpenFrameImageType(attachment.mediaType)
    ? (attachment.thumbnailUrl ?? attachment.previewUrl ?? resolved)
    : undefined;
}

/** A sent tile's second line: its size, or its type when the size is unknown ("PDF"). */
function sentCaption(attachment: OpenFrameMessageAttachment): string {
  if (attachment.size !== undefined) return formatFileSize(attachment.size);
  return openFrameFileExtension(attachment.name).toUpperCase() || 'File';
}

/** The square thumbnail's side (the grid's, and a picture of unknown size). */
const SQUARE_THUMB_PX = 112;
/** The tallest a single picture is drawn: a long screenshot stays in the thread. */
export const SINGLE_IMAGE_MAX_HEIGHT = 320;
/** The thinnest a single picture is drawn (unless it is thinner itself): a panorama is cropped to this, never a hairline. */
export const SINGLE_IMAGE_MIN_SIDE = 80;

/** A picture's size in pixels, when the host states it. */
interface PictureSize {
  width: number;
  height: number;
}

const isPositive = (value: number | undefined): value is number =>
  typeof value === 'number' && Number.isFinite(value) && value > 0;

/** The size an attachment states, or none. */
function sizeOf(attachment: OpenFrameMessageAttachment): PictureSize | undefined {
  return isPositive(attachment.width) && isPositive(attachment.height)
    ? { width: attachment.width, height: attachment.height }
    : undefined;
}

/**
 * A single picture's box: its own shape, as wide as the column, its own width and the height cap allow (`min()`, so
 * the width shrinks with the column), never under the panorama floor. The picture fills it (`object-cover`), which
 * crops only when the floor applies.
 */
export function singlePictureBoxStyle({ width, height }: PictureSize): CSSProperties {
  return {
    aspectRatio: `${width} / ${height}`,
    width: `min(100%, ${width}px, ${(SINGLE_IMAGE_MAX_HEIGHT * width) / height}px)`,
    minHeight: `${Math.min(height, SINGLE_IMAGE_MIN_SIDE)}px`,
  };
}

interface SentImageProps {
  name: string;
  /** Absent while the host resolves it. */
  picture: string | undefined;
  onOpen: () => void;
  /** The picture is the one the host resolved: a load failure asks the host again (once) instead of drawing it. */
  onPictureFailed?: (url: string) => void;
  /** Set for a message's only picture whose size is known: drawn at its own shape, not a square. */
  size?: PictureSize;
}

const THUMB_FRAME_CLASS = 'overflow-hidden rounded-[6px]';

/** One picture: a square thumbnail of the grid, or the message's single picture at its own shape (`size`). */
function SentImage({ name, picture, onOpen, onPictureFailed, size }: SentImageProps) {
  const fallback = useImageFallback(picture);
  const src = onPictureFailed ? fallback.src : picture;
  const boxClass = size ? 'max-w-full' : 'h-28 w-28';
  const boxStyle = size ? singlePictureBoxStyle(size) : undefined;
  // A box of the picture's own size while it is on its way.
  if (!src) return <UnifiedSkeleton className={cn(boxClass, THUMB_FRAME_CLASS)} style={boxStyle} />;
  return (
    // The thumbnail is the card: the button adds the click, the keyboard and the focus ring, no box.
    <Button
      variant="card"
      type="button"
      aria-label={`Open ${name}`}
      onClick={onOpen}
      className={cn(
        boxClass,
        THUMB_FRAME_CLASS,
        'border border-ods-border transition-colors hover:border-ods-border-hover',
      )}
      style={boxStyle}
    >
      <Image
        src={src}
        alt={name}
        width={size?.width ?? SQUARE_THUMB_PX}
        height={size?.height ?? SQUARE_THUMB_PX}
        unoptimized
        className="h-full w-full object-cover"
        onError={
          onPictureFailed
            ? () => {
                fallback.onError();
                onPictureFailed(src);
              }
            : undefined
        }
      />
    </Button>
  );
}

interface DrawnAttachment {
  attachment: OpenFrameMessageAttachment;
  /** Set for an image the host is resolving a picture for. */
  preview: OpenFrameAttachmentPreview | undefined;
  picture: string | undefined;
}

const PENDING_SLOT: ImageGallerySlot = { status: 'pending' };
const UNAVAILABLE_SLOT: ImageGallerySlot = { status: 'unavailable' };

/**
 * What the lightbox draws for an image: its full picture; for one the host resolves, the address only while fresh, a
 * box while a lapsed one is asked for again, and nothing to draw once the host has none.
 */
function lightboxSlotOf(drawn: DrawnAttachment | undefined): ImageGallerySlot {
  if (!drawn) return UNAVAILABLE_SLOT;
  const { attachment, preview, picture } = drawn;
  if (!preview) return attachment.previewUrl ?? picture ?? UNAVAILABLE_SLOT;
  if (preview.status === 'ready' && !preview.renewal) return preview.url;
  if (preview.status === 'pending' || (preview.status === 'ready' && preview.renewal === 'asking')) return PENDING_SLOT;
  return UNAVAILABLE_SLOT;
}

/** The lightbox: the images it opened over, by attachment id, so one that drops out while it is open holds its place. */
interface OpenLightbox {
  ids: readonly string[];
  index: number;
}

export function OpenFrameMessageAttachments({
  attachments,
  align = 'end',
  onOpenAttachment,
  resolveAttachmentPreview,
  className,
}: OpenFrameMessageAttachmentsProps) {
  const [lightbox, setLightbox] = useState<OpenLightbox | null>(null);
  const unpictured = useMemo(() => attachments.filter(lacksPicture), [attachments]);
  const previews = useOpenFrameAttachmentPreviews(unpictured, resolveAttachmentPreview);
  const { files, images, viewable, byId } = useMemo(() => {
    const drawn = attachments.map((attachment): DrawnAttachment => {
      const preview = previews.get(attachment.id);
      const resolved = preview?.status === 'ready' ? preview.url : undefined;
      return { attachment, preview, picture: pictureOf(attachment, resolved) };
    });
    // An image waiting for its picture keeps its place in the grid; one the host had no picture for is a file.
    const isImage = ({ picture, preview }: DrawnAttachment) => !!picture || preview?.status === 'pending';
    const grid = drawn.filter(isImage);
    return {
      files: drawn.filter(entry => !isImage(entry)).map(entry => entry.attachment),
      images: grid,
      viewable: grid.filter(entry => !!entry.picture),
      byId: new Map(drawn.map(entry => [entry.attachment.id, entry])),
    };
  }, [attachments, previews]);
  const lightboxImages = lightbox ? lightbox.ids.map(id => lightboxSlotOf(byId.get(id))) : [];
  // The message's only picture, when its size is known, is drawn at its own shape.
  const single = images.length === 1 ? sizeOf(images[0].attachment) : undefined;

  // Both run in the user's event, before the lightbox renders: a link that may have lapsed is asked for again first.
  const openLightbox = (id: string) => {
    viewOpenFrameAttachmentPreview(id);
    const ids = viewable.map(entry => entry.attachment.id);
    setLightbox({ ids, index: ids.indexOf(id) });
  };
  const attachmentShownAt = (index: number) => {
    const id = lightbox?.ids[index];
    return id === undefined ? undefined : byId.get(id)?.attachment;
  };

  if (attachments.length === 0) return null;
  const rowClass = cn(
    'flex flex-wrap gap-[var(--spacing-system-xsf)]',
    align === 'end' ? 'justify-end' : 'justify-start',
  );

  return (
    // One column no wider than the message (`grid-cols-1` is `minmax(0, 1fr)`): a single picture's `min(100%, …)`
    // then narrows with it instead of the column growing to the picture.
    <div
      data-testid="openframe-message-attachments"
      className={cn('grid grid-cols-1 gap-[var(--spacing-system-xsf)]', className)}
    >
      {files.length > 0 && (
        <ul aria-label="Attached files" className={cn('m-0 list-none p-0', rowClass)}>
          {files.map(file => (
            <li key={file.id}>
              <OpenFrameAttachmentTile
                item={{ id: file.id, name: file.name, size: file.size ?? 0, mediaType: file.mediaType, state: 'ready' }}
                // The profile only feeds the caption here, and the sent tile's caption is its own.
                profile={OPENFRAME_MINGO_ATTACHMENT_PROFILE}
                caption={sentCaption(file)}
                hideTokenEstimate
                onOpen={onOpenAttachment ? () => onOpenAttachment(file) : undefined}
              />
            </li>
          ))}
        </ul>
      )}
      {images.length > 0 && (
        <ul aria-label="Attached images" className={cn('m-0 list-none p-0', rowClass)}>
          {images.map(image => (
            // A single picture's item spans the column, so its box's `min(100%, …)` is measured against the column.
            <li
              key={image.attachment.id}
              className={single ? cn('flex w-full', align === 'end' ? 'justify-end' : 'justify-start') : undefined}
            >
              <SentImage
                size={single}
                name={image.attachment.name}
                picture={image.picture}
                onOpen={() => openLightbox(image.attachment.id)}
                onPictureFailed={
                  image.preview ? url => retryOpenFrameAttachmentPreview(image.attachment.id, url) : undefined
                }
              />
            </li>
          ))}
        </ul>
      )}
      <ImageGalleryModal
        images={lightboxImages}
        isOpen={lightbox !== null}
        initialIndex={lightbox?.index ?? 0}
        onClose={() => setLightbox(null)}
        showCloseButton
        onNavigate={index => {
          const id = lightbox?.ids[index];
          if (id !== undefined) viewOpenFrameAttachmentPreview(id);
        }}
        // The host signs and opens (downloads) a file, the image shown included.
        onDownload={
          onOpenAttachment
            ? index => {
                const attachment = attachmentShownAt(index);
                if (attachment) onOpenAttachment(attachment);
              }
            : undefined
        }
      />
    </div>
  );
}
