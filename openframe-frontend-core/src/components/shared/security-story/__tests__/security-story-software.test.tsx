import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { StorySoftware } from '../security-story-software';
import { STORY } from './fixtures';

/** One product with one open-source alternative (the fixture's). */
const SOFTWARE = STORY.software;

describe('StorySoftware', () => {
  it('points to the margin report, and links it, when the host names one', () => {
    render(<StorySoftware software={SOFTWARE} marginReportHref="https://directory.test/margin-increase/your-stack" />);
    expect(screen.getByText(/the margin report shows what switching would save/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the margin report' })).toHaveAttribute(
      'href',
      'https://directory.test/margin-increase/your-stack',
    );
  });

  it('says nothing of a margin report when the host names none', () => {
    render(<StorySoftware software={SOFTWARE} />);
    expect(screen.getByText(/Open-source alternative/)).toBeInTheDocument();
    expect(screen.queryByText(/margin report/)).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Open the margin report' })).not.toBeInTheDocument();
  });
});
