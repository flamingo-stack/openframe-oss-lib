'use client';

/**
 * The dialog being created, for the engine: what a send made meanwhile waits for (`dialogCreateRef`), and what the
 * composer shows (`creating`).
 */

import { type RefObject, useCallback, useRef, useState } from 'react';

interface DialogCreateStart {
  /** The dialog on screen when it began. */
  from: string | null;
  /** Whether the assistant speaks first in it (a launcher's intent): the next message is then the user's. */
  greets: boolean;
}

/** A dialog being created. */
export interface DialogCreate extends DialogCreateStart {
  /** Its id once it is open; null when it could not be created. */
  opened: Promise<string | null>;
}

export interface UseDialogCreateResult {
  /** The newest create still running. */
  creating: DialogCreateStart | null;
  /** The create a send belongs to: kept until it fails, or the engine clears it as the dialog on screen changes. */
  dialogCreateRef: RefObject<DialogCreate | null>;
  /** Runs `create`, then `open` with the new id. Resolves to that id, or null when it could not be created. */
  trackCreate: (
    start: DialogCreateStart,
    create: () => Promise<{ dialogId: string }>,
    open: (dialogId: string) => void,
  ) => Promise<string | null>;
}

export function useDialogCreate(): UseDialogCreateResult {
  const [creating, setCreating] = useState<DialogCreateStart | null>(null);
  const dialogCreateRef = useRef<DialogCreate | null>(null);

  const trackCreate = useCallback<UseDialogCreateResult['trackCreate']>((start, create, open) => {
    const run = async (): Promise<string | null> => {
      try {
        const { dialogId } = await create();
        open(dialogId);
        return dialogId;
      } catch (err) {
        console.error('[useChatEngine] createDialog failed:', err);
        return null;
      } finally {
        // In the same update as `open`: the render that shows the new dialog is the one its create ends in. Another
        // create begun meanwhile (from a new chat the user switched to) is still running.
        setCreating(current => (current === start ? null : current));
      }
    };
    setCreating(start);
    const tracked: DialogCreate = { ...start, opened: run() };
    dialogCreateRef.current = tracked;
    void tracked.opened.then(dialogId => {
      // Nothing opened, so no dialog change ends it.
      if (dialogId === null && dialogCreateRef.current === tracked) dialogCreateRef.current = null;
    });
    return tracked.opened;
  }, []);

  return { creating, dialogCreateRef, trackCreate };
}
