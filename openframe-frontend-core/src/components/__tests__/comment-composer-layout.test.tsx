import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { CommentComposer } from '../comment-composer';

describe('CommentComposer layout', () => {
  it('puts the extras (a comment type) before Send, so a phone shows them in that order', () => {
    render(<CommentComposer onSubmit={() => {}} extras={<button type="button">Note</button>} />);
    const note = screen.getByRole('button', { name: 'Note' });
    const send = screen.getByRole('button', { name: 'Send' });
    expect(note.compareDocumentPosition(send) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });
});
