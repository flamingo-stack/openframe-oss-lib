import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { getPlatformUrl } from '../../../platform-domains';
import { SiteHeader } from '../../navigation/site-header';
import { defaultRenderSiteNavLink } from '../../navigation/site-nav-link';
import { ByFlamingo } from '../by-flamingo';

const nav = {
  brand: { name: 'OpenSec', tagline: '', social: {} },
  menus: [],
  footerColumns: [],
  legal: { company: 'Flamingo', links: [] },
} as unknown as React.ComponentProps<typeof SiteHeader>['nav'];

describe('ByFlamingo', () => {
  it("leads to Flamingo's site where the host gives its link", () => {
    render(<ByFlamingo renderLink={defaultRenderSiteNavLink} />);
    expect(screen.getByRole('link', { name: 'flamingo' })).toHaveAttribute('href', getPlatformUrl('flamingo'));
  });

  it('is no link without one: the sign-in screens are the phone apps’ too', () => {
    const { container } = render(<ByFlamingo lead="Powered by" size="footer" />);
    expect(container).toHaveTextContent('Powered byflamingo');
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it("keeps its own link in a header's logo, beside the logo's, never inside it", () => {
    render(
      <SiteHeader nav={nav} pathname="/" logoHref="/" logo={<ByFlamingo renderLink={defaultRenderSiteNavLink} />} />,
    );
    const home = screen.getByRole('link', { name: 'OpenSec' });
    const flamingo = screen.getByRole('link', { name: 'flamingo' });
    expect(home).toHaveAttribute('href', '/');
    expect(home).not.toContainElement(flamingo);
  });
});
