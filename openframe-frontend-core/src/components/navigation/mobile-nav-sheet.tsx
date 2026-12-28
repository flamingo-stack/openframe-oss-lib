'use client';

import { usePreventScroll } from '@react-aria/overlays';
import type React from 'react';
import { useRef } from 'react';
import { useFocusTrap } from '../../hooks/ui/use-focus-trap';
import { useSiteHeaderTop } from '../../hooks/ui/use-site-header-top';
import type { NavLink, SiteNav } from '../../types/navigation';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { MingoAiButton } from './mingo-ai-button';
import { accountRows, type MobileNavAccount, MobileNavAccountGroup } from './mobile-nav-account-group';
import { MobileNavGroup } from './mobile-nav-group';
import { mobileNavSections } from './mobile-nav-sections';
import { MOBILE_NAV_SHEET_ID } from './mobile-nav-sheet-id';
import { NavItemRow } from './nav-item-row';
import { SiteMenuButton } from './site-menu-button';
import { defaultRenderSiteNavLink, NAV_FOCUS_CLASS, type SiteNavLinkRenderer } from './site-nav-link';

export interface MobileNavSheetProps {
  nav: SiteNav;
  isOpen: boolean;
  onClose: () => void;
  logo: React.ReactNode;
  renderLink?: SiteNavLinkRenderer;
  /** The main button, when `nav.primaryCta` does not state it itself (a trial, a sign-up). */
  cta?: React.ReactNode;
  /** Host nodes at the end of the list (the theme switch). */
  actions?: React.ReactNode;
  /** The Mingo row at the top (`MingoAiButton variant="field"`): the assistant's
   *  name and icon; `source` scopes the `ask-ai:open` event. Omitted: no row. */
  askAI?: { source?: string; icon?: React.ReactNode; label?: string };
  /** Who is signed in: the last group. A link it holds is not listed again among the site's own. */
  account?: MobileNavAccount;
  /** Values for `NavLink.badgeKey`. */
  badges?: Record<string, number>;
  /** Rendered under the links of a menu with `showSocial`. */
  social?: React.ReactNode;
  /** Opaque ODS background class. Default `bg-ods-bg`. */
  backgroundClassName?: string;
}

/** Under the last thing in the sheet: 16px, clear of the iOS home indicator. */
const END_INSET_CLASS = 'pb-[max(var(--spacing-system-mf),env(safe-area-inset-bottom))]';

/**
 * The site navigation below `lg`: a full-screen sheet drawn from the same `SiteNav` as the header, every link in view
 * under the name of its group. The main button follows a short list and stays at the bottom of the screen over a long
 * one.
 *
 * Unmounted while closed (the header's panels are what crawlers read).
 */
export function MobileNavSheet(props: MobileNavSheetProps) {
  if (!props.isOpen) return null;
  return <MobileNavSheetBody {...props} />;
}

function MobileNavSheetBody({
  nav,
  onClose,
  logo,
  renderLink = defaultRenderSiteNavLink,
  cta,
  actions,
  askAI,
  account,
  badges,
  social,
  backgroundClassName = 'bg-ods-bg',
}: MobileNavSheetProps) {
  const sheetRef = useRef<HTMLDivElement>(null);
  const top = useSiteHeaderTop();
  const accountHrefs = new Set(account ? accountRows(account).flatMap(item => item.href ?? []) : []);
  const { plain, sections } = mobileNavSections(nav.mobileMenus ?? nav.menus, accountHrefs);

  // Shared ref-counted, iOS-aware scroll lock (react-aria): one counter with
  // the modals and chat overlays, restores prior styles on release.
  usePreventScroll();
  // Initial focus, Tab containment, Escape-to-close, guarded focus restore.
  useFocusTrap(sheetRef, true, { onEscape: onClose });

  const primaryCta =
    typeof nav.primaryCta === 'object' ? (
      <Button variant="accent" href={nav.primaryCta.href} onClick={onClose} className="w-full">
        {nav.primaryCta.label}
      </Button>
    ) : (
      cta
    );
  const hasEnd = !!primaryCta || !!nav.signIn;

  const row = (link: NavLink) => (
    <NavItemRow
      key={link.id}
      link={link}
      variant="sheet"
      renderLink={renderLink}
      badge={link.badgeKey ? badges?.[link.badgeKey] : undefined}
      onNavigate={onClose}
    />
  );

  return (
    <div
      ref={sheetRef}
      id={MOBILE_NAV_SHEET_ID}
      role="dialog"
      aria-modal="true"
      aria-label="Navigation menu"
      tabIndex={-1}
      // It lies over the header, wherever that is (an announcement bar may stand over it). Small-viewport height:
      // 100vh overflowed under mobile browser chrome, leaving the button unreachable while the page was locked.
      style={{ top, height: `calc(100svh - ${top}px)` }}
      className={cn('fixed inset-x-0 z-[9999] flex flex-col text-ods-text-primary outline-none', backgroundClassName)}
    >
      {/* The header's own bar on a phone: its height, insets and hairline, so nothing moves as the sheet opens. */}
      <div className="flex h-16 shrink-0 items-center justify-between gap-[var(--spacing-system-xsf)] border-b border-ods-border px-[var(--spacing-system-mf)]">
        <div className="flex min-w-0 items-center">{logo}</div>
        <SiteMenuButton isOpen onClick={onClose} />
      </div>

      <div className="min-h-0 flex-1 overflow-y-auto overflow-x-hidden overscroll-contain">
        <div
          className={cn(
            'grid grid-cols-1 gap-[var(--spacing-system-mf)] px-[var(--spacing-system-mf)] pt-[var(--spacing-system-lf)]',
            !hasEnd && END_INSET_CLASS,
          )}
        >
          {askAI && (
            <MingoAiButton
              variant="field"
              source={askAI.source}
              icon={askAI.icon}
              label={askAI.label}
              onClick={onClose}
            />
          )}

          <nav aria-label="Main" className="grid grid-cols-1 gap-[var(--spacing-system-mf)] empty:hidden">
            {plain.map(row)}
            {sections.map(section => (
              <MobileNavGroup key={section.id} title={section.title}>
                {section.links.map(row)}
                {section.showSocial && social}
              </MobileNavGroup>
            ))}
          </nav>

          {account && <MobileNavAccountGroup account={account} renderLink={renderLink} onNavigate={onClose} />}
          {actions}
        </div>

        {hasEnd && (
          <div
            // Right after a short list; over a long one it stays in view.
            className={cn(
              'sticky bottom-0 flex flex-col gap-[var(--spacing-system-xxs)] px-[var(--spacing-system-mf)] pt-[var(--spacing-system-mf)] [&_a]:w-full [&_button]:w-full',
              END_INSET_CLASS,
              backgroundClassName,
            )}
          >
            {primaryCta}
            {nav.signIn &&
              renderLink({
                link: nav.signIn,
                className: cn(
                  'flex h-12 items-center justify-center rounded-md text-ods-text-primary text-h4',
                  NAV_FOCUS_CLASS,
                ),
                onClick: onClose,
                children: nav.signIn.label,
              })}
          </div>
        )}
      </div>
    </div>
  );
}
