/**
 * LinkSharePreview: a link drawn as each network draws it, from the page's own tags.
 */
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { LinkSharePreview, LinkSharePreviews, linkShareDomain } from '../link-share-preview';

const CARD = {
  title: 'Microsoft IIS flaw used in attacks, update now',
  description: 'A flaw lets attackers pull secret keys from Windows web servers.',
  imageUrl: 'https://www.opensec.ai/api/og-placeholder?title=x',
  siteName: 'OpenSec',
  siteIcon: '/assets/opensec/favicon-32x32.png',
  url: 'https://www.opensec.ai/stories/iis2bleed',
};

describe('LinkSharePreview', () => {
  it('prints the domain without www', () => {
    expect(linkShareDomain(CARD.url)).toBe('opensec.ai');
    expect(linkShareDomain('not a url')).toBe('not a url');
  });

  it('Slack shows the title, the description and the site name', () => {
    render(<LinkSharePreview network="slack" {...CARD} />);
    expect(screen.getByText(CARD.title)).toBeTruthy();
    expect(screen.getByText(CARD.description)).toBeTruthy();
    expect(screen.getByText('OpenSec')).toBeTruthy();
  });

  it('LinkedIn shows the title and the domain, never the description', () => {
    render(<LinkSharePreview network="linkedin" {...CARD} />);
    expect(screen.getByText('opensec.ai')).toBeTruthy();
    expect(screen.queryByText(CARD.description)).toBeNull();
  });

  it('X writes the title over the picture and "From" the domain under it', () => {
    render(<LinkSharePreview network="x" {...CARD} />);
    expect(screen.getByText(CARD.title)).toBeTruthy();
    expect(screen.getByText('From opensec.ai')).toBeTruthy();
    expect(screen.queryByText(CARD.description)).toBeNull();
  });

  it('every network uses the page picture as it is', () => {
    render(<LinkSharePreviews {...CARD} />);
    const pictures = screen.getAllByRole('img', { name: CARD.title });
    expect(pictures).toHaveLength(3);
    for (const picture of pictures) expect(picture.getAttribute('src')).toBe(CARD.imageUrl);
    expect(screen.getByText('Slack')).toBeTruthy();
    expect(screen.getByText('LinkedIn')).toBeTruthy();
    expect(screen.getByText('X')).toBeTruthy();
  });

  it('draws no text while loading', () => {
    render(<LinkSharePreviews {...CARD} loading />);
    expect(screen.queryByText(CARD.title)).toBeNull();
  });
});
