'use client';

/** The popover above the composer's `+` that both record pickers draw in (`ChatContextPicker`, `RecordPicker`). */

import {
  type KeyboardEvent,
  type MouseEvent as ReactMouseEvent,
  type ReactNode,
  type RefObject,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from 'react';
import { cn } from '../../utils/cn';
import { EscapeLayer } from '../ui/escape-layer';

export interface ContextPickerPopoverProps {
  /** The dialog's name. */
  label: string;
  rootRef: RefObject<HTMLDivElement | null>;
  /** A click outside it, other than on the `+` that toggles it. */
  onClose: () => void;
  onKeyDown?: (event: KeyboardEvent<HTMLDivElement>) => void;
  /** What its height is measured again for (the level on screen). */
  measureKey?: string;
  className?: string;
  children: ReactNode;
}

const TEXT_FIELD = 'input, textarea';

function keepFocusOnPress(event: ReactMouseEvent<HTMLDivElement>) {
  if (!(event.target as Element).closest(TEXT_FIELD)) event.preventDefault();
}

/** The popover above the composer's `+`, as tall as the space above it allows. Mounted only while it is open. */
export function ContextPickerPopover({
  label,
  rootRef,
  onClose,
  onKeyDown,
  measureKey,
  className,
  children,
}: ContextPickerPopoverProps) {
  const closeRef = useRef(onClose);
  useEffect(() => {
    closeRef.current = onClose;
  });

  useEffect(() => {
    const onDocDown = (e: MouseEvent) => {
      const target = e.target as Element | null;
      // A click on the `+` trigger is its own: it toggles the popover.
      if (rootRef.current?.contains(target) || target?.closest?.('[data-context-trigger]')) return;
      closeRef.current();
    };
    document.addEventListener('mousedown', onDocDown);
    return () => document.removeEventListener('mousedown', onDocDown);
  }, [rootRef]);

  // Capped to the space ACTUALLY visible above the `+`. The popover is `bottom-full`-anchored, so its bottom is the
  // button's top, and the usable top is the nearest clipping ancestor's (the chat sits in a panel whose body clips
  // below its header), not the window's. Measured on mount, per level, on resize, and once after a drawer's open
  // animation settles, so a mid-animation value is not kept.
  const [maxHeight, setMaxHeight] = useState<number | undefined>(undefined);
  useLayoutEffect(() => {
    const measure = () => {
      const el = rootRef.current;
      if (!el) return;
      const bottom = el.getBoundingClientRect().bottom;
      let clipTop = 0;
      for (let p = el.parentElement; p; p = p.parentElement) {
        const oy = getComputedStyle(p).overflowY;
        if (oy === 'auto' || oy === 'scroll' || oy === 'hidden') {
          clipTop = p.getBoundingClientRect().top;
          break;
        }
      }
      setMaxHeight(Math.max(180, Math.floor(bottom - clipTop - 12)));
    };
    measure();
    const raf = requestAnimationFrame(measure);
    const settle = setTimeout(measure, 320);
    window.addEventListener('resize', measure);
    return () => {
      cancelAnimationFrame(raf);
      clearTimeout(settle);
      window.removeEventListener('resize', measure);
    };
  }, [rootRef, measureKey]);

  return (
    <EscapeLayer>
      <div
        ref={rootRef}
        role="dialog"
        aria-label={label}
        // `max-h-[70vh]` is the fallback before the first measurement; the popover scrolls within its height.
        style={{ maxHeight }}
        className={cn(
          'flex flex-col overflow-x-hidden',
          'rounded-md border border-ods-border bg-ods-card text-ods-text-primary',
          // Anchored to the `+` (its `relative` parent): its left edge, 4px above it.
          'absolute bottom-full left-0 z-50 mb-1 max-h-[70vh] w-[320px] max-w-[90vw] overflow-y-auto overscroll-contain shadow-md',
          className,
        )}
        onKeyDown={onKeyDown}
        // A press anywhere but in the search leaves the focus where it is, a row's included: its click still runs. Moved
        // to nothing, the composer would read the focus as left and unmount the picker before the click. WebKit (Safari,
        // the macOS app) focuses no button on a press, so there a row's press moved it to nothing too.
        onMouseDown={keepFocusOnPress}
      >
        {children}
      </div>
    </EscapeLayer>
  );
}
