import { useLayoutEffect, useRef, type KeyboardEvent, type RefObject } from 'react';
import { flushSync } from 'react-dom';
import { tabOutTarget } from '../../utils/tab-out';

/** A Tab that left the menu: the control it goes to (null: none, so the button), and whether the focus is there yet. */
interface TabbedOut {
  target: HTMLElement | null;
  moved: boolean;
}

interface MenuTabOutOptions {
  open: boolean;
  setOpen: (open: boolean) => void;
  triggerRef: RefObject<HTMLElement | null>;
}

/**
 * Tab leaves a Radix menu (APG, "Menu Button"): every level closes and the focus moves on from the menu's button, to
 * `tabOutTarget`. Radix cancels Tab in a menu and in each submenu, so the menu's content hands its keys here first.
 *
 * The menu goes at once, without its fade, and the focus moves within the key press: Radix keeps a fading menu mounted
 * with the focus on its row, so a quick next key (Tab, Enter) would land in the menu being left (CU-17tkuw6g7yg).
 */
export function useMenuTabOut({ open, setOpen, triggerRef }: MenuTabOutOptions) {
  const closedByTab = useRef<TabbedOut | null>(null);
  // Whether the menu is open as of the last commit: a Tab whose close the host did not take (a controlled `open` that
  // stays true) must leave no target behind for the next close.
  const openNow = useRef(open);
  useLayoutEffect(() => {
    openNow.current = open;
  }, [open]);

  const moveFocus = ({ target }: TabbedOut) => {
    const next = target?.isConnected ? target : triggerRef.current;
    next?.focus();
    // The browser's own Tab selects a field's text, so typing replaces it; `focus()` alone leaves the caret before it.
    if (next instanceof HTMLInputElement) next.select();
  };

  /** For the content's `onKeyDown`: whether the key was a Tab, and so is done with. */
  const leaveOnTab = (event: KeyboardEvent<HTMLElement>): boolean => {
    if (event.key !== 'Tab' || event.altKey || event.ctrlKey || event.metaKey) return false;
    event.preventDefault();
    // A modal's own Tab trap on the document would move the focus again.
    event.stopPropagation();
    const button = triggerRef.current;
    const tabbedOut: TabbedOut = { target: button ? tabOutTarget(button, event.shiftKey) : null, moved: false };
    closedByTab.current = tabbedOut;
    const content = event.currentTarget;
    content.style.animation = 'none';
    flushSync(() => setOpen(false));
    if (openNow.current) {
      // The host has not closed it: it will (then the close moves the focus), or it keeps the menu open.
      requestAnimationFrame(() => {
        if (!openNow.current || closedByTab.current !== tabbedOut) return;
        closedByTab.current = null;
        content.style.animation = '';
      });
    } else {
      tabbedOut.moved = true;
      moveFocus(tabbedOut);
    }
    return true;
  };

  /**
   * For the content's `onCloseAutoFocus`: whether Tab closed the menu, and so the focus is settled, whatever the host
   * asks. Radix's own answer (the button) is prevented, and with no control to reach the button takes it. Moved by the
   * key itself, the focus is left alone: a second Tab may already have taken it further.
   */
  const settleCloseFocus = (event: Event): boolean => {
    const tabbedOut = closedByTab.current;
    closedByTab.current = null;
    if (!tabbedOut) return false;
    event.preventDefault();
    if (!tabbedOut.moved) moveFocus(tabbedOut);
    return true;
  };

  return { leaveOnTab, settleCloseFocus };
}
