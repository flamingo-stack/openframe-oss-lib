import { act, fireEvent } from '@testing-library/react';

/** Types a draft as a person does. `ChatInputRef.setValue` is the host writing a finished one, over which no list opens. */
export function typeDraft(editor: HTMLElement, draft: string): void {
  act(() => editor.focus());
  editor.replaceChildren(draft);
  fireEvent.input(editor);
}
