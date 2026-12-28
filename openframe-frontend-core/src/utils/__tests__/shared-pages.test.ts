import { describe, expect, it } from 'vitest';
import { getPlatformCanonicalUrl } from '../../platform-domains';
import { OPENFRAME_DEV_SECTIONS } from '../dev-sections/openframe-dev-sections';
import { LEGAL_DOCUMENT_PATHS, LEGAL_DOCUMENT_TYPES } from '../legal-documents';
import { SHARED_PAGE_PATHS, sharedPageHref, type SharedPageRoutes } from '../shared-pages';

const FLAMINGO = getPlatformCanonicalUrl('flamingo');
const OPENFRAME = getPlatformCanonicalUrl('openframe');
const OPENSEC = getPlatformCanonicalUrl('opensec');

/** An app that mounts the pages under a path of its own, its detail pages by query, as OpenFrame does. */
const APP: SharedPageRoutes = {
  legalDocument: docType => `/help/legal/${docType}`,
  trustCenter: '/help/trust-center',
  knowledgeBase: '/help/knowledge-base',
  roadmap: '/help/roadmap',
  delivery: '/help/bug-fixes-and-enhancements',
  releases: '/help/releases',
  release: slug => `/help/releases/detail?slug=${encodeURIComponent(slug)}`,
  onboardingGuides: '/help/onboarding-guides',
  onboardingGuide: slug => `/help/onboarding-guides/detail?slug=${encodeURIComponent(slug)}`,
  securityStories: '/help/stories',
  securityStory: slug => `/help/stories/detail?slug=${encodeURIComponent(slug)}`,
  securityCve: id => `/help/stories/cve?id=${id}`,
  downloads: '/settings/download-apps',
};
const inApp = (href: string) => sharedPageHref(href, APP);

describe('sharedPageHref', () => {
  it.each(LEGAL_DOCUMENT_TYPES)('%s: the legal document, on whichever of our sites the address is', docType => {
    for (const site of [FLAMINGO, OPENFRAME, OPENSEC]) {
      expect(inApp(`${site}${LEGAL_DOCUMENT_PATHS[docType]}`)).toBe(`/help/legal/${docType}`);
    }
  });

  it('keeps the section, drops what is not of the page, and takes a trailing slash', () => {
    expect(inApp(`${FLAMINGO}/payment-terms/?utm_source=mail#3-plans-and-what-you-pay-for`)).toBe(
      '/help/legal/payment#3-plans-and-what-you-pay-for',
    );
  });

  it.each([
    ['', '/help/roadmap'],
    ['?tab=roadmap&search=86ad#roadmap-86ad', '/help/roadmap?search=86ad#roadmap-86ad'],
    ['?tab=delivery&search=86ae#delivery-86ae', '/help/bug-fixes-and-enhancements?search=86ae#delivery-86ae'],
    ['?tab=product-releases', '/help/releases'],
    ['?tab=unknown', null],
  ])('the tabbed page of the company site, %s', (query, expected) => {
    expect(inApp(`${FLAMINGO}/roadmap-and-releases${query}`)).toBe(expected);
  });

  it.each([
    [`${FLAMINGO}/trust-center#compliance`, '/help/trust-center#compliance'],
    [`${FLAMINGO}/download`, '/settings/download-apps'],
    [`${OPENFRAME}/roadmap`, '/help/roadmap'],
    [`${OPENFRAME}/bug-fixes-and-enhancements?page=2`, '/help/bug-fixes-and-enhancements?page=2'],
    [`${OPENFRAME}/releases`, '/help/releases'],
    [`${FLAMINGO}/releases/v1-2-0?utm_source=mail#notes`, '/help/releases/detail?slug=v1-2-0#notes'],
    [`${OPENFRAME}/onboarding-guides/mac-guide`, '/help/onboarding-guides/detail?slug=mac-guide'],
    [`${FLAMINGO}/knowledge-base`, '/help/knowledge-base'],
    [
      `${FLAMINGO}/knowledge-base/openframe-cli/README.md#install`,
      '/help/knowledge-base/openframe-cli/README.md#install',
    ],
    [`${OPENSEC}/stories?urgency=act-today`, '/help/stories?urgency=act-today'],
    [`${OPENSEC}/stories/nemesis-iis`, '/help/stories/detail?slug=nemesis-iis'],
    [`${OPENSEC}/cves/cve-2026-14457`, '/help/stories/cve?id=CVE-2026-14457'],
  ])('%s', (href, expected) => {
    expect(inApp(href)).toBe(expected);
  });

  it.each([
    ['a page each site has its own of', `${FLAMINGO}/faqs`],
    ['contact', `${FLAMINGO}/contact`],
    ['pricing', `${FLAMINGO}/pricing`],
    ['a blog post', `${FLAMINGO}/blog/openframe-vs-atera`],
    ['the home page', FLAMINGO],
    ['a page under a page that has none', `${FLAMINGO}/payment-terms/old`],
    ['a file beside the stories', `${OPENSEC}/stories/rss.xml`],
    ["a story's PDF", `${OPENSEC}/stories/nemesis-iis/pdf`],
    ['the list of CVEs', `${OPENSEC}/cves`],
    ['something that is no CVE', `${OPENSEC}/cves/about`],
    ['another site with the same path', 'https://example.com/payment-terms'],
    ['a site that only looks like ours', 'https://www.flamingo.run.example.com/payment-terms'],
    ['an address of this host', '/payment-terms'],
    ['no web address', 'mailto:support@flamingo.run'],
    ['a broken escape', `${OPENSEC}/stories/%E0%A4%A`],
    ['a prototype key', `${FLAMINGO}/constructor`],
  ])('leaves %s as it is', (_what, href) => {
    expect(inApp(href)).toBeNull();
  });

  it('leaves a page the host does not name, or has not for this document', () => {
    expect(sharedPageHref(`${FLAMINGO}/trust-center`, {})).toBeNull();
    const phone: SharedPageRoutes = { legalDocument: docType => (docType === 'payment' ? null : `/legal/${docType}`) };
    expect(sharedPageHref(`${FLAMINGO}/payment-terms`, phone)).toBeNull();
    expect(sharedPageHref(`${FLAMINGO}/privacy-policy`, phone)).toBe('/legal/privacy');
  });

  it('never climbs out of the docs', () => {
    expect(inApp(`${FLAMINGO}/knowledge-base/%2E%2E%2F%2E%2E%2Fadmin`)).toBe('/help/knowledge-base/admin');
  });

  it('lists the public path of every legal document', () => {
    expect(SHARED_PAGE_PATHS).toEqual(expect.arrayContaining(Object.values(LEGAL_DOCUMENT_PATHS)));
  });
});

it("holds every development list at the section's own address", () => {
  const { roadmap, delivery, releases, onboarding } = OPENFRAME_DEV_SECTIONS;
  expect(
    [roadmap, delivery, releases, onboarding].map(section => sharedPageHref(`${OPENFRAME}${section.href}`, APP)),
  ).toEqual([APP.roadmap, APP.delivery, APP.releases, APP.onboardingGuides]);
});
