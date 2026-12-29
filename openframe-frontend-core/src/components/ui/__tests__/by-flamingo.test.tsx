import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { SiteNavLinkProvider } from '../../../contexts/site-nav-link-context';
import { getPlatformUrl } from '../../../platform-domains';
import { SiteHeader } from '../../navigation/site-header';
import { ByFlamingo } from '../by-flamingo';

const nav = {
  brand: { name: 'OpenSec', tagline: '', social: {} },
  menus: [],
  footerColumns: [],
  legal: { company: 'Flamingo', links: [] },
} as unknown as React.ComponentProps<typeof SiteHeader>['nav'];

describe('ByFlamingo', () => {
  it("leads to Flamingo's site when linked", () => {
    render(<ByFlamingo linked />);
    expect(screen.getByRole('link', { name: 'flamingo' })).toHaveAttribute('href', getPlatformUrl('flamingo'));
  });

  it("goes through the host's own navigation link, told which platform it leads to", () => {
    render(
      <SiteNavLinkProvider
        value={({ link, children }) => <button type="button">{[link.targetPlatform, children]}</button>}
      >
        <ByFlamingo linked />
      </SiteNavLinkProvider>,
    );
    expect(screen.getByRole('button')).toHaveTextContent('flamingoflamingo');
  });

  it('is no link otherwise: the sign-in screens are the phone apps’ too', () => {
    const { container } = render(<ByFlamingo lead="Powered by" size="footer" />);
    expect(container).toHaveTextContent('Powered byflamingo');
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it("keeps its own link in a header's logo, beside the logo's, never inside it", () => {
    render(<SiteHeader nav={nav} pathname="/" logoHref="/" logo={<ByFlamingo linked />} />);
    const home = screen.getByRole('link', { name: 'OpenSec' });
    const flamingo = screen.getByRole('link', { name: 'flamingo' });
    expect(home).toHaveAttribute('href', '/');
    expect(home).not.toContainElement(flamingo);
  });
});
