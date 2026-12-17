'use client';

import type React from 'react';
import { useCallback, useMemo, useRef, useState } from 'react';

function focusIsVisible() {
  const focused = document.activeElement;
  return focused instanceof HTMLElement && focused.matches(':focus-visible');
}

/**
 * A menu whose trigger also carries a tooltip saying what the control does: the menu's open state and the tooltip's,
 * kept apart. The tooltip shows on hover and on keyboard focus, but:
 *
 * - never while the menu is open, and opening the menu dismisses it for good (Radix closes a hovered tooltip only when
 *   the pointer leaves its content, which is not drawn while the menu is open, so a hover before the click would
 *   bring it back once the menu closes);
 * - not on the focus the menu hands back to its trigger after a mouse or touch pick (Radix opens a tooltip on any
 *   focus once the pointer is up; that focus is not `:focus-visible`);
 * - never while `disabled`, which also closes an open menu and keeps it from opening.
 *
 * Spread `triggerProps` on the `TooltipTrigger` (the menu's trigger itself, so the menu's rows never reach it).
 */
export function useMenuTriggerTooltip(disabled = false) {
  const [menuOpen, setMenuOpen] = useState(false);
  const [tooltipOpen, setTooltipOpen] = useState(false);
  const hoveredRef = useRef(false);

  // Closed while rendering, not from an effect, so the disabling render never commits with the menu still open (and
  // a menu opened while disabled never commits at all).
  if (menuOpen && disabled) setMenuOpen(false);

  const onMenuOpenChange = useCallback((next: boolean) => {
    setMenuOpen(next);
    if (next) setTooltipOpen(false);
  }, []);

  const onTooltipOpenChange = useCallback(
    (next: boolean) => {
      if (next && (menuOpen || !(hoveredRef.current || focusIsVisible()))) return;
      setTooltipOpen(next);
    },
    [menuOpen],
  );

  const triggerProps = useMemo(
    () => ({
      onPointerMove: (event: React.PointerEvent) => {
        if (event.pointerType !== 'touch') hoveredRef.current = true;
      },
      onPointerLeave: () => {
        hoveredRef.current = false;
      },
    }),
    [],
  );

  return {
    menuOpen,
    onMenuOpenChange,
    tooltipOpen: tooltipOpen && !disabled,
    onTooltipOpenChange,
    triggerProps,
  };
}
