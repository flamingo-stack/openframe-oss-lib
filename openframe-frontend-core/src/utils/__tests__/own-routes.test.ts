import { describe, expect, it } from 'vitest';
import { getPlatformCanonicalUrl } from '../../platform-domains';
import { mountedRoutes, type OwnRoutes, ownRouteOf } from '../own-routes';

const FLAMINGO = getPlatformCanonicalUrl('flamingo');
const OPENFRAME = getPlatformCanonicalUrl('openframe');

/** An app that mounts some pages under a path of its own, its detail pages by query, as OpenFrame does. */
const APP: OwnRoutes = {
  '/payment-terms': '/help/legal/payment',
  '/roadmap': '/help/roadmap',
  '/roadmap-and-releases': '/help/roadmap',
  '/roadmap-and-releases?tab=delivery': '/help/fixes',
  '/releases': '/help/releases',
  '/releases/:slug': slug => `/help/releases/detail?slug=${encodeURIComponent(slug)}`,
  '/cves/:id': id => (id.toUpperCase().startsWith('CVE-') ? `/help/cve?id=${id.toUpperCase()}` : null),
  // Each site writes its own FAQs: this app shows OpenFrame's.
  '/faqs': (_matched, site) => (site === 'openframe' ? '/help/faqs' : null),
  '/knowledge-base': '/help/docs',
  '/knowledge-base/*': path => `/help/docs/${path}`,
};
const inApp = (href: string) => ownRouteOf(href, APP);

describe('ownRouteOf', () => {
  it.each([
    ['/payment-terms', '/help/legal/payment'],
    ['/payment-terms/#3-plans', '/help/legal/payment#3-plans'],
    ['/roadmap?search=86ad#roadmap-86ad', '/help/roadmap?search=86ad#roadmap-86ad'],
    ['/releases', '/help/releases'],
    ['/releases/v1-2-0#notes', '/help/releases/detail?slug=v1-2-0#notes'],
    ['/releases/v1-2-0?from=mail', '/help/releases/detail?slug=v1-2-0&from=mail'],
    ['/releases/v1.2.0', '/help/releases/detail?slug=v1.2.0'],
    ['/cves/cve-2026-14457', '/help/cve?id=CVE-2026-14457'],
    ['/knowledge-base', '/help/docs'],
    ['/knowledge-base/cli/README.md#install', '/help/docs/cli/README.md#install'],
    ['/knowledge-base/execution%20history/a%26b.md', '/help/docs/execution%20history/a&b.md'],
    ['/knowledge-base/what%3F/x%231.md', '/help/docs/what%3F/x%231.md'],
  ])('opens %s here, whichever of our sites it names', (path, expected) => {
    for (const site of [FLAMINGO, OPENFRAME]) expect(inApp(`${site}${path}`)).toBe(expected);
  });

  it('a page that is a tab on a site: the path that names the tab wins, and the tab is not passed on', () => {
    expect(inApp(`${FLAMINGO}/roadmap-and-releases?tab=delivery&search=86ae#d`)).toBe('/help/fixes?search=86ae#d');
    expect(inApp(`${FLAMINGO}/roadmap-and-releases`)).toBe('/help/roadmap');
  });

  it('a page each site writes for itself opens here only from the site whose copy this is', () => {
    expect(inApp(`${OPENFRAME}/faqs#faq-item-49`)).toBe('/help/faqs#faq-item-49');
    expect(inApp(`${FLAMINGO}/faqs`)).toBeNull();
    expect(inApp(`${getPlatformCanonicalUrl('openmsp')}/faqs`)).toBeNull();
  });

  it('a key that is no path does not compile', () => {
    // @ts-expect-error a page's name, the shape before routes were declared by path
    const byName: OwnRoutes = { onboardingGuide: slug => `/help/guides/${slug}` };
    expect(ownRouteOf(`${OPENFRAME}/onboarding-guides/x`, byName)).toBeNull();
  });

  it("every value of a repeated parameter of the address's is kept", () => {
    expect(inApp(`${FLAMINGO}/releases?tag=a&tag=b`)).toBe('/help/releases?tag=a&tag=b');
  });

  it("a route's own section stays behind its query, and the address's replaces it", () => {
    const routes: OwnRoutes = { '/terms': '/help/legal#terms' };
    expect(ownRouteOf(`${FLAMINGO}/terms?a=1`, routes)).toBe('/help/legal?a=1#terms');
    expect(ownRouteOf(`${FLAMINGO}/terms#refunds`, routes)).toBe('/help/legal#refunds');
  });

  it("the host's own query is never replaced by the address's", () => {
    expect(inApp(`${FLAMINGO}/releases/v1?slug=other`)).toBe('/help/releases/detail?slug=v1');
  });

  it.each([
    ['a page the host does not declare', `${FLAMINGO}/case-studies/x`],
    ['the home page', FLAMINGO],
    ['a page under a page that has none', `${FLAMINGO}/payment-terms/old`],
    ['a page under a record', `${FLAMINGO}/releases/v1/pdf`],
    ['a feed beside the records', `${FLAMINGO}/releases/rss.xml`],
    ['a record the host says it has not', `${FLAMINGO}/cves/about`],
    ['another site with the same path', 'https://example.com/payment-terms'],
    ['a site that only looks like ours', 'https://www.flamingo.run.example.com/payment-terms'],
    ['an address of this host', '/payment-terms'],
    ['no web address', 'mailto:support@flamingo.run'],
    ['a broken escape', `${FLAMINGO}/releases/%E0%A4%A`],
    ['a slug that would start a query', `${FLAMINGO}/releases/v1%3Fslug=other`],
    ['a slug that climbs', `${FLAMINGO}/releases/%2E%2E%2Fadmin`],
    ['a prototype key', `${FLAMINGO}/constructor`],
  ])('leaves %s as it is', (_what, href) => {
    expect(inApp(href)).toBeNull();
  });

  it('never climbs out of a tree', () => {
    expect(inApp(`${FLAMINGO}/knowledge-base/%2E%2E%2F%2E%2E%2Fadmin`)).toBe('/help/docs/admin');
  });
});

