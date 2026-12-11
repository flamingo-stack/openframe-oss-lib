import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { HelpCenterTitleSizeProvider } from '../../../../contexts/help-center-title-size-context';
import { DevSectionPage } from '../dev-section-page';

const page = () => (
  <DevSectionPage sectionKey="roadmap" title="Roadmap" shell={false} backButton={false}>
    <p>rows</p>
  </DevSectionPage>
);

describe("DevSectionPage title size (the host's HelpCenterTitleSizeProvider)", () => {
  it("draws the hub's text-h1 header where the host mounts no provider", () => {
    render(page());
    const title = screen.getByRole('heading', { level: 1, name: 'Roadmap' });
    expect(title).toHaveClass('text-h1');
    expect(title).not.toHaveClass('text-h2');
  });

  it('draws text-h2 under <HelpCenterTitleSizeProvider size="h2">', () => {
    render(<HelpCenterTitleSizeProvider size="h2">{page()}</HelpCenterTitleSizeProvider>);
    const title = screen.getByRole('heading', { level: 1, name: 'Roadmap' });
    expect(title).toHaveClass('text-h2');
    expect(title).not.toHaveClass('text-h1');
  });
});
