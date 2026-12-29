/** The theater gives the focus back to the card that opened it: no Trigger of its own, it fell to <body> on close. */
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';

import { InlineWalkthroughVideo } from '../walkthrough-video';

vi.mock('../video', () => ({ Video: () => <div data-testid="player" /> }));

const VIDEO = { id: 'v1', mainVideoUrl: 'https://example.com/a.m3u8', posterUrl: null, title: 'Demo' };

it.each([
  ['Esc', () => fireEvent.keyDown(document.body, { key: 'Escape' })],
  ['the close button', () => fireEvent.click(screen.getByRole('button', { name: 'Close' }))],
])('walkthrough-video: closing the theater by %s puts the focus on the card', async (_closing, close) => {
  render(<InlineWalkthroughVideo video={VIDEO} />);
  const card = await screen.findByRole('button', { name: /Play Demo Video/ });
  card.focus();
  fireEvent.click(card);
  const theater = await screen.findByRole('dialog');
  await waitFor(() => expect(card).not.toHaveFocus());
  close();
  await waitFor(() => expect(theater).not.toBeInTheDocument());
  await act(() => new Promise(resolve => setTimeout(resolve, 20)));
  expect(card).toHaveFocus();
});
