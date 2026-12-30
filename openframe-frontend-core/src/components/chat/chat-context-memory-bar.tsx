'use client';

/**
 * `<ChatContextMemoryBar>` — the composer's CONTEXT MEMORY strip
 * (Figma node 271:38656).
 *
 * A one-line summary row pinned to the top of the composer card ("5 recently
 * viewed items in context") with a `⋯` trigger that opens a dropdown listing
 * every remembered entity, each removable via its `×`.
 *
 * This is the AMBIENT half of the composer's context UI — the entities the host
 * accumulated from the user's navigation history and sends along with every
 * message — as opposed to `<ChatContextChipStrip>`, which shows the items the
 * user ASSIGNED to the message they're typing. Both sit above the input; memory
 * on top (passive, always the same items), assigned chips closest to the
 * textarea (active selection for this message).
 *
 * The lib owns only the chrome: items and removal are host-fed
 * (`EmbeddableChat`'s `contextMemory` prop), and lead glyphs come from the
 * picker's entity-type icon map via `resolveIcon`. Renders `null` when the host
 * has nothing remembered, so it has no permanent footprint.
 */

import type { ReactNode } from 'react';
import { useEffect, useRef, useState } from 'react';
import { cn } from '../../utils/cn';
import { Ellipsis01Icon } from '../icons-v2-generated/interface/ellipsis-01-icon';
import { XmarkCircleIcon } from '../icons-v2-generated/signs-and-symbols/xmark-circle-icon';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import { CONTEXT_ROW_CLASS } from './context-items-list';
import { CONTEXT_ICON_CLASS, CONTEXT_LABEL_CLASS } from './context-row-content';
import type { ChatContextItem } from './types/context-item.types';

const itemKey = (item: { type: string; id: string }) => `${item.type}:${item.id}`;

/**
 * The strip's box, loaded and loading. Its ground is Figma's backgrounds/openframe-background
 * (`bg-ods-bg-base`), not the page's `bg-ods-bg`: Mingo's dock sets `data-surface="mingo"`,
 * which tints `--color-bg` cyan, and the strip must not take it.
 */
const MEMORY_STRIP_CLASS =
  'relative flex items-center gap-[var(--spacing-system-xs)] border-b border-ods-border bg-ods-bg-base p-[var(--spacing-system-xs)]';

export interface ChatContextMemoryBarProps {
  /** Remembered entities, most-recent-first. Empty → the bar renders nothing. */
  items: ChatContextItem[];
  /** Drop one entity from the host's memory (dropdown row `×`). When omitted the
   *  list is read-only. */
  onRemove?: (item: ChatContextItem) => void;
  /** Lead-glyph resolver — the composer passes its entity-type icon map, so the
   *  rows match the picker and the assigned chips. */
  resolveIcon?: (item: ChatContextItem) => ReactNode;
  /** External disable (e.g. while a message is streaming). */
  disabled?: boolean;
  /** A host control at the strip's start (e.g. "Continue <chat>" over a page).
   *  With it the strip shows even with nothing remembered — the control alone. */
  leading?: ReactNode;
  /**
   * The host is reading a record it will remember (a record page whose record has not answered yet). With nothing
   * remembered so far the strip draws its loading form at its own height, so the composer does not grow when the
   * record lands. Ignored once there are items.
   */
  pending?: boolean;
  className?: string;
}

