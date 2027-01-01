'use client';
// compact-size support added for the ticket-drawer reply composer.

import { type ChangeEvent, type ComponentPropsWithRef, useEffect, useMemo, useRef } from 'react';

/**
 * Chat-attachment UI primitives.
 *
 * Split into two NAMED EXPORTS following 2026 chat-compose conventions
 * (Claude.ai / ChatGPT / Cursor / Linear AI / etc.):
 *
 *   1. `<ChatAttachmentChipStrip>` — the thumbnail strip with per-file
 *      progress / × remove. Renders ABOVE the textarea (only when
 *      chips exist). Visible to the user as a small horizontal row of
 *      file pills that disappears when they Send.
 *
 *   2. `<ChatAttachmentAddButton>` — the standalone `+` glyph.
 *      Renders INLINE in the bottom-controls row alongside the
 *      `ModelDisplay` (BELOW the textarea, 2026 pattern).
 *      `attachmentsEnabled` arrives as a prop — the hub wires the
 *      `useChatIdentity().attachmentsEnabled` boolean; embedders supply
 *      their own gate. Reserves layout space when disabled
 *      (visibility, not display) so the row's width doesn't jump
 *      when chat-identity resolves.
 *
 * UI principles applied:
 *   - Borderless icon-only `+` (Claude.ai compose-box style).
 *   - Chips strip floats above input, dismissible per-file via ×.
 *   - All colors via ODS tokens; NO hex anywhere.
 *   - NO `capture="environment"` on the file input — iOS Safari would
 *     force camera-only mode and disable file picking.
 */

import {
  ANTHROPIC_SUPPORTED_IMAGE_MIME,
  CHAT_ATTACHMENT_CONCURRENT_UPLOADS_PER_USER,
  CHAT_ATTACHMENT_MIME_TYPES,
} from '../../chat-protocol/attachment';
import { cn } from '../../utils/cn';
import { formatFileSize } from '../../utils/format';
import { PlusIcon } from '../icons-v2-generated/signs-and-symbols/plus-icon';
import { XmarkIcon } from '../icons-v2-generated/signs-and-symbols/xmark-icon';
import { Button } from '../ui/button';
import type { StagedAttachment } from './hooks/use-chat-attachments';

/** Chip strip / chip density. `compact` shrinks the thumbnail, padding, text
 *  and max-width for narrow surfaces (e.g. the ticket-drawer reply composer);
 *  `default` is the global Ask-AI chat sizing. */
export type ChatAttachmentSize = 'default' | 'compact';

// ===========================================================================
// `+` ADD BUTTON — inline in the bottom-controls row (below input)
// ===========================================================================

export interface ChatAttachmentAddButtonProps {
  /** Auth-gate flag. Hub passes `useChatIdentity().attachmentsEnabled`;
   *  embedders supply their own boolean. Disabled state collapses the
   *  button to a layout-reserving invisible placeholder. */
  attachmentsEnabled: boolean;
  /** Current attachment count — drives the limit-reached disabled state. */
  attachmentsCount: number;
  onAddFiles: (files: FileList | File[]) => void;
  /** External disable (e.g. while chat is streaming). */
  disabled?: boolean;
  /** Density. `compact` renders a smaller 24×24 button for narrow surfaces
   *  (ticket-drawer composer); `default` is the 28×28 global-chat button. */
  size?: ChatAttachmentSize;
}

export interface ChatAttachmentPickerOptions {
  /** Current attachment count — drives the limit-reached state. */
  attachmentsCount: number;
  onAddFiles: (files: FileList | File[]) => void;
  /** External disable (e.g. while a form submits). */
  disabled?: boolean;
}

/**
 * The file picker behind every "add attachments" control: the hidden
 * `<input type="file">` (MIME allow-list, multiple), the concurrent-upload
 * slot limit and the open action. A control renders `<ChatAttachmentFileInput {...inputProps} />`
 * anywhere and calls `openPicker` from its own button, so the icon-only `+`
 * (`ChatAttachmentAddButton`) and a labelled button (the ticket form's
 * "Attach files") pick files the same way.
 */
export function useChatAttachmentPicker({
  attachmentsCount,
  onAddFiles,
  disabled = false,
}: ChatAttachmentPickerOptions) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const slotsAvailable = Math.max(0, CHAT_ATTACHMENT_CONCURRENT_UPLOADS_PER_USER - attachmentsCount);
  const canAddMore = slotsAvailable > 0 && !disabled;

  const openPicker = () => {
    if (!canAddMore) return;
    fileInputRef.current?.click();
  };

  const inputProps = {
    ref: fileInputRef,
    type: 'file' as const,
    multiple: true,
    accept: CHAT_ATTACHMENT_MIME_TYPES.join(','),
    className: 'hidden',
    onChange: (e: ChangeEvent<HTMLInputElement>) => {
      const input = e.target;
      const files = input.files;
      if (files && files.length > 0) {
        onAddFiles(files);
      }
      // Reset so picking the same file twice in a row works
      // (browsers don't refire change on identical selection).
      input.value = '';
    },
  };

  return { canAddMore, openPicker, inputProps };
}

