/**
 * A legal document's heading while it is read: its loading form, never a stand-in title. "Legal document" was drawn
 * until the document answered and then changed to its own title, a flash at the top of the page on every open.
 */
import { act, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { LegalDocumentPage } from '../legal-document-page';

let answer: (() => void) | null = null;

beforeEach(() => {
  answer = null;
  vi.stubGlobal(
    'fetch',
    vi.fn(
      () =>
        new Promise<Response>(resolve => {
          answer = () =>
            resolve(
              new Response(JSON.stringify({ title: 'Security Policy', content: 'Body', sections: [] }), {
                status: 200,
              }),
            );
        }),
    ),
  );
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('LegalDocumentPage heading', () => {
  it('draws no stand-in title while the document is read, then its own', async () => {
    render(<LegalDocumentPage docType="security" apiEndpoint="/legal/security" shell={false} backButton={false} />);

    expect(screen.queryByText('Legal document')).toBeNull();

    await waitFor(() => expect(answer).not.toBeNull());
    await act(async () => {
      answer?.();
    });

    await waitFor(() => expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('Security Policy'));
  });
});