describe('mountedRoutes', () => {
  /** An app's own route registry, as it already has it: nothing in it is written for this. */
  const REGISTRY = {
    root: '/help',
    roadmap: '/help/roadmap',
    releases: '/help/releases',
    release: (slug: string) => `/help/releases/detail?${new URLSearchParams({ slug })}`,
    docs: '/help/knowledge-base',
    doc: (path: string) => `/help/knowledge-base/${path}`,
    settings: '/settings/downloads',
    setting: (id: string) => `/settings/${id}`,
  };
  const at = (path: string) => ownRouteOf(`${OPENFRAME}${path}`, mountedRoutes('/help', REGISTRY));

  it.each([
    ['/roadmap?search=86ad#roadmap-86ad', '/help/roadmap?search=86ad#roadmap-86ad'],
    ['/releases', '/help/releases'],
    ['/releases/v1-2-0#notes', '/help/releases/detail?slug=v1-2-0#notes'],
    ['/releases/a%26b', '/help/releases/detail?slug=a%26b'],
    ['/knowledge-base', '/help/knowledge-base'],
    ['/knowledge-base/cli/run%20tests.md', '/help/knowledge-base/cli/run%20tests.md'],
  ])('%s is the page under the mount, with nothing listed twice', (path, expected) => {
    expect(at(path)).toBe(expected);
  });

  it('a page the registry has not, and one outside the mount, is not here', () => {
    for (const path of ['/pricing', '/roadmap/x', '/releases/v1/pdf', '/downloads', '/settings/downloads', '/']) {
      expect(at(path)).toBeNull();
    }
  });

  it('a page added to the registry opens here at once', () => {
    const more = mountedRoutes('/help', { ...REGISTRY, webinars: '/help/webinars' });
    expect(ownRouteOf(`${FLAMINGO}/webinars`, more)).toBe('/help/webinars');
  });
});
