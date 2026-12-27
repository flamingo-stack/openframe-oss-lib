/** An author's page: the name is its title, under a breadcrumb; one line says who they are; their links are named. */

import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { AuthorProfile } from '../../../types/entity-author';
import { AuthorDetailView } from '../author-detail-view';

const AUTHOR: AuthorProfile = {
  id: 'a1',
  slug: 'ada-author',
  fullName: 'Ada Author',
  avatarUrl: null,
  about: '<p>Builds tools for IT teams.</p>',
  jobTitle: 'Engineer',
  company: 'Example',
  knowsAbout: ['Patch management'],
  socialLinks: [{ platform: 'linkedin', url: 'https://www.linkedin.com/in/ada' }],
};
const PARENTS = [
  { label: 'Home', href: '/' },
  { label: 'Authors', href: '/authors' },
];

describe('AuthorDetailView', () => {
  it("has the name as the page's one title, under Home and Authors", () => {
    render(<AuthorDetailView author={AUTHOR} parents={PARENTS} />);
    expect(screen.getAllByRole('heading', { level: 1 }).map(h => h.textContent)).toEqual(['Ada Author.']);
    expect(screen.getByRole('link', { name: 'Authors' })).toHaveAttribute('href', '/authors');
  });

  it('shows the name alone in the trail when the host states no levels above it', () => {
    render(<AuthorDetailView author={AUTHOR} />);
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Ada Author.');
    expect(screen.queryByRole('link', { name: 'Authors' })).not.toBeInTheDocument();
    expect(screen.getByRole('navigation')).toHaveTextContent('Ada Author');
  });

  it('says role, company and bio in one line, and no longer lists topics', () => {
    render(<AuthorDetailView author={AUTHOR} parents={PARENTS} />);
    expect(screen.getByText('Engineer @ Example. Builds tools for IT teams.')).toBeInTheDocument();
    expect(screen.queryByText('Patch management')).not.toBeInTheDocument();
  });

  it('leaves out what a person has not filled in', () => {
    render(<AuthorDetailView author={{ ...AUTHOR, jobTitle: null, company: null }} parents={PARENTS} />);
    expect(screen.getByText('Builds tools for IT teams.')).toBeInTheDocument();
  });

  it('names each link by whose it is', () => {
    render(<AuthorDetailView author={AUTHOR} parents={PARENTS} />);
    expect(screen.getByRole('link', { name: "Ada Author's linkedin" })).toHaveAttribute(
      'href',
      'https://www.linkedin.com/in/ada',
    );
  });
});
