'use client';

import { DismissableLayer } from '@radix-ui/react-dismissable-layer';
import type { ReactElement } from 'react';

/**
 * Puts a popup inside a dialog or drawer on Radix's layer stack while it is shown, so Esc is the popup's.
 *
 * A Radix dialog or drawer reads Esc on the document in the capture phase, before any element sees it, and closes
 * unless a layer above it is open. So Esc in a popup inside a drawer closed the popup AND the drawer, with the draft
 * in it, whatever the popup's own key handler did. On the stack the popup is the topmost layer, the dialog leaves Esc
 * alone, and the popup's own Esc rule runs as it does outside a dialog. A dialog that listens on the document without
 * Radix (`ModalV2`) already skips an Esc the popup's handler prevented.
 *
 * A popup whose own key handler closes it on Esc (a combobox list, a picker) needs only the place on the stack. One that
 * has none, or may be open while the focus is elsewhere, gives `onEscape`: it is called for an Esc pressed anywhere
 * while the popup is the topmost layer, and the key is marked as handled. Either way the popup keeps its own
 * outside-click and focus rules. Render the layer only while the popup is shown, and only when something closes it on
 * Esc: on the stack it keeps the dialog from closing.
 *
 * The stack is per copy of `@radix-ui/react-dismissable-layer`: this layer and the dialog must use the SAME copy, or
 * each sits on a stack of its own and Esc closes the dialog again. So the package.json range is wide (`^1.1.0`): npm
 * reuses the copy the app's `@radix-ui/react-dialog` already installed (the hub's 1.1.10, the app's 1.1.11) instead of
 * adding one beside it. Check an app's lockfile after a pin: no copy nested under this package.
 */
export function EscapeLayer({ onEscape, children }: { onEscape?: () => void; children: ReactElement }) {
  const onEscapeKeyDown = (event: KeyboardEvent) => {
    if (!onEscape) return;
    event.preventDefault();
    onEscape();
  };
  return (
    <DismissableLayer asChild onEscapeKeyDown={onEscapeKeyDown}>
      {children}
    </DismissableLayer>
  );
}
