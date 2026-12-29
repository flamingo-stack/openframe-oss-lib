import type React from 'react';
import Link from '../../embed-shims/next-link';
import type { NavLink } from '../../types/navigation';
import type { PlatformName } from '../../types/platform';

/**
 * How a host renders one navigation link (Next `Link`, a unified-navigation
 * anchor). Every site navigation component takes one, and a link drawn outside
 * them reads the one the host states once (`SiteNavLinkProvider`); omitted, links go
 * through {@link defaultRenderSiteNavLink}.
 */
export type SiteNavLinkRenderer = (props: {
  /** `targetPlatform`: which of our platforms the link leads to, by name. */
  link: Pick<NavLink, 'href' | 'external'> & { targetPlatform?: PlatformName };
  className?: string;
  children: React.ReactNode;
  onClick?: (e: React.MouseEvent) => void;
  'aria-current'?: 'page';
  'aria-label'?: string;
}) => React.ReactNode;

/**
 * The default link: the library's `Link` shim (a plain `<a>`, or the host's
 * registered router link, so internal links soft-navigate), opened in a new
 * tab for a link that leaves the site.
 */
export const defaultRenderSiteNavLink: SiteNavLinkRenderer = ({ link, children, ...rest }) =>
  link.external ? (
    <Link href={link.href} target="_blank" rel="noopener noreferrer" {...rest}>
      {children}
    </Link>
  ) : (
    <Link href={link.href} {...rest}>
      {children}
    </Link>
  );

/** A link's label, with its `{count}` token filled from `link.count`. */
export function navLinkLabel(link: Pick<NavLink, 'label' | 'count'>): string {
  return link.count === undefined ? link.label : link.label.replace('{count}', String(link.count));
}

/** Focus ring shared by every navigation link and trigger. */
export const NAV_FOCUS_CLASS = 'outline-none focus-visible:ring-2 focus-visible:ring-ods-accent';
