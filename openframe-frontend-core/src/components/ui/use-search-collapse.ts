'use client';

import { type FocusEvent, type RefObject, useRef, useState } from 'react';
import { flushSync } from 'react-dom';

/**
 * Whether a search bar that collapses (`SearchInput`'s `collapsible`) shows only its magnifier. It is open while focus
 * is in it or while it holds something, so a filter that is on is never hidden, and it closes by itself when focus
 * leaves it empty. The keyboard keeps its place: opening moves focus to the field, Escape back to the magnifier.
 */
export function useSearchCollapse({
  collapsible,
  holdsSomething,
  inputRef,
}: {
  collapsible: boolean;
  /** There is text in the bar, or a chip. */
  holdsSomething: boolean;
  inputRef: RefObject<HTMLInputElement | null>;
}) {
  const [hasFocus, setHasFocus] = useState(false);
  const triggerRef = useRef<HTMLButtonElement>(null);

  // Both render before they move focus: neither the hidden field nor a button not drawn yet can take it, and a phone
  // raises its keyboard only for a field focused within the tap itself.
  const expand = () => {
    flushSync(() => setHasFocus(true));
    inputRef.current?.focus();
  };
  /** False where the magnifier is not drawn (a wide page, which always shows the field): the bar stays as it was. */
  const collapse = () => {
    flushSync(() => setHasFocus(false));
    triggerRef.current?.focus();
    if (triggerRef.current && document.activeElement === triggerRef.current) return true;
    setHasFocus(true);
    return false;
  };

  return {
    collapsed: collapsible && !hasFocus && !holdsSomething,
    triggerRef,
    expand,
    /** Closes an empty bar; false when it stays as it is. */
    collapseIfEmpty: () => collapsible && !holdsSomething && collapse(),
    /** For the element around the bar and everything it opens. */
    focusProps: collapsible
      ? {
          onFocus: (e: FocusEvent) => {
            // Tabbing past the magnifier does not open the bar.
            if (e.target !== triggerRef.current) setHasFocus(true);
          },
          onBlur: (e: FocusEvent) => {
            // Another window in front is not leaving the bar: the field is still the focused element.
            const stillFocused = document.activeElement === e.target;
            if (!stillFocused && !e.currentTarget.contains(e.relatedTarget)) setHasFocus(false);
          },
        }
      : {},
  };
}
