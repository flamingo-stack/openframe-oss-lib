import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { CoverImageTile } from '../blog-image-placeholder';

const cover = () => new URL(screen.getByRole('img').getAttribute('src') ?? '', 'https://hub.example');

describe('CoverImageTile', () => {
  it("draws the site's own cover when the record is nobody else's", () => {
    render(<CoverImageTile title="A headline" />);
    expect(cover().pathname).toBe('/images/cover.png');
    expect(Object.fromEntries(cover().searchParams)).toEqual({ title: 'A headline' });
  });

  it("draws the cover of the website it names, by that website's name and host", () => {
    render(<CoverImageTile title="A headline" siteName="An Outlet" domain="news.example.com" />);
    expect(Object.fromEntries(cover().searchParams)).toEqual({
      title: 'A headline',
      site: 'An Outlet',
      domain: 'news.example.com',
    });
  });

  it('leaves out a website that is not known', () => {
    render(<CoverImageTile title="A headline" siteName="An Outlet" domain={null} />);
    expect(Object.fromEntries(cover().searchParams)).toEqual({ title: 'A headline', site: 'An Outlet' });
  });
});
