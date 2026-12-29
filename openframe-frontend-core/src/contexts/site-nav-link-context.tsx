'use client';

/**
 * How this host draws a navigation link, stated once at its root for the links drawn OUTSIDE the header, the menus and
 * the footer, which take theirs as a prop (`renderLink`): a byline inside a logo or a hero.
 */

import { createContext, useContext } from 'react';
import { type SiteNavLinkRenderer, defaultRenderSiteNavLink } from '../components/navigation/site-nav-link';

const SiteNavLinkContext = createContext<SiteNavLinkRenderer>(defaultRenderSiteNavLink);

export const SiteNavLinkProvider = SiteNavLinkContext.Provider;

/** The host's navigation link; without a provider, the library's own. */
export function useSiteNavLink(): SiteNavLinkRenderer {
  return useContext(SiteNavLinkContext);
}
