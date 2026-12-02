/**
 * Shift+Enter in `ChatInput` puts the caret on the new line. A newline that ends the content gets a trailing `<br>`
 * (the line placeholder: a final line feed in a pre-wrap block opens no line box), the caret goes before it, and the
 * draft never sees it. jsdom lays nothing out, so these pin the DOM the browser draws from: where the next typed
 * character lands, and what the draft reads.
 */

import { act, fireEvent, render, screen } from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ChatInput } from '../chat-input';
import type { ChatInputProps, ChatInputRef } from '../types/component.types';

function setup(draft: string, props: Partial<ChatInputProps> = {}) {
  const ref = createRef<ChatInputRef>();
  const onSend = vi.fn();
  render(<ChatInput ref={ref} onSend={onSend} {...props} />);
  act(() => {
    ref.current?.setValue(draft);
  });
  const editor = screen.getByRole('textbox');
  return { ref, onSend, editor, shiftEnter: () => fireEvent.keyDown(editor, { key: 'Enter', shiftKey: true }) };
}

/** Where typing leaves the caret: inside the text node, `offset` characters in (its end by default). */
function caretInText(editor: HTMLElement, offset?: number) {
  const text = editor.childNodes[0];
  const range = document.createRange();
  range.setStart(text, offset ?? text.textContent?.length ?? 0);
  range.collapse(true);
  window.getSelection()?.removeAllRanges();
  window.getSelection()?.addRange(range);
}

/** A typed character goes in at the caret; jsdom does not type, so the test puts it there the way the browser would
 *  and reports the input. */
function typeAtCaret(editor: HTMLElement, text: string) {
  window.getSelection()?.getRangeAt(0).insertNode(document.createTextNode(text));
  fireEvent.input(editor);
}

describe('ChatInput Shift+Enter', () => {
  it('opens a line with the caret on it at the end of the draft, without sending', () => {
    const { ref, onSend, editor, shiftEnter } = setup('QA first line');
    caretInText(editor);
    shiftEnter();

    expect(editor.innerHTML).toBe('QA first line\n<br>');
    expect(window.getSelection()?.isCollapsed).toBe(true);
    expect(ref.current?.getValue()).toBe('QA first line\n');
    expect(onSend).not.toHaveBeenCalled();

    typeAtCaret(editor, 'Y');
    expect(ref.current?.getValue()).toBe('QA first line\nY');
    expect(editor.innerHTML).toBe('QA first line\nY<br>');
  });

  it('does the same with the caret after the last node rather than in it', () => {
    // `setValue` leaves the caret there (`placeCaretAtEnd`).
    const { editor, shiftEnter } = setup('QA first line');
    shiftEnter();
    expect(editor.innerHTML).toBe('QA first line\n<br>');
    typeAtCaret(editor, 'Y');
    expect(editor.innerHTML).toBe('QA first line\nY<br>');
  });

  it('never stacks placeholders: one more Shift+Enter is one more line', () => {
    const { ref, editor, shiftEnter } = setup('QA first line');
    caretInText(editor);
    shiftEnter();
    shiftEnter();
    expect(editor.innerHTML).toBe('QA first line\n\n<br>');
    expect(ref.current?.getValue()).toBe('QA first line\n\n');
    typeAtCaret(editor, 'Y');
    expect(editor.innerHTML).toBe('QA first line\n\nY<br>');
  });

  it('adds no placeholder in the middle of the text, where the rest of it holds the line', () => {
    const { ref, editor, shiftEnter } = setup('ab');
    caretInText(editor, 1);
    shiftEnter();
    expect(editor.innerHTML).toBe('a\nb');
    expect(ref.current?.getValue()).toBe('a\nb');
  });

  it('scrolls a box at its height cap to the new last line', () => {
    const { editor, shiftEnter } = setup('a long draft');
    Object.defineProperty(editor, 'scrollHeight', { configurable: true, value: 400 });
    caretInText(editor);
    shiftEnter();
    expect(editor.scrollTop).toBe(400);
  });

  it('scrolls again on each further Shift+Enter at the end, where the placeholder is already there', () => {
    const { editor, shiftEnter } = setup('a long draft');
    // Each line feed grows the content by a line, as a laid-out box would.
    Object.defineProperty(editor, 'scrollHeight', {
      configurable: true,
      get: () => 200 + 24 * (editor.textContent?.split('\n').length ?? 1),
    });
    caretInText(editor);
    shiftEnter();
    expect(editor.scrollTop).toBe(editor.scrollHeight);
    shiftEnter();
    expect(editor.innerHTML).toBe('a long draft\n\n<br>');
    expect(editor.scrollTop).toBe(editor.scrollHeight);
  });

  it('does not scroll for a line feed in the middle of the text', () => {
    const { editor, shiftEnter } = setup('ab');
    Object.defineProperty(editor, 'scrollHeight', { configurable: true, value: 400 });
    caretInText(editor, 1);
    shiftEnter();
    expect(editor.scrollTop).toBe(0);
  });

  it('sends what was typed on both lines, with nothing from the placeholder', () => {
    const { onSend, editor, shiftEnter } = setup('QA first line');
    caretInText(editor);
    shiftEnter();
    typeAtCaret(editor, 'second line');
    fireEvent.keyDown(editor, { key: 'Enter' });
    expect(onSend).toHaveBeenCalledWith('QA first line\nsecond line');
  });

  it('gives a pasted text that ends in a newline the same line', () => {
    const { ref, editor } = setup('abc');
    fireEvent.paste(editor, { clipboardData: { getData: () => 'x\n', files: [] } });
    expect(editor.innerHTML).toBe('abcx\n<br>');
    expect(ref.current?.getValue()).toBe('abcx\n');
    typeAtCaret(editor, 'Y');
    expect(editor.innerHTML).toBe('abcx\nY<br>');
  });

  it('pastes a text with no trailing newline as it always did', () => {
    const { ref, editor } = setup('abc');
    fireEvent.paste(editor, { clipboardData: { getData: () => 'x', files: [] } });
    expect(editor.innerHTML).toBe('abcx');
    expect(ref.current?.getValue()).toBe('abcx');
  });

  it('gives a value set from code that ends in a newline the line, with the caret on it', () => {
    const { ref, editor } = setup('a\n');
    expect(editor.innerHTML).toBe('a\n<br>');
    expect(ref.current?.getValue()).toBe('a\n');
    typeAtCaret(editor, 'b');
    expect(editor.innerHTML).toBe('a\nb<br>');
  });

  it('keeps the line when Esc drops an @ query typed on a new line', () => {
    const { ref, editor } = setup('abc\n@', { onMentionQueryChange: vi.fn() });
    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(ref.current?.getValue()).toBe('abc\n');
    expect(editor.innerHTML).toBe('abc\n<br>');
    typeAtCaret(editor, 'd');
    expect(editor.innerHTML).toBe('abc\nd<br>');
  });
});
