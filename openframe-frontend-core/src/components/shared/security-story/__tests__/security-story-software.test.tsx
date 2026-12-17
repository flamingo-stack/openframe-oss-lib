import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { StorySoftware } from '../security-story-software';
import { STORY } from './fixtures';

describe('StorySoftware', () => {
  it('names each product and its open-source alternatives, and nothing about a margin report', () => {
    render(<StorySoftware software={STORY.software} />);
    expect(screen.getByRole('heading', { name: 'SharePoint Server' })).toBeInTheDocument();
    expect(screen.getByText(/Open-source alternative/)).toBeInTheDocument();
    expect(screen.getByText('Nextcloud')).toBeInTheDocument();
    expect(screen.queryByText(/margin report/i)).not.toBeInTheDocument();
  });

  it('says when no open-source alternative is listed', () => {
    render(<StorySoftware software={[{ ...STORY.software[0], alternatives: [] }]} />);
    expect(screen.getByText('No open-source alternative is listed yet.')).toBeInTheDocument();
  });
});
