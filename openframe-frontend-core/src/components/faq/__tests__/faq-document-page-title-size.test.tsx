import { render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { HelpCenterTitleSizeProvider } from '../../../contexts/help-center-title-size-context';
import type { Faq } from '../../../types/faq';
import { FaqDocumentPage } from '../faq-document-page';

const FAQS: Faq[] = [];

/** Nothing here needs an answer: a FAQ read that never settles keeps the page on its header. */
beforeEach(() => {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => new Promise<Response>(() => {})),
  );
});

afterEach(() => {
  vi.unstubAllGlobals();
});

const page = () => (
  <FaqDocumentPage title="Questions" initialFaqs={FAQS} ask={false} shell={false} backButton={false} />
);

describe("FaqDocumentPage title size (the host's HelpCenterTitleSizeProvider)", () => {
  it("draws the hub's text-h1 header where the host mounts no provider", () => {
    render(page());
    const title = screen.getByRole('heading', { level: 1, name: 'Questions.' });
    expect(title).toHaveClass('text-h1');
    expect(title).not.toHaveClass('text-h2');
  });

  it('draws text-h2 under <HelpCenterTitleSizeProvider size="h2">', () => {
    render(<HelpCenterTitleSizeProvider size="h2">{page()}</HelpCenterTitleSizeProvider>);
    const title = screen.getByRole('heading', { level: 1, name: 'Questions.' });
    expect(title).toHaveClass('text-h2');
    expect(title).not.toHaveClass('text-h1');
  });
});
