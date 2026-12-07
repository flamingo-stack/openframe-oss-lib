import { render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { HelpCenterTitleSizeProvider } from '../../../../contexts/help-center-title-size-context';
import { LegalDocumentPage } from '../legal-document-page';

/** The heading is the host's title, drawn while the document is read: a read that never settles is enough. */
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
  <LegalDocumentPage
    docType="security"
    title="Security Policy"
    apiEndpoint="/legal/security"
    shell={false}
    backButton={false}
  />
);

describe("LegalDocumentPage title size (the host's HelpCenterTitleSizeProvider)", () => {
  it("draws the hub's text-h1 header where the host mounts no provider", () => {
    render(page());
    const title = screen.getByRole('heading', { level: 1, name: 'Security Policy' });
    expect(title).toHaveClass('text-h1');
    expect(title).not.toHaveClass('text-h2');
  });

  it('draws text-h2 under <HelpCenterTitleSizeProvider size="h2">', () => {
    render(<HelpCenterTitleSizeProvider size="h2">{page()}</HelpCenterTitleSizeProvider>);
    const title = screen.getByRole('heading', { level: 1, name: 'Security Policy' });
    expect(title).toHaveClass('text-h2');
    expect(title).not.toHaveClass('text-h1');
  });
});
