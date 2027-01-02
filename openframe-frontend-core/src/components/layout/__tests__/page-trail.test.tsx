import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { LoadingScope } from '../../ui/loading-scope';
import { PageLayout } from '../page-layout';
import { PageTrail } from '../page-trail';

const HOME = { label: 'Home', href: '/' };
const BLOG = { label: 'Blog', href: '/blog' };
const trail = () => screen.queryByRole('navigation', { name: 'breadcrumb' });

describe('where a page sits', () => {
  it('a page title draws its levels and its own name above it', () => {
    render(
      <PageLayout title="Patch day" breadcrumbs={[HOME, BLOG]}>
        page
      </PageLayout>,
    );
    const links = within(trail() as HTMLElement).getAllByRole('link');
    expect(links.map(link => link.textContent)).toEqual(['Home', 'Blog', 'Patch day']);
    expect(links.map(link => link.getAttribute('href'))).toEqual(['/', '/blog', null]);
    // The trail comes first, for a reader who goes through the page in order.
    const title = screen.getByRole('heading', { level: 1 });
    expect(trail()?.compareDocumentPosition(title)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
  });

  it('a page with nothing above it draws no trail', () => {
    render(
      <PageLayout title="Products" breadcrumbs={[]}>
        page
      </PageLayout>,
    );
    expect(trail()).toBeNull();
    render(<PageTrail parents={[]} current="Products" />);
    expect(trail()).toBeNull();
    render(<PageLayout title="Products">page</PageLayout>);
    expect(trail()).toBeNull();
  });

  it('a page right under the home page draws no trail, a page one level down draws Home too', () => {
    const { unmount } = render(
      <>
        <PageLayout title="Pricing" breadcrumbs={[HOME]}>
          page
        </PageLayout>
        <PageTrail parents={[HOME]} current="Contact" />
      </>,
    );
    expect(trail()).toBeNull();
    unmount();
    render(<PageTrail parents={[HOME, BLOG]} current="Patch day" />);
    expect(trail()).toHaveTextContent('Home/Blog/Patch day');
  });

  it('while the page loads, the levels it knows are words and links; only the name still read is a bar', () => {
    render(
      <LoadingScope>
        <PageLayout title="" breadcrumbs={[HOME, BLOG, { label: '', href: '/blog?tag=1' }]}>
          page
        </PageLayout>
      </LoadingScope>,
    );
    // A loading page is hidden from assistive technology.
    const links = screen.getAllByRole('link', { hidden: true }).filter(link => link.hasAttribute('href'));
    expect(links.map(link => [link.textContent, link.getAttribute('href')])).toEqual([
      ['Home', '/'],
      ['Blog', '/blog'],
    ]);
  });
});
