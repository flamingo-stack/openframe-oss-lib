/**
 * What becomes of the composer when the conversation on screen changes (`nextComposerScope`). The panel's own tests
 * (`embeddable-chat-composer-scope.test.tsx`) cover the box itself.
 */

import { act, renderHook } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import {
  type ComposerMove,
  type ComposerScope,
  type ComposerSurroundings,
  nextComposerScope,
  useComposerScope,
} from '../use-composer-scope';

const scopeOf = (dialogId: string | null, creating: ComposerScope['creating'] = null): ComposerScope => ({
  dialogId,
  mode: 'mingo',
  creating,
});
const around = (dialogId: string | null, rest: Partial<ComposerSurroundings> = {}): ComposerSurroundings => ({
  dialogId,
  mode: 'mingo',
  isCreatingDialog: false,
  isNaming: false,
  isEmpty: true,
  ...rest,
});
const fromOpen = { from: 'd-1', keepsDraft: true };
const fromNewChat = { from: null, keepsDraft: true };

describe('nextComposerScope', () => {
  it('is the same scope while nothing changes', () => {
    const scope = scopeOf('d-1');
    expect(nextComposerScope(scope, around('d-1'))).toEqual({ scope, move: null });
    expect(nextComposerScope(scope, around('d-1')).scope).toBe(scope);
  });

  it.each<[string, ComposerScope, ComposerSurroundings, ComposerMove]>([
    ['another dialog', scopeOf('d-1'), around('d-2'), 'left'],
    ['back to the new-chat surface', scopeOf('d-1'), around(null), 'left'],
    ['a dialog opened from the list, from the new-chat surface', scopeOf(null), around('d-1'), 'left'],
    ['the other mode', scopeOf('d-1'), around('d-1', { mode: 'guide' }), 'left'],
    ["this panel's send naming the new chat", scopeOf(null), around('d-1', { isNaming: true }), 'named'],
    ['another dialog while a send is on its way', scopeOf('d-1'), around('d-2', { isNaming: true }), 'left'],
    ['the created dialog, over an open one', scopeOf('d-1', fromOpen), around('d-new'), 'created'],
    ['the created dialog, over the new-chat surface', scopeOf(null, fromNewChat), around('d-new'), 'created'],
    ['the created dialog, a draft held', scopeOf('d-1', { from: 'd-1', keepsDraft: false }), around('d-new'), 'left'],
    ['the created dialog, from another one', scopeOf('d-2', fromOpen), around('d-new'), 'left'],
    ['another dialog mid-create', scopeOf('d-1', fromOpen), around('d-2', { isCreatingDialog: true }), 'left'],
    ['the new-chat surface as a create ends', scopeOf('d-1', fromOpen), around(null), 'left'],
    ['the other mode as a create ends', scopeOf('d-1', fromOpen), around('d-new', { mode: 'guide' }), 'left'],
  ])('%s', (_name, scope, now, move) => {
    const next = nextComposerScope(scope, now);
    expect(next.move).toBe(move);
    expect(next.scope).toMatchObject({ dialogId: now.dialogId, mode: now.mode });
  });

  it.each([
    ['an empty composer over an open dialog', 'd-1', true, true],
    ['a draft in an open dialog', 'd-1', false, false],
    ['a draft on the new-chat surface', null, false, true],
  ])('as a create begins, %s: the composer goes along = %s', (_name, dialogId, isEmpty, keepsDraft) => {
    const { scope, move } = nextComposerScope(scopeOf(dialogId), around(dialogId, { isCreatingDialog: true, isEmpty }));
    expect(move).toBeNull();
    expect(scope.creating).toEqual({ from: dialogId, keepsDraft });
  });

  it('keeps what it decided at the click, whatever is typed after it, and forgets it when the create fails', () => {
    const creating = scopeOf('d-1', fromOpen);
    expect(nextComposerScope(creating, around('d-1', { isCreatingDialog: true, isEmpty: false })).scope).toBe(creating);
    expect(nextComposerScope(creating, around('d-1')).scope.creating).toBeNull();
  });
});

describe('useComposerScope', () => {
  it('starts the composer over on a switch only, and tells the host the dialog a send created', () => {
    const onDialogCreated = vi.fn();
    const { result, rerender } = renderHook(
      ({ dialogId, isNaming }: { dialogId: string | null; isNaming: boolean }) =>
        useComposerScope({
          dialogId,
          mode: 'mingo',
          isCreatingDialog: false,
          isNaming,
          hasStaged: false,
          onDialogCreated,
        }),
      { initialProps: { dialogId: null as string | null, isNaming: false } },
    );
    act(() => result.current.onDraftChange('typed'));
    rerender({ dialogId: 'd-new', isNaming: true });
    expect(result.current.composerKey).toBe(0);
    expect(onDialogCreated.mock.calls).toEqual([['d-new']]);

    rerender({ dialogId: 'd-2', isNaming: false });
    expect(result.current.composerKey).toBe(1);
    expect(result.current.composerKeyRef.current).toBe(1);
    expect(onDialogCreated).toHaveBeenCalledTimes(1);
  });

  it.each([
    ['a file or a context chip', { hasStaged: true, text: '' }, 1],
    ['text', { hasStaged: false, text: 'for the first dialog' }, 1],
    ['only spaces', { hasStaged: false, text: '  ' }, 0],
  ])('with %s in an open dialog at the click', (_name, { hasStaged, text }, key) => {
    const { result, rerender } = renderHook(
      ({ dialogId, isCreatingDialog }: { dialogId: string; isCreatingDialog: boolean }) =>
        useComposerScope({ dialogId, mode: 'mingo', isCreatingDialog, isNaming: false, hasStaged }),
      { initialProps: { dialogId: 'd-1', isCreatingDialog: false } },
    );
    act(() => result.current.onDraftChange(text));
    rerender({ dialogId: 'd-1', isCreatingDialog: true });
    rerender({ dialogId: 'd-new', isCreatingDialog: false });
    expect(result.current.composerKey).toBe(key);
  });
});