/** The hidden file field a picker opens (`useChatAttachmentPicker`'s `inputProps`): never seen, so it has no look. */
export function ChatAttachmentFileInput(props: ComponentPropsWithRef<'input'>) {
  return <input {...props} />;
}

/**
 * Settled `+` icon-only button for the bottom-controls row.
 *
 * LAYOUT STABILITY — first-paint placeholder pattern:
 *   `attachmentsEnabled` typically resolves ASYNCHRONOUSLY on mount
 *   (hub's `useChatIdentity()` round-trip ~100-500ms). When the flag is
 *   false (loading OR anon final state), the component renders an
 *   INVISIBLE placeholder `<span>` with the same `h-7 w-7 shrink-0`
 *   footprint as the real button. The placeholder reserves layout space
 *   from the very first paint; if `attachmentsEnabled` flips to `true`
 *   the button replaces the placeholder at the IDENTICAL 28×28
 *   position — ZERO shift.
 *
 *   Truly-anon users see the invisible 28×28 spacer permanently —
 *   acceptable trade-off vs the universal jump on every panel open.
 */
export function ChatAttachmentAddButton({
  attachmentsEnabled,
  attachmentsCount,
  onAddFiles,
  disabled = false,
  size = 'default',
}: ChatAttachmentAddButtonProps) {
  const { canAddMore, openPicker, inputProps } = useChatAttachmentPicker({ attachmentsCount, onAddFiles, disabled });
  const compact = size === 'compact';
  // Keep the placeholder footprint in lockstep with the real button size so
  // there's zero layout shift when `attachmentsEnabled` resolves.
  const boxClass = compact ? 'h-6 w-6' : 'h-7 w-7';

  if (!attachmentsEnabled) {
    return <span aria-hidden="true" className={cn('inline-block shrink-0', boxClass)} />;
  }

  return (
    <>
      <ChatAttachmentFileInput {...inputProps} />
      <Button
        type="button"
        variant="transparent"
        size="small"
        onClick={openPicker}
        disabled={!canAddMore}
        aria-label={canAddMore ? 'Add attachments' : 'Attachment limit reached'}
        title={canAddMore ? 'Add attachments' : `Limit reached (${CHAT_ATTACHMENT_CONCURRENT_UPLOADS_PER_USER})`}
        leftIcon={<PlusIcon className={compact ? 'h-3.5 w-3.5' : 'h-4 w-4'} />}
        className={cn(
          'shrink-0 !p-0 text-ods-text-muted hover:text-ods-text-primary',
          compact ? '!h-6 !w-6' : '!h-7 !w-7',
        )}
      />
    </>
  );
}

// ===========================================================================
// CHIP STRIP — above input, only when chips exist
// ===========================================================================

export interface ChatAttachmentChipStripProps {
  attachments: StagedAttachment[];
  onRemove: (id: string) => void;
  /** External disable (e.g. while chat is streaming). */
  disabled?: boolean;
  /** Density. `compact` (smaller thumbnail/padding/text, narrower chips) suits
   *  narrow surfaces like the ticket-drawer reply composer; `default` is the
   *  global Ask-AI chat sizing. */
  size?: ChatAttachmentSize;
}

/**
 * Horizontal strip of file chips that appears ABOVE the input when one
 * or more attachments are staged. Returns `null` when empty — no
 * permanent UI footprint.
 */
export function ChatAttachmentChipStrip({
  attachments,
  onRemove,
  disabled = false,
  size = 'default',
}: ChatAttachmentChipStripProps) {
  if (attachments.length === 0) return null;
  const compact = size === 'compact';
  return (
    <div className={cn('flex-shrink-0', compact ? 'px-3 pb-1.5' : 'px-5 pb-2')}>
      <div className={cn('flex flex-wrap items-center', compact ? 'gap-1.5' : 'gap-2')}>
        {attachments.map(att => (
          <AttachmentChip
            key={att.id}
            attachment={att}
            onRemove={() => onRemove(att.id)}
            disabled={disabled}
            size={size}
          />
        ))}
      </div>
    </div>
  );
}

// ---------------------------------------------------------------------------
// AttachmentChip — single row inside the chip strip
// ---------------------------------------------------------------------------

interface AttachmentChipProps {
  attachment: StagedAttachment;
  onRemove: () => void;
  disabled: boolean;
  size?: ChatAttachmentSize;
}

