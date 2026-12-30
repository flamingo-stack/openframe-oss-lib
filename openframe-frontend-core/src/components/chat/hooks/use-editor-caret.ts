'use client';

/**
 * The composer's caret, kept the way a textarea keeps one. A contenteditable forgets its caret when it loses the
 * focus, and any focus that does not come from a click into it (code, a picker or the `/` list closing, Tab) puts the
 * caret at its start. So the editor remembers where its caret last was, and every such focus puts it back there.
 */

import { type RefObject, useCallback, useEffect, useRef } from 'react';

/** The caret at the end of the editor, before its line placeholder (that is the empty last line). */
export function placeCaretAtEnd(el: HTMLElement): void {
  const sel = typeof window !== 'undefined' ? window.getSelection() : null;
  if (!sel) return;
  const range = document.createRange();
  range.selectNodeContents(el);
  if (el.lastChild?.nodeName === 'BR') range.setEndBefore(el.lastChild);
  range.collapse(false);
  sel.removeAllRanges();
  sel.addRange(range);
}

export interface EditorCaret {
  /** Remembers where the caret is now (after the editor's content was rebuilt, and on blur). */
  rememberCaret: () => void;
  /** The editor's focus handler: a click places the caret where it lands, any other focus gets back the one it had. */
  onFocus: () => void;
  /** The editor's pointer handlers: they tell a click's focus from any other. */
  onPointerDown: () => void;
  onPointerUp: () => void;
}

export function useEditorCaret(editorRef: RefObject<HTMLDivElement | null>): EditorCaret {
  const caretRef = useRef<Range | null>(null);
  const pointerFocusRef = useRef(false);
  const rememberCaret = useCallback(() => {
    const el = editorRef.current;
    const sel = typeof window !== 'undefined' ? window.getSelection() : null;
    if (!el || !sel || sel.rangeCount === 0 || !el.contains(sel.anchorNode)) return;
    caretRef.current = sel.getRangeAt(0).cloneRange();
  }, [editorRef]);
  const restoreCaret = useCallback(() => {
    const el = editorRef.current;
    const sel = typeof window !== 'undefined' ? window.getSelection() : null;
    if (!el || !sel) return;
    const saved = caretRef.current;
    if (saved && el.contains(saved.startContainer) && el.contains(saved.endContainer)) {
      sel.removeAllRanges();
      sel.addRange(saved.cloneRange());
    } else placeCaretAtEnd(el);
  }, [editorRef]);
  useEffect(() => {
    const onSelectionChange = () => {
      if (document.activeElement === editorRef.current) rememberCaret();
    };
    document.addEventListener('selectionchange', onSelectionChange);
    return () => document.removeEventListener('selectionchange', onSelectionChange);
  }, [editorRef, rememberCaret]);
  const onFocus = useCallback(() => {
    // Once the browser has placed its own caret (at the start, right after the focus events).
    if (pointerFocusRef.current) pointerFocusRef.current = false;
    else
      queueMicrotask(() => {
        if (document.activeElement === editorRef.current) restoreCaret();
      });
  }, [editorRef, restoreCaret]);
  const onPointerDown = useCallback(() => {
    pointerFocusRef.current = true;
  }, []);
  const onPointerUp = useCallback(() => {
    pointerFocusRef.current = false;
  }, []);
  return { rememberCaret, onFocus, onPointerDown, onPointerUp };
}
