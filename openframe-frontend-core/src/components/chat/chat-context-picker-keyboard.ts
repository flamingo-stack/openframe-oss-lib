'use client';

/**
 * The keyboard of the composer's `+` menu (WAI-ARIA APG, "Menu Button"), kept out of the components it serves:
 * `usePlusMenuTrigger` for the `+` (`ChatComposerPlusMenu`), `usePickerKeyboard` for the menu it opens
 * (`ChatContextPicker`), and the context through which the two hand focus to each other.
 *
 * Enter, Space or ↓ on the `+` opens the menu with focus on its first row, ↑ on its last; a mouse click focuses the
 * first row too, a tap leaves focus in the message box. In the menu ↓ / ↑ move between the rows of a level and wrap,
 * Home / End jump; Esc goes back one level and on the first one closes the menu. Every Esc the menu handles is taken
 * (`preventDefault`): the panel or sheet around the chat closes on an Esc nobody took.
 */

import { createContext, useCallback, useContext, useEffect, useMemo, useRef } from 'react';
import type {
  KeyboardEvent as ReactKeyboardEvent,
  MouseEvent as ReactMouseEvent,
  PointerEvent as ReactPointerEvent,
  RefObject,
} from 'react';
import { MENU_ROW_KEYS, menuRows } from '../../utils/menu-row-keys';

/** The rows the arrow keys move between, at every level: the menu rows, the items, Back and the search. Disabled
 *  rows (the items at the selection limit) are skipped: focus cannot land on them. */
const PICKER_ROWS = ['[role="menuitem"]', '[role="option"]', '[data-context-row]']
  .map(kind => `${kind}:not(:disabled):not([aria-disabled="true"]):not([aria-hidden="true"])`)
  .join(', ');

/** Which row the menu focuses as it opens from the `+`; none after a tap, so the on-screen keyboard stays up. */
type OpenFocus = 'first' | 'last' | null;

type FocusRow = (which: 'first' | 'last') => void;

/** How the `+` and the picker anchored to it hand focus to each other. */
interface PlusMenuFocus {
  /** The row the `+` asked for as it opened the menu, handed out once (the next call answers null). */
  takeOpenFocus: () => OpenFocus;
  /** The open picker registers how to focus its first or last row (↓ / ↑ on the `+` while the menu is open). */
  registerFocusRow: (focusRow: FocusRow) => () => void;
  /** Puts focus back on the `+`: where a menu closed from the keyboard leaves it. */
  focusTrigger: () => void;
}

/** Provided by `ChatComposerPlusMenu` around its dropdown; null for a picker rendered without the `+`. */
export const PlusMenuFocusContext = createContext<PlusMenuFocus | null>(null);

/** The `+`: its ref and handlers, and the focus hand-off to provide to the dropdown. */
export function usePlusMenuTrigger(open: boolean, onToggle: () => void) {
  const ref = useRef<HTMLButtonElement>(null);
  const openFocus = useRef<OpenFocus>(null);
  const focusRow = useRef<FocusRow | null>(null);
  const pointerType = useRef<string | null>(null);
  const focus = useMemo<PlusMenuFocus>(
    () => ({
      takeOpenFocus: () => {
        const which = openFocus.current;
        openFocus.current = null;
        return which;
      },
      registerFocusRow: registered => {
        focusRow.current = registered;
        return () => {
          if (focusRow.current === registered) focusRow.current = null;
        };
      },
      focusTrigger: () => ref.current?.focus({ preventScroll: true }),
    }),
    [],
  );

  const onPointerDown = (event: ReactPointerEvent<HTMLButtonElement>) => {
    pointerType.current = event.pointerType;
  };

  const onClick = (event: ReactMouseEvent<HTMLButtonElement>) => {
    // Enter and Space click with no pointer (`detail` 0); only a touch pointer is a tap.
    const tap = event.detail !== 0 && pointerType.current === 'touch';
    pointerType.current = null;
    openFocus.current = open || tap ? null : 'first';
    onToggle();
  };

  const onKeyDown = (event: ReactKeyboardEvent<HTMLButtonElement>) => {
    if (event.key === 'Escape') {
      if (!open) return;
      event.preventDefault();
      onToggle();
      return;
    }
    if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
    event.preventDefault();
    const which = event.key === 'ArrowDown' ? 'first' : 'last';
    if (open) {
      focusRow.current?.(which);
      return;
    }
    openFocus.current = which;
    onToggle();
  };

  return { ref, focus, onPointerDown, onClick, onKeyDown };
}

