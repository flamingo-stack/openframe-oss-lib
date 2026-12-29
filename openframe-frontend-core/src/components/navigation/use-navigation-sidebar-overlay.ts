'use client';

import { useEffect, useRef, type RefObject } from 'react';
import { useFocusTrap } from '../../hooks/ui/use-focus-trap';
import { useIsomorphicLayoutEffect } from '../../hooks/ui/use-isomorphic-layout-effect';

interface UseNavigationSidebarOverlayOptions {
  /** The overlay is drawn: the tablet form, expanded. */
  open: boolean;
  /** `overlay: 'drawer'`: no rail, opened from the host's own button. */
  drawer: boolean;
  asideRef: RefObject<HTMLElement | null>;
  onClose: () => void;
  /** `NavigationSidebarConfig.onOverlayOpenChange`. */
  onOpenChange: ((open: boolean) => void) | undefined;
}

/** What the sidebar does while it floats over the content: Escape, the focus, and telling the host. */
export function useNavigationSidebarOverlay({
  open,
  drawer,
  asideRef,
  onClose,
  onOpenChange,
}: UseNavigationSidebarOverlayOptions): void {
  // Dismiss the tablet overlay with Escape so it behaves like a transient panel
  useEffect(() => {
    if (!open) return undefined;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    document.addEventListener('keydown', handleKeyDown);
    return () => document.removeEventListener('keydown', handleKeyDown);
  }, [open, onClose]);

  // `'drawer'`: opened from the host's own button, far from the rows in the tab order, so focus goes
  // in with it and comes back to that button on close, as in the phone burger menu. Escape is the
  // listener's above.
  useFocusTrap(asideRef, drawer && open);

  // Read off the state itself, not off the calls that set it, so no way of closing is missed: the
  // form ending while open (the window widened) and the unmount included. Before the paint: the
  // host's button turns with the overlay, and a quick second click finds it so.
  const onOpenChangeRef = useRef(onOpenChange);
  useIsomorphicLayoutEffect(() => {
    onOpenChangeRef.current = onOpenChange;
  });
  useIsomorphicLayoutEffect(() => {
    if (!open) return undefined;
    onOpenChangeRef.current?.(true);
    return () => onOpenChangeRef.current?.(false);
  }, [open]);
}
