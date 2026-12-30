'use client';

import { type RefObject, useCallback, useRef, useState } from 'react';
import type { MentionMeta } from '../types';
import { placeCaretAtOffset, rebuildDom, serialize } from '../utils/composer-dom';
import { placeCaretAtEnd } from './use-editor-caret';

const holdsChip = (el: HTMLElement) => el.querySelector('[data-token]') !== null;

/**
 * The message box's draft. The browser owns the editor's DOM: typing is read back from it (`readTyped`), and whatever
 * code writes goes through `applyValue`, which rebuilds it.
 */
export function useComposerDraft(editorRef: RefObject<HTMLDivElement | null>, rememberCaret: () => void) {
  const [value, setValue] = useState('');
  /** Code wrote the draft whole and nobody typed since: there is nothing to choose, so no list opens over it. */
  const [finished, setFinished] = useState(false);
  // Whether the editor holds at least one committed mention chip: it alone needs the tall line box (see the editor's
  // className). Read from the DOM, NOT by testing the draft for a record link: a link typed or pasted by hand is text
  // until `rebuildDom` makes it a chip, so the two writers below cover every path.
  const [hasChips, setHasChips] = useState(false);
  // The draft now and its committed chips' meta, for reads within the same tick (the imperative handle, a refused send).
  // The two writers below keep it.
  const valueRef = useRef('');
  const metaRef = useRef<Map<string, MentionMeta>>(new Map());

  const applyValue = useCallback(
    (
      next: string,
      { caret = 'end', finished: isFinished = false }: { caret?: 'end' | number; finished?: boolean } = {},
    ) => {
      const el = editorRef.current;
      if (el) {
        rebuildDom(el, next, metaRef.current);
        if (typeof caret === 'number') placeCaretAtOffset(el, caret);
        else placeCaretAtEnd(el);
        rememberCaret();
        setHasChips(holdsChip(el));
      }
      valueRef.current = next;
      setValue(next);
      setFinished(isFinished);
    },
    [editorRef, rememberCaret],
  );

  const readTyped = useCallback(() => {
    const el = editorRef.current;
    if (!el) return;
    setHasChips(holdsChip(el));
    valueRef.current = serialize(el);
    setValue(valueRef.current);
    setFinished(false);
  }, [editorRef]);

  return { value, finished, hasChips, valueRef, metaRef, applyValue, readTyped };
}