function AttachmentChip({ attachment, onRemove, disabled, size = 'default' }: AttachmentChipProps) {
  const { file, status, progress, errorMessage } = attachment;
  const isImage = (ANTHROPIC_SUPPORTED_IMAGE_MIME as readonly string[]).includes(file.type);
  const compact = size === 'compact';

  // Inline thumbnail for images during STAGING (pre-upload-complete).
  // Local `URL.createObjectURL` blob — the user sees their image
  // immediately, no waiting on the upload to finish.
  const blobUrl = useObjectUrl(isImage ? file : null);

  return (
    <div
      className={cn(
        'flex items-center rounded-md border border-ods-border bg-ods-card',
        compact ? 'max-w-[180px] gap-1.5 px-1.5 py-1' : 'max-w-[240px] gap-2 px-2 py-1.5',
      )}
      role="group"
      aria-label={`Attachment ${file.name}`}
    >
      {/* Thumbnail OR file-type initials */}
      <div className={cn('relative shrink-0 overflow-hidden rounded bg-ods-bg', compact ? 'h-6 w-6' : 'h-8 w-8')}>
        {isImage && blobUrl ? (
          //  cannot go through next/image; this is a transient pre-upload
          //  preview, NOT the chat-history render path.
          /* oxlint-disable-next-line nextjs/no-img-element -- The source is a `blob:` address of a file not
           * uploaded yet. It exists in this tab only, so no optimizer can fetch it. */
          <img src={blobUrl} alt={file.name} className="h-full w-full object-cover" />
        ) : (
          <div
            className={cn(
              'flex h-full w-full items-center justify-center font-heading uppercase text-ods-text-muted',
              compact ? 'text-[9px]' : 'text-[10px]',
            )}
          >
            {extLabel(file.name)}
          </div>
        )}
        {/* Progress overlay during 'uploading' state */}
        {status === 'uploading' && (
          <div className="absolute inset-x-0 bottom-0 h-1 bg-ods-bg">
            <div className="h-full bg-ods-accent transition-[width]" style={{ width: `${progress}%` }} />
          </div>
        )}
      </div>

      {/* Filename + status */}
      <div className="min-w-0 flex-1">
        <div className="truncate text-ods-text-primary text-h6" title={file.name}>
          {file.name}
        </div>
        {/* Compact mode hides the size/status sub-line for ready files to keep the
            chip to a single line; uploading/error states still surface. */}
        {(!compact || status !== 'ready') && (
          <div className="text-ods-text-muted text-h6">
            {status === 'sniffing' && 'Checking the file'}
            {status === 'uploading' && `${progress}% · ${formatFileSize(file.size)}`}
            {status === 'ready' && formatFileSize(file.size)}
            {status === 'error' && (
              <span className="text-ods-error" title={errorMessage}>
                {errorMessage ?? 'Upload failed'}
              </span>
            )}
          </div>
        )}
      </div>

      {/* Remove button — UI-Kit Button with `transparent` + `small`. */}
      <Button
        type="button"
        variant="transparent"
        size="small"
        onClick={onRemove}
        disabled={disabled}
        aria-label={`Remove ${file.name}`}
        leftIcon={<XmarkIcon className={compact ? 'h-3 w-3' : 'h-3.5 w-3.5'} />}
        className={cn(
          'shrink-0 !p-0 text-ods-text-muted hover:text-ods-text-primary',
          compact ? '!h-4 !w-4' : '!h-5 !w-5',
        )}
      />
    </div>
  );
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

// formatFileSize was previously inlined here as a copy of the hub's helper. It
// now lives in `../../utils/format.ts` (lifted during the doc-viewer unification).
// Imported at the top of this file.

function extLabel(fileName: string): string {
  const dot = fileName.lastIndexOf('.');
  if (dot === -1 || dot === fileName.length - 1) return '?';
  return fileName.slice(dot + 1, dot + 4).toLowerCase();
}

/** One blob URL per `File`, so a render React discards (StrictMode's double
 *  invoke, a suspended tree) reuses the allocation instead of leaking a fresh
 *  one. The entry is dropped again by the revoke below. */
const objectUrlByFile = new WeakMap<File, string>();

/** Manage an `URL.createObjectURL` blob URL for the lifetime of the
 *  component. Returns null when `file` is null or during SSR.
 *  Revokes on unmount AND when `file` changes.
 *
 *  Allocated during render rather than published into state from an effect: the
 *  url is a pure function of the `File` (memoised per file above, so allocating
 *  it is idempotent), and holding it in state meant every newly attached file
 *  cost a second render pass and showed an empty preview tile in between. The
 *  effect is left owning only the revoke — the half that genuinely belongs to
 *  the commit lifecycle. */
function useObjectUrl(file: File | null): string | null {
  const url = useMemo(() => {
    // `File` only ever exists after a user interaction, so this is null on the
    // server AND on the hydration render — no mismatch.
    if (!file || typeof window === 'undefined') return null;
    let existing = objectUrlByFile.get(file);
    if (!existing) {
      existing = URL.createObjectURL(file);
      objectUrlByFile.set(file, existing);
    }
    return existing;
  }, [file]);

  useEffect(() => {
    if (!file || !url) return undefined;
    return () => {
      objectUrlByFile.delete(file);
      URL.revokeObjectURL(url);
    };
  }, [file, url]);

  return url;
}
