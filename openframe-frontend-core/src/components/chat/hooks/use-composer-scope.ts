'use client';

/**
 * Which conversation the composer on screen belongs to, and what becomes of the composer when that changes.
 *
 * The composer belongs to the conversation on screen: leaving it (another dialog opened from the list, a notification
 * or a link, back to the list, a new chat, the Mingo ⇄ Guide toggle) drops everything unsent, and nothing typed for one
 * conversation may bleed into another. Two id changes are NOT a switch:
 * - `null → id` while a send from the new-chat surface is naming it (`isNaming`);
 * - the dialog a launcher asked for opening over the surface it was asked from: what is typed between the click and the
 *   new dialog is for that dialog. From the new-chat surface the whole composer comes along; from an open dialog only if
 *   it was empty at the click, since a draft in it was for that dialog.
 */

import { type RefObject, useCallback, useEffect, useRef, useState } from 'react';
import type { ChatMode } from './use-unified-chat';

export interface ComposerScope {
  dialogId: string | null;
  mode: ChatMode;
  /** A dialog being created: the one open when that began, and whether the composer goes along to the new one. */
  creating: { from: string | null; keepsDraft: boolean } | null;
}

/** What the render knows. */
export interface ComposerSurroundings {
  dialogId: string | null;
  mode: ChatMode;
  isCreatingDialog: boolean;
  /** A send from the new-chat surface is on its way: the id that lands is this conversation's. */
  isNaming: boolean;
  /** Nothing unsent is in the composer. */
  isEmpty: boolean;
}

/**
 * The composer's conversation changed: a send of this panel named it, a dialog created from it opened (both keep the
 * composer), or it was left (the composer starts over).
 */
export type ComposerMove = 'named' | 'created' | 'left';

/** The scope for this render (the same object when nothing changed), and the move that led to it. */
export function nextComposerScope(
  scope: ComposerScope,
  { dialogId, mode, isCreatingDialog, isNaming, isEmpty }: ComposerSurroundings,
): { scope: ComposerScope; move: ComposerMove | null } {
  const { creating } = scope;
  const changed = scope.dialogId !== dialogId || scope.mode !== mode;
  if (!changed && (creating !== null) === isCreatingDialog) return { scope, move: null };

  const begun = creating ?? { from: dialogId, keepsDraft: changed || dialogId === null || isEmpty };
  const next: ComposerScope = { dialogId, mode, creating: isCreatingDialog ? begun : null };
  if (!changed) return { scope: next, move: null };

  const opens = dialogId !== null && scope.mode === mode;
  if (opens && isNaming && scope.dialogId === null) return { scope: next, move: 'named' };
  // The render that opens a created dialog is the one its create ends in.
  const opensCreated = opens && !isCreatingDialog && creating?.keepsDraft === true && creating.from === scope.dialogId;
  return { scope: next, move: opensCreated ? 'created' : 'left' };
}

export interface UseComposerScopeOptions extends Omit<ComposerSurroundings, 'isEmpty'> {
  /** Context chips or files are staged. */
  hasStaged: boolean;
  /** Told the dialog a send of this panel created (`named`). */
  onDialogCreated?: (dialogId: string) => void;
}

export interface UseComposerScopeResult {
  /** Grows when the composer starts over. As the composer's `key` it drops the draft in the commit that shows the new
   *  conversation; an effect would paint one frame of the old draft under it. */
  composerKey: number;
  /** The composer on screen, for a callback that outlives its render. */
  composerKeyRef: RefObject<number>;
  /** The move of this render, for the state the caller resets with it, also while rendering. */
  move: ComposerMove | null;
  /** Report every change of the draft text. */
  onDraftChange: (value: string) => void;
}

export function useComposerScope({
  dialogId,
  mode,
  isCreatingDialog,
  isNaming,
  hasStaged,
  onDialogCreated,
}: UseComposerScopeOptions): UseComposerScopeResult {
  const [scope, setScope] = useState<ComposerScope>({ dialogId, mode, creating: null });
  const [isDraftEmpty, setIsDraftEmpty] = useState(true);
  const [composerKey, setComposerKey] = useState(0);
  const [createdDialogId, setCreatedDialogId] = useState<string | null>(null);

  // Adjusted while rendering: React's documented pattern for a reset the render already has the answer to.
  const { scope: nextScope, move } = nextComposerScope(scope, {
    dialogId,
    mode,
    isCreatingDialog,
    isNaming,
    isEmpty: isDraftEmpty && !hasStaged,
  });
  if (nextScope !== scope) setScope(nextScope);
  if (move === 'named') setCreatedDialogId(dialogId);
  if (move === 'left') {
    setIsDraftEmpty(true);
    setComposerKey(key => key + 1);
  }

  const composerKeyRef = useRef(composerKey);
  useEffect(() => {
    composerKeyRef.current = composerKey;
  }, [composerKey]);

  // Told after the commit that shows the new dialog: the host typically navigates on it, which must not happen while
  // the panel renders. Keyed on the id alone, so a host callback that changes identity is not re-told.
  const onDialogCreatedRef = useRef(onDialogCreated);
  useEffect(() => {
    onDialogCreatedRef.current = onDialogCreated;
  });
  useEffect(() => {
    if (createdDialogId !== null) onDialogCreatedRef.current?.(createdDialogId);
  }, [createdDialogId]);

  const onDraftChange = useCallback((value: string) => setIsDraftEmpty(value.trim() === ''), []);

  return { composerKey, composerKeyRef, move, onDraftChange };
}
