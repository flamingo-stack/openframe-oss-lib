'use client';

import { useSiteNavLink } from '../../contexts/site-nav-link-context';
import { getPlatformUrl } from '../../platform-domains';
import { cn } from '../../utils/cn';
import { BRAND_NAME } from '../../utils/platform-identity';
import { FlamingoMarkIcon } from '../icons-v2-generated/logos/flamingo-mark-icon';
import { NAV_FOCUS_CLASS } from '../navigation/site-nav-link';
import { Span } from './typography';

/** The two places the byline sits: beside a product's name, or under an app's sign-in form. */
const BYLINE_SIZES = {
  /** Beside a product's name in its lockup (OpenSec, OpenFrame): a quiet caption, the mark in Flamingo's pink. */
  caption: {
    tone: 'muted',
    gap: 'gap-[var(--spacing-system-xxs)]',
    mark: 'size-3',
    markColor: undefined,
    name: 'font-heading',
  },
  /** At the foot of an app's sign-in screens: the mark in the text's colour, the name in the wordmark face. */
  footer: {
    tone: 'secondary',
    gap: 'gap-[var(--spacing-system-xs)]',
    mark: 'h-4 w-4',
    markColor: 'currentColor',
    name: 'text-wordmark',
  },
} as const;

export interface ByFlamingoProps {
  /** The words before the mark. Default "by"; the sign-in screens say "Powered by". */
  lead?: string;
  /** Default `caption` (a product's lockup); `footer` under a sign-in form. */
  size?: keyof typeof BYLINE_SIZES;
  /** A `footer` byline keeps its small mark at every width (by default the mark grows from tablet up). */
  compact?: boolean;
  /**
   * The mark and the name lead to Flamingo's site, through the host's navigation link (`SiteNavLinkProvider`). The
   * sign-in screens leave it out, because they are the phone apps' too, and a store app may not lead to a site with
   * prices on it.
   */
  linked?: boolean;
  className?: string;
}

/**
 * THE "by flamingo" byline: the lead words, Flamingo's mark and its name as TEXT (`BRAND_NAME`), never a picture of the
 * word, so a rename or a font change reaches every lockup with no new artwork. Every place a Flamingo product credits
 * Flamingo draws this one. `linked`, it holds a link, so never put it inside another.
 */
export function ByFlamingo({
  lead = 'by',
  size = 'caption',
  compact = false,
  linked = false,
  className,
}: ByFlamingoProps) {
  const look = BYLINE_SIZES[size];
  const renderLink = useSiteNavLink();
  const flamingo = (
    <>
      <FlamingoMarkIcon
        aria-hidden="true"
        className={cn('shrink-0', look.mark, size === 'footer' && !compact && 'md:h-5 md:w-5')}
        color={look.markColor}
      />
      <Span size="inherit" tone="inherit" className={look.name}>
        {BRAND_NAME}
      </Span>
    </>
  );
  return (
    <Span tone={look.tone} className={cn('inline-flex items-center whitespace-nowrap', look.gap, className)}>
      {lead}
      {linked
        ? renderLink({
            link: { href: getPlatformUrl('flamingo'), external: true, targetPlatform: 'flamingo' },
            className: cn(
              'inline-flex items-center gap-[inherit] rounded-sm transition-colors hover:text-ods-text-primary',
              NAV_FOCUS_CLASS,
            ),
            children: flamingo,
          })
        : flamingo}
    </Span>
  );
}
