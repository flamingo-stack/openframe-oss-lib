'use client';

import { type RefObject, useEffect, useRef, useState } from 'react';

/**
 * The list behind a tag field's "+N" (`HiddenTagsPopup`): whether it is open, and what closes it.
 *
 * - A press outside the list and its "+N".
 * - The focus going to a control outside the field, so a list left behind by Tab does not take the Escape of a dialog
 *   opened next. Inside the field it stays: Tab passes the text box on its way to the buttons in the list. A box
 *   AROUND the field is not leaving it either: Safari focuses a dialog's panel when a button in it is pressed, and
 *   Radix does when the focused element goes, as the button of a value removed in the list does.
 * - Escape (`onEscape`, for the popup), with the focus back on "+N".
 */
export function useHiddenTagsList({
  fieldRef,
  badgeRef,
}: {
  /** The box around the field and its list. */
  fieldRef: RefObject<HTMLElement | null>;
  /** The "+N" button. */
  badgeRef: RefObject<HTMLButtonElement | null>;
}) {
  const [isOpen, setIsOpen] = useState(false);
  const listRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!isOpen) return undefined;
    const onPress = (event: MouseEvent) => {
      const target = event.target as Node;
      if (!badgeRef.current?.contains(target) && !listRef.current?.contains(target)) setIsOpen(false);
    };
    const onFocusMove = (event: FocusEvent) => {
      const target = event.target as Node;
      const field = fieldRef.current;
      if (field && !field.contains(target) && !target.contains(field)) setIsOpen(false);
    };
    document.addEventListener('mousedown', onPress);
    document.addEventListener('focusin', onFocusMove);
    return () => {
      document.removeEventListener('mousedown', onPress);
      document.removeEventListener('focusin', onFocusMove);
    };
  }, [isOpen, fieldRef, badgeRef]);

  const onEscape = () => {
    badgeRef.current?.focus();
    setIsOpen(false);
  };

  return { isOpen, setIsOpen, listRef, onEscape };
}
