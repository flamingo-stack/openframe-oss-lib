'use client';

import * as DialogPrimitive from '@radix-ui/react-dialog';
import {
  type ComponentPropsWithoutRef,
  type ComponentRef,
  createContext,
  forwardRef,
  type ReactNode,
  type RefObject,
  useContext,
  useInsertionEffect,
  useRef,
} from 'react';

import { focusReturnTarget } from '../../utils/focus-return-target';

/**
 * Radix gives the focus back only to a Trigger. A panel the page opens by its own state has none, and the focus fell to
 * <body> on close. These pieces remember what had the focus when the panel opened, and give it back there. Every Radix
 * dialog of the library is built on them: a new one takes `DialogRoot` and `DialogPanel` instead of Radix's own.
 */

/** What opened the panel. Null under a bare Radix root: its content then closes as Radix has it. */
const OpenerContext = createContext<RefObject<HTMLElement | null> | null>(null);

/** Around a panel's root, which is on the page before the panel is and so sees what had the focus at that moment. */
export function FocusReturnProvider({ open = false, children }: { open?: boolean; children: ReactNode }) {
  const openerRef = useRef<HTMLElement | null>(null);

  // An insertion effect, the only one that runs before React gives the focus to an `autoFocus` field of the panel (it
  // does so before layout effects). Radix moves the focus into the panel later still, and a menu that opened the panel
  // still has its row on the page.
  useInsertionEffect(() => {
    if (open) openerRef.current = focusReturnTarget(document.activeElement as HTMLElement | null);
  }, [open]);

  return <OpenerContext.Provider value={openerRef}>{children}</OpenerContext.Provider>;
}

/**
 * The panel's `onCloseAutoFocus`. The host's own handler runs first and can keep the focus with `preventDefault`. The
 * focus is not taken from where the user or the page has put it meanwhile. The event is left as it is, so that Radix
 * still gives the focus to a Trigger, when there is one.
 */
export function useFocusReturn(onCloseAutoFocus?: (event: Event) => void) {
  const openerRef = useContext(OpenerContext);

  return (event: Event) => {
    onCloseAutoFocus?.(event);
    if (event.defaultPrevented) return;
    const focused = document.activeElement;
    const panel = event.currentTarget instanceof Node ? event.currentTarget : null;
    const isFocusFree = !focused || focused === document.body || panel?.contains(focused);
    // An opener that has left the page takes no focus: it stays on <body>.
    if (isFocusFree) openerRef?.current?.focus({ preventScroll: true });
  };
}

/** Radix's dialog root, for a panel that gives the focus back. */
export const DialogRoot = (props: ComponentPropsWithoutRef<typeof DialogPrimitive.Root>) => (
  <FocusReturnProvider open={props.open ?? props.defaultOpen}>
    <DialogPrimitive.Root {...props} />
  </FocusReturnProvider>
);
DialogRoot.displayName = DialogPrimitive.Root.displayName;

/** Radix's dialog content, for a panel that gives the focus back. */
export const DialogPanel = forwardRef<
  ComponentRef<typeof DialogPrimitive.Content>,
  ComponentPropsWithoutRef<typeof DialogPrimitive.Content>
>(({ onCloseAutoFocus, ...props }, ref) => {
  const returnFocus = useFocusReturn(onCloseAutoFocus);
  return <DialogPrimitive.Content ref={ref} {...props} onCloseAutoFocus={returnFocus} />;
});
DialogPanel.displayName = DialogPrimitive.Content.displayName;
