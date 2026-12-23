/**
 * Where Tab goes from a portaled popup (a menu): the control after (or before) the popup's trigger in the page's tab
 * order, as if the popup had never taken the focus (WAI-ARIA APG, "Menu Button": Tab closes the menu and moves on).
 *
 * Inside a dialog the search stays in it and wraps around, so a menu opened in a modal never lets the focus out of it:
 * the modal's own Tab trap stands aside while the focus is in a portaled layer.
 */

/** What can take the focus by Tab, before the per-element checks below: the one list, shared with `useFocusTrap`. */
export const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ');

const TRAP = '[aria-modal="true"], [role="dialog"], [role="alertdialog"]';

/**
 * A popper's wrapper. A popup has a tab order of its own: from a button on the page its controls are not part of it, and
 * from a button inside it (the colour picker's format menu) they are all there is.
 */
const POPUP_LAYER = '[data-radix-popper-content-wrapper]';

/** Whether Tab stops at `element` from a button in `layer` (its popup, or null on the page). */
function isTabbable(element: HTMLElement, layer: Element | null): boolean {
  if (element.tabIndex < 0) return false;
  if ((element as HTMLButtonElement).disabled) return false;
  if (element.closest('[inert], [aria-hidden="true"], fieldset:disabled, [hidden]')) return false;
  if (element.closest(POPUP_LAYER) !== layer) return false;
  // `checkVisibility` sees `display: none` up the tree (a `max-md:hidden` control) and fixed elements alike; where it
  // is missing (jsdom), the checks above are what we have.
  if (typeof element.checkVisibility === 'function' && !element.checkVisibility({ visibilityProperty: true })) {
    return false;
  }
  return true;
}

/** The element Tab (`backward`: Shift+Tab) reaches from `trigger`, or null when there is none to reach. */
export function tabOutTarget(trigger: HTMLElement, backward: boolean): HTMLElement | null {
  const trap = trigger.closest<HTMLElement>(TRAP);
  const scope: ParentNode = trap ?? trigger.ownerDocument;
  const layer = trigger.closest(POPUP_LAYER);
  const candidates = Array.from(scope.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    element => element === trigger || isTabbable(element, layer),
  );
  const index = candidates.indexOf(trigger);
  if (index === -1) return null;
  const step = backward ? -1 : 1;
  const next = index + step;
  if (next >= 0 && next < candidates.length) return candidates[next] ?? null;
  // Off the end: a dialog wraps around, the page does not (the browser's own chrome is next).
  return trap ? (candidates[(next + candidates.length) % candidates.length] ?? null) : null;
}