export function ChatContextMemoryBar({
  items,
  onRemove,
  resolveIcon,
  disabled = false,
  leading,
  pending = false,
  className,
}: ChatContextMemoryBarProps) {
  const [open, setOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement>(null);

  // Removing the last remembered entity unmounts the bar; close first so a
  // stale popover can't outlive its trigger. Closed while rendering, not from
  // an effect — an effect runs AFTER the commit that already removed the
  // trigger, which is exactly the frame this exists to prevent. Guarded on
  // `open`, so the extra render pass takes the early exit.
  if (items.length === 0 && open) setOpen(false);

  // Outside-press close. Registered only while open. The root wraps BOTH the
  // trigger and the popover, so a press on the `⋯` (inside root) is ignored here
  // and handled by the button's own toggle.
  //
  // CAPTURE phase (the `true` 3rd arg): the chat lives inside a resizable drawer
  // whose panel captures pointer events and whose composer sits on a
  // `contentEditable`; a bubble-phase `document` listener can be pre-empted by
  // an ancestor's `stopPropagation`, which is why a press outside the popover
  // wasn't closing it. Capture runs top-down before any of that, so the handler
  // always fires. `touchstart` covers tap-to-dismiss on touch devices.
  useEffect(() => {
    if (!open) return undefined;
    const onOutside = (e: Event) => {
      if (rootRef.current?.contains(e.target as Node)) return;
      setOpen(false);
    };
    document.addEventListener('mousedown', onOutside, true);
    document.addEventListener('touchstart', onOutside, true);
    return () => {
      document.removeEventListener('mousedown', onOutside, true);
      document.removeEventListener('touchstart', onOutside, true);
    };
  }, [open]);

  const hasItems = items.length > 0;
  if (!hasItems && !leading && !pending) return null;

  if (!hasItems && !leading) {
    // The loading form: the strip's own box, its count line a bar and its trigger's place kept.
    return (
      <div aria-hidden data-testid="chat-context-memory-strip" className={cn(MEMORY_STRIP_CLASS, className)}>
        <p className="min-w-0 flex-1 truncate text-ods-text-secondary text-h6">
          <TextLineSkeleton type="inherit" as="span" className="w-48 max-w-full" />
        </p>
        <Button variant="bare" size="icon-sm" type="button" tabIndex={-1} className="invisible shrink-0">
          <Ellipsis01Icon size={16} />
        </Button>
      </div>
    );
  }

  return (
    // `relative` anchors the popover to this strip; `bottom-full` floats it
    // above, matching the context picker's placement over the input.
    <div
      ref={rootRef}
      data-testid="chat-context-memory-strip"
      className={cn(MEMORY_STRIP_CLASS, className)}
      onKeyDown={e => {
        if (e.key === 'Escape' && open) {
          e.preventDefault();
          setOpen(false);
        }
      }}
    >
      {leading}
      {hasItems ? (
        // Its own container: in a narrow strip (a narrow chat column, a long `leading` beside it)
        // the count reads "N items in context" rather than being cut down to a bare number, and it
        // keeps the room that short form needs.
        <p className="min-w-32 flex-1 truncate text-ods-text-secondary text-h6 @container">
          <span className="hidden @[15rem]:inline">
            {items.length} recently viewed {items.length === 1 ? 'item' : 'items'} in context
          </span>
          <span className="@[15rem]:hidden">
            {items.length} {items.length === 1 ? 'item' : 'items'} in context
          </span>
        </p>
      ) : null}

      {hasItems && (
        <Button
          variant="bare"
          size="icon-sm"
          type="button"
          aria-label="Show remembered context"
          aria-expanded={open}
          title="Show remembered context"
          onClick={() => setOpen(o => !o)}
          className="shrink-0"
        >
          <Ellipsis01Icon size={16} />
        </Button>
      )}

      {open && (
        <div
          role="list"
          aria-label="Remembered context"
          // Mirrors `ChatContextPicker`'s popover chrome (border / card bg /
          // shadow-md) and its scroll cap, so both dropdowns over the composer
          // read as one component family.
          className="absolute bottom-full right-0 z-50 mb-1 max-h-[min(340px,45vh)] w-[320px] max-w-[90vw] overflow-y-auto overscroll-contain rounded-md border border-ods-border bg-ods-card text-ods-text-primary shadow-md"
        >
          {items.map(item => (
            // Not a `<button>`: the row itself is inert (only the `×` acts), so
            // the remove control isn't nested inside another button.
            <div key={itemKey(item)} role="listitem" className={CONTEXT_ROW_CLASS}>
              {resolveIcon && <span className={CONTEXT_ICON_CLASS}>{resolveIcon(item)}</span>}
              <span className={CONTEXT_LABEL_CLASS} title={item.label}>
                {item.label}
              </span>
              {onRemove && (
                <Button
                  variant="bare"
                  size="icon-sm"
                  type="button"
                  onClick={() => onRemove(item)}
                  disabled={disabled}
                  aria-label={`Remove ${item.label} from context`}
                  className="shrink-0"
                >
                  <XmarkCircleIcon />
                </Button>
              )}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
