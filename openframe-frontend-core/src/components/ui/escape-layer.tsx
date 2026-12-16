'use client';

import { DismissableLayer } from '@radix-ui/react-dismissable-layer';
import type { ReactElement } from 'react';

/**
 * Puts a popup that handles its own Esc (a combobox list, a picker) on Radix's layer stack while it is shown.
 *
 * A Radix dialog or drawer reads Esc on the document in the capture phase, before any element sees it, and closes
 * unless a layer above it is open. So Esc in a popup inside a drawer closed the popup AND the drawer, with the draft
 * in it, whatever the popup's own key handler did. On the stack the popup is the topmost layer, the dialog leaves Esc
 * alone, and the popup's own Esc rule runs as it does outside a dialog. A dialog that listens on the document without
 * Radix (`ModalV2`) already skips an Esc the popup's handler prevented.
 *
 * Only the place on the stack is wanted: no dismissal is wired here, so the popup keeps its own Esc, outside-click and
 * focus rules. Render it only while the popup is shown; a hidden popup on the stack would keep the dialog from closing.
 */
export function EscapeLayer({ children }: { children: ReactElement }) {
  return <DismissableLayer asChild>{children}</DismissableLayer>;
}
