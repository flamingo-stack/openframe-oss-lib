import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { SecurityStoryEvidenceCard } from '../security-story-evidence-card';
import { STORY } from './fixtures';

const [item] = STORY.evidence;

describe('SecurityStoryEvidenceCard', () => {
  it('links to its story in one cut line, whole in its tooltip', () => {
    const title = 'A very long story title that no card of three hundred and twenty pixels could ever hold on one line';
    render(
      <SecurityStoryEvidenceCard item={item} story={{ title, slug: 'a', url: 'https://site-a.test/stories/a' }} />,
    );
    expect(screen.getByTitle(title)).toHaveClass('truncate');
    expect(screen.getByRole('link', { name: title })).toHaveAttribute('href', expect.stringContaining('/stories/a'));
    expect(screen.queryByText(/^Source/)).toBeNull();
  });

  it("shows its number among the sources on the story's own page", () => {
    render(<SecurityStoryEvidenceCard item={item} />);
    expect(screen.getByText('Source 1')).toBeInTheDocument();
  });
});
