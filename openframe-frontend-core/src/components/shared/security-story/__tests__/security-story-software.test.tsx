import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { StorySoftware } from '../security-story-software';
import { STORY } from './fixtures';

describe('StorySoftware', () => {
  it('names each product, and nothing else', () => {
    const { container } = render(<StorySoftware software={STORY.software} />);
    expect(screen.getByRole('heading', { name: 'SharePoint Server' })).toBeInTheDocument();
    expect(container).toHaveTextContent(/^SharePoint Server$/);
  });
});
