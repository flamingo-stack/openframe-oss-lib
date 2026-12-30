import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, onTestFinished, vi } from 'vitest';

import { MobileNavSheet } from '../components/navigation/mobile-nav-sheet';
import { MOBILE_NAV_SHEET_ID } from '../components/navigation/mobile-nav-sheet-id';
import { SiteFooter } from '../components/navigation/site-footer';
import { SiteHeader } from '../components/navigation/site-header';
import { adminNav, simpleNav, siteNav } from '../stories/site-nav-fixtures';
import type { CaseStudy, CaseStudyCardData } from '../types/case-study';

/**
 * What only a render can show: the header's panels are in the DOM while closed
 * (crawlers read them), the data picks the panel's shape, and the three
 * components draw the same model.
 */
describe('SiteHeader', () => {
  const renderHeader = (pathname = '/case-studies') =>
    render(<SiteHeader nav={siteNav} pathname={pathname} logo={<span>Logo</span>} logoHref="/" />);

  it('puts "Skip to content" first and targets the main content id', () => {
    renderHeader();
    const first = screen.getAllByRole('link', { hidden: true })[0];
    expect(first).toHaveTextContent('Skip to content');
    expect(first).toHaveAttribute('href', '#main-content');
  });

  it('keeps every menu link in the DOM while its panel is closed and inert', () => {
    renderHeader();
    const link = screen.getByRole('link', { name: /Remote access/, hidden: true });
    expect(link).toHaveAttribute('href', '/openframe#remote-access');
    expect(screen.getByRole('button', { name: 'Product' })).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByRole('menu', { hidden: true })).toBeNull();
    expect(screen.queryByRole('menuitem', { hidden: true })).toBeNull();
  });

  it('opens a menu from its button and wires aria-controls to the panel', () => {
    renderHeader();
    const trigger = screen.getByRole('button', { name: 'Product' });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    fireEvent.click(trigger);
    expect(trigger).toHaveAttribute('aria-expanded', 'true');
    expect(trigger.getAttribute('aria-controls')).toBeTruthy();
    expect(screen.getByText('Built on MeshCentral')).toBeInTheDocument();
  });

  it('marks the active section, on a menu button and on a plain link', () => {
    renderHeader('/case-studies/utah');
    expect(screen.getByRole('button', { name: 'Customers' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('button', { name: 'Product' })).not.toHaveAttribute('aria-current');
  });

  it('fills the {count} token and renders the lib CTA, Sign in and feature cards', async () => {
    renderHeader('/pricing');
    expect(screen.getByRole('link', { name: 'Pricing' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: /All 21 customer stories/, hidden: true })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Start free trial' })).toHaveAttribute('href', '/signup');
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/sign-in');
    // The feature cards' component loads after the page (NavPanel), so they arrive a moment after the first draw.
    expect(await screen.findAllByText('Read the story', {}, { timeout: 5000 })).toHaveLength(2);
  });

  it('renders the cta slot for a named CTA, live counters, and nothing extra for an admin bar', () => {
    const { unmount } = render(
      <SiteHeader
        nav={simpleNav}
        pathname="/events"
        logo={<span>Logo</span>}
        cta={<button type="button">Join the waitlist</button>}
        badges={{ messages: 3, requests: 12 }}
      />,
    );
    expect(screen.getByRole('button', { name: 'Join the waitlist' })).toBeInTheDocument();
    expect(screen.getByText('3')).toBeInTheDocument();
    expect(screen.getByText('9+')).toBeInTheDocument();
    unmount();

    render(<SiteHeader nav={adminNav} pathname="/admin" logo={<span>Logo</span>} />);
    expect(screen.queryByRole('navigation')).toBeNull();
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('draws the cta a host passes on a site that states none, as the mobile sheet does', () => {
    render(
      <SiteHeader
        nav={{ ...siteNav, primaryCta: 'none' }}
        pathname="/"
        logo={<span>Logo</span>}
        cta={<button type="button">Sign up free</button>}
      />,
    );
    expect(screen.getByRole('button', { name: 'Sign up free' })).toBeInTheDocument();
  });

  it('shows the Mingo launcher before the host cells and the burger only when asked', () => {
    const onToggleMenu = vi.fn();
    const onOpen = vi.fn();
    window.addEventListener('ask-ai:open', onOpen);
    const { unmount } = render(
      <SiteHeader
        nav={siteNav}
        pathname="/"
        logo={<span>Logo</span>}
        sideActions={<button type="button">Tickets</button>}
        mingo={{ source: 'flamingo', label: 'Mingo' }}
        mobile={{ isOpen: true, onToggle: onToggleMenu }}
      />,
    );
    // The launcher sits in the right cluster, before the host's trailing cells and the menu button,
    // and dispatches the open event itself.
    const buttons = screen.getAllByRole('button');
    const launcher = screen.getByRole('button', { name: 'Mingo' });
    expect(buttons[buttons.length - 1]).toBe(screen.getByRole('button', { name: 'Close menu' }));
    expect(buttons[buttons.length - 2]).toHaveTextContent('Tickets');
    expect(buttons[buttons.length - 3]).toBe(launcher);
    fireEvent.click(launcher);
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect((onOpen.mock.calls[0][0] as CustomEvent).detail).toEqual({ source: 'flamingo' });
    window.removeEventListener('ask-ai:open', onOpen);

    const burger = screen.getByRole('button', { name: 'Close menu' });
    expect(burger).toHaveAttribute('aria-controls', MOBILE_NAV_SHEET_ID);
    fireEvent.click(burger);
    expect(onToggleMenu).toHaveBeenCalledTimes(1);
    unmount();

    render(<SiteHeader nav={siteNav} pathname="/" logo={<span>Logo</span>} />);
    expect(screen.queryByRole('button', { name: 'Mingo AI' })).toBeNull();
    expect(screen.queryByRole('button', { name: /menu/ })).toBeNull();
  });

  it('keeps the menu button last in the bar, after the actions and the trailing cells', () => {
    render(
      <SiteHeader
        nav={{ ...siteNav, menus: [] }}
        pathname="/"
        logo={<span>Logo</span>}
        leading={<button type="button">Admin</button>}
        actions={<button type="button">Sign up free</button>}
        sideActions={<button type="button">Tickets</button>}
        mobile={{ isOpen: false, onToggle: vi.fn() }}
      />,
    );
    const names = screen.getAllByRole('button').map(button => button.getAttribute('aria-label') ?? button.textContent);
    expect(names).toEqual(['Admin', 'Sign up free', 'Tickets', 'Open menu']);
    expect(screen.getByRole('button', { name: 'Open menu' })).not.toHaveAttribute('aria-controls');
  });
});

describe('MobileNavSheet', () => {
  const renderSheet = (overrides: Partial<Parameters<typeof MobileNavSheet>[0]> = {}) => {
    const onClose = vi.fn();
    render(<MobileNavSheet nav={siteNav} isOpen onClose={onClose} logo={<span>Logo</span>} {...overrides} />);
    return onClose;
  };

  it('renders nothing while closed', () => {
    renderSheet({ isOpen: false });
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('is a modal dialog with every link in view, in named groups after the plain links', () => {
    renderSheet();
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveAttribute('aria-modal', 'true');
    expect(dialog).toHaveAttribute('id', MOBILE_NAV_SHEET_ID);
    // Nothing folds: the close button is the only button.
    expect(screen.getAllByRole('button')).toHaveLength(1);
    // A column's own title names its group; side links with no title take their menu's label.
    expect(screen.getAllByRole('group').map(group => within(group).getByRole('heading').textContent)).toEqual([
      'Meet the AI',
      'What you can do',
      'Product',
      'Stories from teams like yours',
      'Learn',
      'Company',
    ]);
    expect(
      within(screen.getByRole('group', { name: 'Meet the AI' })).getByRole('link', { name: /Mingo/ }),
    ).toBeVisible();
    // Pricing is a menu that is a link itself: over the groups, in none of them.
    const links = within(screen.getByRole('navigation', { name: 'Main' })).getAllByRole('link');
    expect(links[0]).toHaveTextContent('Pricing');
  });

  it('shows the main button a host gives a site that states none', () => {
    renderSheet({ nav: { ...siteNav, primaryCta: 'none' }, cta: <button type="button">Sign up free</button> });
    expect(screen.getByRole('button', { name: 'Sign up free' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Start free trial' })).toBeNull();
  });

  it('closes on a choice', () => {
    const onClose = renderSheet();
    fireEvent.click(screen.getByRole('link', { name: /All 21 customer stories/ }));
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('pins the CTA and Sign in, and closes on Escape and on the close button', () => {
    const onClose = renderSheet();
    expect(screen.getByRole('link', { name: 'Start free trial' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
    fireEvent.click(screen.getByRole('button', { name: 'Close menu' }));
    expect(onClose).toHaveBeenCalledTimes(2);
  });

  it('shows the ask field only with the slot, worded by the host; it opens the chat and closes the sheet', () => {
    const onOpen = vi.fn();
    window.addEventListener('ask-ai:open', onOpen);
    const onClose = renderSheet({ askAI: { source: 'flamingo', label: 'Ask about pricing' } });
    fireEvent.click(screen.getByRole('button', { name: 'Ask about pricing' }));
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect((onOpen.mock.calls[0][0] as CustomEvent).detail).toEqual({ source: 'flamingo' });
    expect(onClose).toHaveBeenCalledTimes(1);
    window.removeEventListener('ask-ai:open', onOpen);
  });

  describe('signed in', () => {
    const onSignOut = vi.fn();
    const account = {
      name: 'Ada Lovelace',
      email: 'ada@example.com',
      items: [
        { id: 'profile', label: 'Profile', href: '/profile' },
        { id: 'faq', label: 'Questions', href: '/faqs' },
        { type: 'divider' as const, id: 'end' },
        { id: 'sign-out', label: 'Sign out', onSelect: onSignOut },
      ],
    };

    it('lists the account last, and a link it holds only once', () => {
      renderSheet({ account });
      const groups = screen.getAllByRole('group');
      const group = screen.getByRole('group', { name: 'Account' });
      expect(groups[groups.length - 1]).toBe(group);
      expect(group).toHaveTextContent('ada@example.com');
      expect(within(group).getByRole('link', { name: 'Profile' })).toHaveAttribute('href', '/profile');
      expect(screen.getAllByRole('link').filter(link => link.getAttribute('href') === '/faqs')).toHaveLength(1);
      expect(within(group).getByRole('link', { name: 'Questions' })).toBeInTheDocument();
    });

    it("keeps the person's row while who it is is being read, with the places ready to use", () => {
      renderSheet({ account: { items: account.items, loading: true } });
      const group = screen.getByRole('group', { name: 'Account' });
      expect(group).toContainHTML('aria-busy="true"');
      expect(group).not.toHaveTextContent('ada@example.com');
      expect(within(group).getByRole('link', { name: 'Profile' })).toHaveAttribute('href', '/profile');
    });

    it('lists the places without a person when the host could not read who it is', () => {
      renderSheet({ account: { items: account.items } });
      const group = screen.getByRole('group', { name: 'Account' });
      expect(within(group).getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
      expect(group).not.toHaveTextContent('?');
    });

    it('honours what an entry says of itself: disabled, a count, danger', () => {
      renderSheet({
        account: {
          ...account,
          items: [
            { id: 'billing', label: 'Billing', href: '/billing', disabled: true },
            { id: 'support', label: 'Support', href: '/support', icon: <svg />, count: 3 },
            { id: 'leave', label: 'Leave', onSelect: onSignOut, tone: 'danger' },
          ],
        },
      });
      const group = within(screen.getByRole('group', { name: 'Account' }));
      expect(group.queryByRole('link', { name: 'Billing' })).toBeNull();
      expect(group.getByRole('button', { name: 'Billing' })).toBeDisabled();
      expect(group.getByRole('link', { name: 'Support, 3 unread' })).toBeInTheDocument();
      expect(group.getByRole('button', { name: 'Leave' })).toHaveClass('text-ods-error');
    });

    it('runs Sign out and closes', () => {
      const onClose = renderSheet({ account });
      fireEvent.click(screen.getByRole('button', { name: 'Sign out' }));
      expect(onSignOut).toHaveBeenCalledTimes(1);
      expect(onClose).toHaveBeenCalledTimes(1);
    });

    it('opens with the focus on the account when it was opened from the avatar', async () => {
      const scrollIntoView = vi.fn();
      // jsdom has none; taken back so no later test finds one.
      const original = Element.prototype.scrollIntoView;
      onTestFinished(() => {
        Element.prototype.scrollIntoView = original;
      });
      Element.prototype.scrollIntoView = scrollIntoView;
      renderSheet({ account: { ...account, focusOnOpen: true } });
      await waitFor(() => expect(screen.getByRole('group', { name: 'Account' })).toHaveFocus());
      expect(scrollIntoView).toHaveBeenCalled();
    });
  });
});

describe('SiteFooter', () => {
  it('draws the band, the columns in a Footer nav and a generated legal line', () => {
    render(<SiteFooter nav={siteNav} logo={<span>Logo</span>} year={2031} brandExtra={<p>Made with love</p>} />);
    expect(screen.getByRole('heading', { name: 'AI handles IT. You run the business.' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Book a demo' })).toHaveAttribute('href', '/schedule-a-call');
    const footerNav = screen.getByRole('navigation', { name: 'Footer' });
    expect(within(footerNav).getByRole('link', { name: 'Knowledge base', hidden: true })).toBeInTheDocument();
    expect(screen.getByText('© 2031 Flamingo AI, Inc.')).toBeInTheDocument();
    expect(screen.getByText('Apache-licensed core · Data hosted in the US')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'GitHub' })).toHaveAttribute('href', 'https://github.com/flamingo-stack');
    expect(screen.getByText('Made with love')).toBeInTheDocument();
    expect(screen.queryByText('System status')).toBeNull();
  });

  it('uses the current year by default and omits the band without one', () => {
    render(<SiteFooter nav={simpleNav} logo={<span>Logo</span>} />);
    expect(screen.getByText(`© ${new Date().getFullYear()} Miami Cyber Gang`)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 2 })).toBeNull();
  });

  it("names the site's feeds on a line of their own, apart from the social icons", () => {
    const feeds = [
      { id: 'feed:stories', label: 'All stories', href: '/stories/rss.xml', iconName: 'rss' },
      { id: 'feed:news', label: 'Newest only', href: '/news/rss.xml', iconName: 'rss' },
    ];
    const nav = { ...siteNav, brand: { ...siteNav.brand, feeds } };
    const { rerender } = render(<SiteFooter nav={nav} logo={<span>Logo</span>} />);
    const line = screen.getByRole('list', { name: 'RSS feeds' });
    expect(
      within(line)
        .getAllByRole('link')
        .map(link => [link.textContent, link.getAttribute('href')]),
    ).toEqual([
      ['All stories', '/stories/rss.xml'],
      ['Newest only', '/news/rss.xml'],
    ]);
    expect(within(line).queryByRole('link', { name: 'GitHub' })).toBeNull();

    // A page with nothing left to sell shows neither.
    rerender(<SiteFooter nav={nav} logo={<span>Logo</span>} social={false} />);
    expect(screen.queryByRole('list', { name: 'RSS feeds' })).toBeNull();
    expect(screen.queryByRole('link', { name: 'GitHub' })).toBeNull();
  });

  it('folds more than two columns into accordions that keep their links in the DOM', () => {
    render(<SiteFooter nav={siteNav} logo={<span>Logo</span>} />);
    const toggle = screen.getByRole('button', { name: 'Resources', hidden: true });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('link', { name: 'FAQs', hidden: true })).toHaveAttribute('href', '/faqs');
    fireEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
  });
});

describe('CaseStudyCard input', () => {
  it('still accepts a full case study row: the prop widened to the fields the card reads', () => {
    // Compile-time proof for consumers that pass whole rows: if `CaseStudyCardData`
    // ever asks for something a `CaseStudy` lacks, this file stops type-checking.
    const cardInput = (study: CaseStudyCardData) => study.id;
    const row = { id: 7 } as CaseStudy;
    expect(cardInput(row)).toBe(7);
  });
});
