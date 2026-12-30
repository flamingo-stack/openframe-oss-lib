'use client';

import type React from 'react';
import { useEffect, useRef, useState } from 'react';
import Link from '../../embed-shims/next-link';
import { useActiveSection } from '../../hooks/ui/use-active-section';
import { useNavMenus } from '../../hooks/ui/use-nav-menus';
import type { NavMenu, SiteNav } from '../../types/navigation';
import { cn } from '../../utils/cn';
import { EntityIcon } from '../icon-display';
import { Chevron02DownIcon } from '../icons-v2-generated/arrows/chevron-02-down-icon';
import { Button } from '../ui/button';
import { Span } from '../ui/typography';
import { MingoAiButton } from './mingo-ai-button';
import { isMegaMenu, NavPanel, type NavPanelMotion } from './nav-panel';
import { SiteMenuButton } from './site-menu-button';
import { defaultRenderSiteNavLink, NAV_FOCUS_CLASS, type SiteNavLinkRenderer } from './site-nav-link';
import { TopNavigation } from './top-navigation';

export interface SiteHeaderProps {
  nav: SiteNav;
  /** The host router's pathname: marks the active section and closes menus on navigation. */
  pathname: string;
  logo: React.ReactNode;
  /** Omitted: the logo is not a link. */
  logoHref?: string;
  /** The host's link (Next `Link`, unified navigation). Default: `<a>`. */
  renderLink?: SiteNavLinkRenderer;
  /** Leading cells (admin sidebar toggle). Each cell owns its divider. */
  leading?: React.ReactNode;
  /** Host actions at the right (the account menu, custom buttons). Shown at every width. */
  actions?: React.ReactNode;
  /** The primary CTA node, when `nav.primaryCta` does not state it itself. */
  cta?: React.ReactNode;
  /** Trailing cells (ticket alerts). Each cell owns its divider. */
  sideActions?: React.ReactNode;
  /**
   * The Mingo AI launcher, first in the right cluster (before Sign in).
   * Omitted: no launcher. `icon` and `label` are the server-configured
   * assistant identity (the same ones the chat panel shows); `source` scopes
   * the `ask-ai:open` event the launcher dispatches.
   */
  mingo?: { source?: string; icon?: React.ReactNode; label?: string; shortcutHint?: boolean };
  /** The button that opens the mobile sheet, last in the bar below `lg`. Omitted: no button. */
  mobile?: { isOpen: boolean; onToggle: () => void };
  /** Values for `NavLink.badgeKey`. */
  badges?: Record<string, number>;
  /** Rendered under a menu with `showSocial`. */
  social?: React.ReactNode;
  autoHide?: boolean;
  /** Opaque ODS background class. */
  backgroundClassName?: string;
  className?: string;
  style?: React.CSSProperties;
  /** The id the "Skip to content" link targets. Default `main-content`. */
  skipToContentId?: string;
}

// A top-level item (prototype `.nv-l`): 40px tall, quiet until hovered, open
// or current. Its 8px sides and the row's 8px gap put 24px between two labels.
const TOP_ITEM_CLASS =
  'relative inline-flex h-10 items-center gap-[var(--spacing-system-xxs)] whitespace-nowrap rounded-md px-[var(--spacing-system-xsf)] text-ods-text-secondary transition-colors text-h6 hover:bg-ods-bg-hover hover:text-ods-text-primary';
// The current section: a 2px accent underline and an accent wash.
const TOP_ITEM_CURRENT_CLASS =
  'rounded-b-none bg-gradient-to-b from-transparent to-ods-accent/10 text-ods-text-primary after:absolute after:inset-x-0 after:bottom-0 after:h-0.5 after:bg-ods-accent';

/** A top-level item's optional glyph (`NavMenu.iconName`), before its label. */
const menuIcon = (menu: NavMenu) =>
  menu.iconName ? <EntityIcon icon={{ name: menu.iconName }} size={20} className="size-5 shrink-0" /> : null;

/**
 * The site header of every platform, drawn from one `SiteNav`: logo, the
 * menus left-aligned after it, then the Mingo AI launcher, Sign in, the host's
 * actions, the primary CTA (the only button), the trailing cells and, below
 * `lg`, the menu button. A platform differs only in the data and the slots it passes.
 *
 * Below `lg` the menus and Sign in leave the bar (they live in
 * `MobileNavSheet`); the host's actions, the CTA and the launcher stay.
 */