interface PickerKeyboardOptions {
  /** The menu's root: the rows are looked up in it. */
  rootRef: RefObject<HTMLDivElement | null>;
  open: boolean;
  /** The level shown; a change of it moves focus only when `enterLevel` made it. */
  view: string;
  /** A level that focuses its own field as it opens (the items level and its search): left alone here. */
  selfFocusing: boolean;
  /** Whether the `@` filter opened the menu: typing goes on in the message box, so no row takes focus. Read as the
   *  menu opens, never followed, so it must be stable (a `useCallback` over a ref): the `@` query changes on every
   *  keystroke. */
  openedByMention: () => boolean;
  /** Esc: go back one level and answer true, or answer false on the level the menu opened on. */
  goBack: () => boolean;
  onClose: () => void;
}

/** The menu's keys, and where focus goes as it opens, changes level and closes. */
export function usePickerKeyboard({
  rootRef,
  open,
  view,
  selfFocusing,
  openedByMention,
  goBack,
  onClose,
}: PickerKeyboardOptions) {
  const plusMenu = useContext(PlusMenuFocusContext);
  // Whether the next level change is the user's, from inside the menu (a row, Back, Esc): focus follows it to the new
  // level. The `@` filter drilling into the types is not, and leaves focus in the message box.
  const focusNextLevel = useRef(false);
  const wasOpen = useRef(false);

  // The first row is the level's own (not its Back); the last is the level's last row.
  const focusRow = useCallback(
    (which: 'first' | 'last') => {
      const rows = menuRows(rootRef.current, PICKER_ROWS);
      const row = which === 'last' ? rows[rows.length - 1] : rows.find(r => r.dataset.contextRow !== 'back');
      row?.focus({ preventScroll: true });
    },
    [rootRef],
  );

  // ↓ / ↑ on the `+` while this menu is open reach its rows.
  useEffect(() => {
    if (!open || !plusMenu) return undefined;
    return plusMenu.registerFocusRow(focusRow);
  }, [open, plusMenu, focusRow]);

  // On open, the row the `+` asked for; on a level the user entered from inside, its first row. Focused straight
  // after the commit: the rows of these levels render with it.
  useEffect(() => {
    if (!open) {
      wasOpen.current = false;
      plusMenu?.takeOpenFocus(); // an ask the menu never opened for is dropped, not kept for an `@` open
      return;
    }
    let which: OpenFocus = null;
    if (!wasOpen.current) {
      wasOpen.current = true;
      const asked = plusMenu?.takeOpenFocus() ?? null;
      which = openedByMention() ? null : asked;
    } else if (focusNextLevel.current && !selfFocusing) {
      which = 'first';
    }
    focusNextLevel.current = false;
    if (which) focusRow(which);
  }, [open, view, selfFocusing, plusMenu, focusRow, openedByMention]);

  /** A level change the user made from inside the menu: focus follows it to the new level's first row. */
  const enterLevel = useCallback((change: () => void) => {
    focusNextLevel.current = true;
    change();
  }, []);

  /** An action that closes the menu from inside (Esc, Upload File): focus goes back to the `+`, not to the page
   *  body. A close the host makes, or an outside click, moves no focus. */
  const leave = useCallback(
    (action: () => void) => {
      const inside = !!rootRef.current?.contains(document.activeElement);
      action();
      if (inside) plusMenu?.focusTrigger();
    },
    [rootRef, plusMenu],
  );

  // In the search field Home / End stay caret keys.
  const onKeyDown = (event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      focusNextLevel.current = true;
      if (!goBack()) {
        focusNextLevel.current = false;
        leave(onClose);
      }
      return;
    }
    const move = MENU_ROW_KEYS[event.key];
    if (!move) return;
    if (event.target instanceof HTMLInputElement && (event.key === 'Home' || event.key === 'End')) return;
    const rows = menuRows(rootRef.current, PICKER_ROWS);
    if (rows.length === 0) return;
    event.preventDefault();
    const current = rows.indexOf(document.activeElement as HTMLElement);
    const backwards = event.key === 'ArrowUp' || event.key === 'End';
    const next = current < 0 ? (backwards ? rows.length - 1 : 0) : move(current, rows.length);
    rows[next]?.focus();
  };

  return { onKeyDown, enterLevel, leave };
}
