import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ChatMessageRow } from '../chat-message-row';

describe('ChatMessageRow loading form', () => {
  it('draws the footer the caller gives, so a row with a footer keeps its height while it loads', () => {
    render(<ChatMessageRow loading displayName="" body="" footer={<span data-testid="footer-loading" />} />);
    expect(screen.getByTestId('footer-loading')).toBeTruthy();
  });

  it('draws no footer when the caller gives none', () => {
    render(<ChatMessageRow loading displayName="" body="" />);
    expect(screen.queryByTestId('footer-loading')).toBeNull();
  });
});
