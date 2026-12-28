/**
 * THE pages that are the same on every site and in every app that shows them: the legal documents, the trust center, the
 * product docs, the roadmap, the bug fixes and enhancements, the releases, the onboarding guides, the security stories
 * and CVEs, the app downloads. Each host mounts them at an address of its own (`/payment-terms` on a site,
 * `/help-center/legal/payment` in the OpenFrame app), so a link that names one by a site's address may have a page right
 * here.
 *
 * ONE question, answered from the address alone: does this host have the page this address names? The host names its
 * pages once (`SharedPageRoutes`) and `sharedPageHref` answers with the host's own address, or null. A host asks it
 * through `navigation.ownPage`, which `navLinkTarget` reads for every link.
 *
 * NOT here: a page that only shares its path. The FAQs, contact, blog, case studies and pricing pages are each site's
 * own, so opening this host's would show another page than the one the link names.
 *
 * Pure and server-safe.
 */

import { platformOfUrl } from '../platform-domains';
import { TRUST_CENTER_PAGE_PATH } from '../types/trust-center';
import { sanitizeDocPath } from './doc-path-utils';
import { LEGAL_DOCUMENT_PATHS, LEGAL_DOCUMENT_TYPES, type LegalDocumentType } from './legal-documents';
import { DOWNLOAD_PAGE_PATH } from './mobile-app';
import { normalizeCveId, SECURITY_STORY_BASE_PATH, SECURITY_STORY_CVE_BASE_PATH } from './security-story-url';

/** Where a host shows each shared page. One it has not is left out; a function may also answer null for one record. */
export interface SharedPageRoutes {
  /** A legal document's page, by its type. */
  legalDocument?: (docType: LegalDocumentType) => string | null;
  /** The trust center page. */
  trustCenter?: string;
  /** The docs viewer's base route: a product doc (`markdown`) opens there at its tree path. */
  knowledgeBase?: string;
  /** The roadmap list. */
  roadmap?: string;
  /** The bug fixes and enhancements list. */
  delivery?: string;
  /** The list of releases. */
  releases?: string;
  /** A product release's detail page, by its slug. */
  release?: (slug: string) => string | null;
  /** The list of onboarding guides. */
  onboardingGuides?: string;
  /** An onboarding guide's detail page, by its slug. */
  onboardingGuide?: (slug: string) => string | null;
  /** The list of OpenSec security stories. */
  securityStories?: string;
  /** An OpenSec security story's detail page, by its slug (`/stories/:slug`). */
  securityStory?: (slug: string) => string | null;
  /** A CVE's page, by its id. */
  securityCve?: (cveId: string) => string | null;
  /** The page the OpenFrame apps are installed from. */
  downloads?: string;
}

/** The query parameter that names the page on a site that shows the three development lists as tabs of one. */
const TAB_PARAM = 'tab';

type PageOfAddress = (args: { routes: SharedPageRoutes; rest: string[]; url: URL }) => string | null | undefined;

/** A list page: it reads its filters and its page number from the query, the same parameters on every host. */
function listPage(route: string | undefined, url: URL): string | null {
  if (!route) return null;
  const query = new URLSearchParams(url.search);
  query.delete(TAB_PARAM);
  const text = query.toString();
  return text ? `${route}${route.includes('?') ? '&' : '?'}${text}` : route;
}

/** A list at the address itself, one record under it. */
function listAndDetail(
  list: (routes: SharedPageRoutes) => string | undefined,
  detail: (routes: SharedPageRoutes, id: string) => string | null | undefined,
): PageOfAddress {
  return ({ routes, rest, url }) => {
    if (rest.length === 0) return listPage(list(routes), url);
    return rest.length === 1 ? detail(routes, rest[0]) : null;
  };
}

/** A page with nothing under it. */
const onlyPage =
  (page: (args: { routes: SharedPageRoutes; url: URL }) => string | null | undefined): PageOfAddress =>
  ({ routes, rest, url }) =>
    rest.length === 0 ? page({ routes, url }) : null;

/** The page each public path names. The key is the address's first segment, the way the sites serve it. */
const SHARED_PAGES: Record<string, PageOfAddress> = {
  ...Object.fromEntries(
    LEGAL_DOCUMENT_TYPES.map(docType => [
      LEGAL_DOCUMENT_PATHS[docType],
      onlyPage(({ routes }) => routes.legalDocument?.(docType)),
    ]),
  ),
  [TRUST_CENTER_PAGE_PATH]: onlyPage(({ routes }) => routes.trustCenter),
  [DOWNLOAD_PAGE_PATH]: onlyPage(({ routes }) => routes.downloads),
  '/knowledge-base': ({ routes, rest }) => {
    if (!routes.knowledgeBase) return null;
    const path = sanitizeDocPath(rest.join('/'));
    const base = `/${sanitizeDocPath(routes.knowledgeBase)}`;
    return path ? `${base}/${path}` : base;
  },
  '/roadmap': onlyPage(({ routes, url }) => listPage(routes.roadmap, url)),
  '/bug-fixes-and-enhancements': onlyPage(({ routes, url }) => listPage(routes.delivery, url)),
  // One page with three tabs on the company site; it opens on the roadmap.
  '/roadmap-and-releases': onlyPage(({ routes, url }) => {
    const tabs = new Map([
      ['roadmap', routes.roadmap],
      ['delivery', routes.delivery],
      ['product-releases', routes.releases],
    ]);
    return listPage(tabs.get(url.searchParams.get(TAB_PARAM) ?? 'roadmap'), url);
  }),
  '/releases': listAndDetail(
    routes => routes.releases,
    (routes, slug) => routes.release?.(slug),
  ),
  '/onboarding-guides': listAndDetail(
    routes => routes.onboardingGuides,
    (routes, slug) => routes.onboardingGuide?.(slug),
  ),
  [SECURITY_STORY_BASE_PATH]: listAndDetail(
    routes => routes.securityStories,
    // A dot is a file beside the stories (`/stories/rss.xml`), never a slug.
    (routes, slug) => (slug.includes('.') ? null : routes.securityStory?.(slug)),
  ),
  [SECURITY_STORY_CVE_BASE_PATH]: ({ routes, rest }) => {
    const cveId = rest.length === 1 ? normalizeCveId(rest[0]) : null;
    return cveId && routes.securityCve?.(cveId);
  },
};

/** The public paths of the shared pages, for a site to check that it serves what other hosts link to. */
export const SHARED_PAGE_PATHS: readonly string[] = Object.keys(SHARED_PAGES);

/** The address's path segments as text; null for an escape that is not valid (`%E0%A4%A`), which would throw. */
function segmentsOf(url: URL): string[] | null {
  try {
    return url.pathname.split('/').filter(Boolean).map(decodeURIComponent);
  } catch {
    return null;
  }
}

/**
 * This host's own address of the page `href` names, or null when the host keeps the address as it is: it is not on one
 * of our sites, it names no shared page, or the host has no page for it. The place it names on the page (`#section`)
 * is kept; a list keeps its filters, any other page drops the query (campaign tags, another host's parameters).
 */
export function sharedPageHref(href: string, routes: SharedPageRoutes): string | null {
  if (!platformOfUrl(href)) return null;
  const url = new URL(href);
  const [first, ...rest] = segmentsOf(url) ?? [];
  const path = `/${first ?? ''}`;
  if (!Object.prototype.hasOwnProperty.call(SHARED_PAGES, path)) return null;
  const own = SHARED_PAGES[path]({ routes, rest, url });
  return own ? `${own}${url.hash}` : null;
}