export function SiteHeader({
  nav,
  pathname,
  logo,
  logoHref,
  renderLink = defaultRenderSiteNavLink,
  leading,
  actions,
  cta,
  sideActions,
  mingo,
  mobile,
  badges,
  social,
  autoHide = false,
  backgroundClassName,
  className,
  style,
  skipToContentId = 'main-content',
}: SiteHeaderProps) {
  const [show, setShow] = useState(true);
  // Not state: nothing renders the previous offset, and as `useState` it
  // re-rendered the whole header on every scroll event just to store a number.
  const lastScrollY = useRef(0);

  const activeId = useActiveSection(nav.menus, pathname);
  const { openId, close, getTriggerProps, getPanelProps } = useNavMenus({ pathname });

  // The menu that was open before this one, kept during render (no effect, no
  // late frame): it tells an opening mega menu which side its content comes from.
  const [trail, setTrail] = useState<{ id: string | null; from: string | null }>({ id: null, from: null });
  if (trail.id !== openId) setTrail({ id: openId, from: trail.id });
  const previousId = trail.id === openId ? trail.from : trail.id;
  const megaIds = nav.menus.filter(isMegaMenu).map(menu => menu.id);
  const openMegaIndex = openId === null ? -1 : megaIds.indexOf(openId);
  const previousMegaIndex = previousId === null ? -1 : megaIds.indexOf(previousId);
  const megaMotion: NavPanelMotion =
    openMegaIndex < 0 || previousMegaIndex < 0 ? 'open' : openMegaIndex > previousMegaIndex ? 'from-end' : 'from-start';

  useEffect(() => {
    // Only add the scroll listener while auto-hide is on. Nothing to reset
    // here: `show` is masked by `autoHide` where it is read (`headerShown`), so
    // turning auto-hide off can never leave the header stuck off-screen.
    if (!autoHide) return undefined;

    const handleScroll = () => {
      const currentScrollY = window.scrollY;
      const prevScrollY = lastScrollY.current;
      lastScrollY.current = currentScrollY;

      if (currentScrollY > prevScrollY && currentScrollY > 50) setShow(false);
      else if (currentScrollY < prevScrollY || currentScrollY <= 10) setShow(true);
    };

    window.addEventListener('scroll', handleScroll, { passive: true });
    return () => window.removeEventListener('scroll', handleScroll);
  }, [autoHide]);

  // An open menu holds the header in place: hiding the bar would take the
  // panel the visitor is reading with it.
  const headerShown = !autoHide || show || openId !== null;

  const renderMenu = (menu: NavMenu) => {
    const current = menu.id === activeId;
    const hasPanel = !!menu.columns?.length || !!menu.features?.length || !!menu.sideLinks?.length;

    if (!hasPanel) {
      if (!menu.href) return null;
      return (
        <div key={menu.id} className="flex">
          <Button
            asChild
            variant="transparent"
            size="wrap"
            font="regular"
            className={cn(TOP_ITEM_CLASS, NAV_FOCUS_CLASS, current && TOP_ITEM_CURRENT_CLASS)}
          >
            {renderLink({
              link: { href: menu.href },
              'aria-current': current ? 'page' : undefined,
              children: (
                <>
                  {menuIcon(menu)}
                  {menu.label}
                </>
              ),
            })}
          </Button>
        </div>
      );
    }

    const open = openId === menu.id;
    return (
      // A dropdown is anchored to its trigger (`relative`); a mega menu to the
      // bar itself, so its wrapper stays unpositioned.
      <div key={menu.id} className={cn('flex', !isMegaMenu(menu) && 'relative')}>
        <Button
          type="button"
          variant="transparent"
          size="wrap"
          font="regular"
          {...getTriggerProps(menu.id)}
          aria-current={current ? 'page' : undefined}
          className={cn(
            TOP_ITEM_CLASS,
            NAV_FOCUS_CLASS,
            open && 'bg-ods-bg-hover text-ods-text-primary',
            current && TOP_ITEM_CURRENT_CLASS,
          )}
        >
          {menuIcon(menu)}
          {menu.label}
          <Chevron02DownIcon
            aria-hidden="true"
            // `!`: the Button sizes every glyph inside it at 20px; the chevron is 16.
            className={cn('!h-4 !w-4 transition-transform duration-150', open && 'rotate-180')}
          />
        </Button>
        <NavPanel
          {...getPanelProps(menu.id)}
          menu={menu}
          open={open}
          motion={open ? megaMotion : undefined}
          handoff={openMegaIndex >= 0}
          renderLink={renderLink}
          badges={badges}
          social={social}
          onNavigate={close}
        />
      </div>
    );
  };

  const primaryCta =
    typeof nav.primaryCta === 'object' ? (
      <Button variant="accent" href={nav.primaryCta.href}>
        {nav.primaryCta.label}
      </Button>
    ) : (
      cta
    );
  const hasRight = !!mingo || !!nav.signIn || !!actions || !!primaryCta;

  return (
    <div
      // Hook point for page-scoped header CSS (a full-screen deck hides the bar).
      data-site-header=""
      className="sticky top-0 z-[50] w-full transition-transform duration-300 ease-in-out"
      style={{ transform: headerShown ? 'translateY(0)' : 'translateY(-100%)' }}
    >
      {/* First tab stop of the page; visible only while focused. */}
      <Link
        href={`#${skipToContentId}`}
        className={cn(
          'sr-only left-[var(--spacing-system-lf)] top-3 z-[70] rounded-md bg-ods-text-primary px-[var(--spacing-system-mf)] py-[var(--spacing-system-xsf)] text-ods-bg text-h6 focus:not-sr-only focus:absolute',
          NAV_FOCUS_CLASS,
        )}
      >
        Skip to content
      </Link>
      {/* Unified ODS top-navigation shell (Figma 2797-5978), cell model with
          per-cell dividers. NOTE: no `backdrop-blur` anywhere in this bar.
          Every platform ships an OPAQUE header background, so a
          backdrop-filter would blur a backdrop that is then fully painted
          over: zero visual effect, but the browser still re-rasterizes the
          strip behind this sticky bar every scroll frame and content flickers
          as it passes under the header. A translucent "glass" header needs
          the blur and a translucent `backgroundClassName` together. */}
      <TopNavigation
        // `relative` anchors a mega menu to the bar: it opens full width
        // right under it.
        className={cn('relative', className)}
        style={style}
        backgroundClassName={backgroundClassName}
        centerBreakpoint="lg"
        size="big"
        leading={leading}
        mobileTopBorder={false}
        logo={
          logoHref ? (
            // The logo's link lies UNDER the logo, never around it: a lockup may hold a link of its own (its "by
            // flamingo"), and a link inside a link is invalid HTML. Every click but that one's falls through to it.
            <Span size="inherit" tone="inherit" className="relative flex min-w-0 items-center">
              {renderLink({
                link: { href: logoHref },
                className: cn('peer absolute inset-0 rounded-md', NAV_FOCUS_CLASS),
                'aria-label': nav.brand.name,
                children: null,
              })}
              <Span
                size="inherit"
                tone="inherit"
                className="pointer-events-none relative flex min-w-0 items-center transition-opacity duration-200 peer-hover:opacity-80 [&_a]:pointer-events-auto"
              >
                {logo}
              </Span>
            </Span>
          ) : (
            logo
          )
        }
        // The bar's side insets: 16px, from `lg` the page's column (`site-frame.ts`), so the logo and the last button
        // stand on the content's edges; the cells at either end stay at the window's. Beside a leading cell the logo
        // keeps at least 24px from it. `shrink` lets the logo, never the CTA, give way on the narrowest phones.
        logoClassName={cn(
          'shrink py-0 pl-[var(--spacing-system-mf)] pr-0 md:pl-[var(--spacing-system-mf)]',
          leading
            ? 'lg:pl-[max(var(--spacing-system-lf),calc((100%-var(--site-content-width,1200px))/2-var(--top-nav-cell)))]'
            : 'lg:pl-[max(5rem,calc((100%-var(--site-content-width,1200px))/2))]',
        )}
        center={
          nav.menus.length > 0 ? (
            <nav aria-label="Main" className="flex items-center gap-[var(--spacing-system-xsf)]">
              {nav.menus.map(renderMenu)}
            </nav>
          ) : undefined
        }
        // 40px from the logo to the first label, less the item's own side.
        centerClassName="justify-start pl-[calc(var(--spacing-system-xlf)-var(--spacing-system-xsf))]"
        cta={
          hasRight ? (
            <>
              {mingo && (
                <MingoAiButton
                  source={mingo.source}
                  icon={mingo.icon}
                  label={mingo.label}
                  shortcutHint={mingo.shortcutHint}
                />
              )}
              {nav.signIn && (
                // `data-site-signin`: a host whose page is the same for every visitor (served from a CDN) hides it
                // before paint for a visitor with a session, so a signed-in visitor never sees it flash.
                <div className="hidden lg:flex" data-site-signin="">
                  <Button
                    asChild
                    variant="transparent"
                    size="wrap"
                    font="regular"
                    className={cn(TOP_ITEM_CLASS, NAV_FOCUS_CLASS)}
                  >
                    {renderLink({ link: nav.signIn, children: nav.signIn.label })}
                  </Button>
                </div>
              )}
              {actions}
              {primaryCta}
            </>
          ) : undefined
        }
        ctaClassName={cn(
          'gap-[var(--spacing-system-xsf)] px-[var(--spacing-system-mf)] lg:pr-[max(5rem,calc((100%-var(--site-content-width,1200px))/2))]',
          // A cell after it (ticket alerts, drawn only while there are any) takes its own width out of that inset.
          sideActions &&
            'lg:[&:has(+[data-side-cells]:not(:empty))]:pr-[max(var(--spacing-system-lf),calc((100%-var(--site-content-width,1200px))/2-var(--top-nav-cell)))]',
          mobile && 'max-lg:pr-0',
        )}
        sideActions={
          sideActions && (
            <div data-side-cells="" className="contents">
              {sideActions}
            </div>
          )
        }
      >
        {mobile && (
          <div className="flex shrink-0 pl-[var(--spacing-system-xsf)] pr-[var(--spacing-system-mf)] lg:hidden">
            <SiteMenuButton isOpen={mobile.isOpen} onClick={mobile.onToggle} />
          </div>
        )}
      </TopNavigation>
    </div>
  );
}
