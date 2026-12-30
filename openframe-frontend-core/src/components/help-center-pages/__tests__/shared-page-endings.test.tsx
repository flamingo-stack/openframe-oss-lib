/**
 * How every page an app embeds ends. A record's page (a guide, a release, a story) ends with its related content and
 * its FAQ, any other with the page's FAQ, read from the endpoints the host names once. No page passes anything. A host
 * that names none (the hub, which draws them itself) sees nothing twice.
 */
import { render, screen, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { EndpointsRuntimeContext, type EndpointsRuntime } from '../../../contexts/endpoints-runtime-context';
import { PageTopicsProvider } from '../../../contexts/page-topics-context';
import { DocsHubPage } from '../../docs/docs-hub-page';
import { FaqDocumentPage } from '../../faq/faq-document-page';
import { OnboardingGuideDetailView } from '../../onboarding-guides/onboarding-guide-detail-view';
import { ReleaseDetailPage } from '../../shared/product-release/release-detail-page';
import { SecurityStoryCvePage } from '../../shared/security-story/security-story-cve-page';
import { SecurityStoryDetailPage } from '../../shared/security-story/security-story-detail-page';
import { EMPTY_SECURITY_STORY } from '../../shared/security-story/security-story-empty';
import { SecurityStoriesListPage } from '../security-stories-list-page';

const HOST: EndpointsRuntime = {
  announcementsUrl: '/content/api/announcements/active',
  accessCode: { validateUrl: '/v', consumeUrl: '/c' },
  contactUrl: '/content/api/contact',
  faqsUrl: '/content/api/faqs',
  relatedContentUrl: '/content/api/related-content',
};
const HUB: EndpointsRuntime = { ...HOST, faqsUrl: undefined, relatedContentUrl: undefined };

const RECORDS: Record<string, unknown> = {
  '/content/api/onboarding-guides/sso': { id: 'g1', slug: 'sso', title: 'SSO', section: 'Phase 1', step_order: 1 },
  '/content/api/releases/v1': { id: 'r1', slug: 'v1', title: 'V1', version: '1.0.0', content: '' },
  '/content/api/stories/mail': { ...EMPTY_SECURITY_STORY, id: 's1', slug: 'mail', title: 'Mail servers' },
  '/content/api/stories/cves/CVE-2025-1': { cveId: 'CVE-2025-1', stories: [], storyCount: 0, inRecap: [] },
};
const REF = {
  type: 'case_study',
  id: '9',
  slug: 'mear',
  title: 'Mear Technology',
  url: 'https://hub.openframe.ai/case-studies/mear',
  image_url: '/images/cover.png?title=Mear',
  visibility: 'public',
  display_order: 0,
};
const FAQ = { id: 1, question: 'Where should I start?', answer: 'Here.', section: null };

const fetchMock = vi.fn<typeof fetch>();
const asked = (path: string) =>
  fetchMock.mock.calls.map(([url]) => new URL(String(url), 'https://app.test')).filter(url => url.pathname === path);

beforeEach(() => {
  fetchMock.mockReset();
  fetchMock.mockImplementation(input => {
    const { pathname } = new URL(String(input), 'https://app.test');
    if (pathname.endsWith('/related-content')) return Promise.resolve(Response.json({ refs: [REF] }));
    if (pathname.endsWith('/faqs')) return Promise.resolve(Response.json({ faqs: [FAQ] }));
    return Promise.resolve(Response.json(RECORDS[pathname] ?? { data: [], count: 0, items: [], tree: [] }));
  });
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

const show = (page: ReactNode, { host = HOST, path = '/page' } = {}) =>
  render(
    <EndpointsRuntimeContext.Provider value={host}>
      <PageTopicsProvider pathname={path}>{page}</PageTopicsProvider>
    </EndpointsRuntimeContext.Provider>,
  );

const guide = (slot?: ReactNode) => (
  <OnboardingGuideDetailView
    shell={false}
    slug="sso"
    guideEndpoint={slug => `/content/api/onboarding-guides/${slug}`}
    relatedContent={slot}
  />
);
const RECORD_PAGES: Array<[string, string, string, string, ReactNode]> = [
  ['a guide', 'onboarding_guide', 'g1', 'blog_post_existing,case_study,product_release,webinar', guide()],
  [
    'a release',
    'product_release',
    'r1',
    'product_release,blog_post_existing,case_study,webinar,onboarding_guide',
    <ReleaseDetailPage key="r" shell={false} slug="v1" endpoint="/content/api/releases" />,
  ],
  [
    'a security story',
    'security_advisory',
    's1',
    'security_advisory',
    <SecurityStoryDetailPage
      key="s"
      shell={false}
      slug="mail"
      endpoint="/content/api/stories"
      host={{ runInMingo: () => {}, cveHref: id => `/cves/${id}` }}
    />,
  ],
];
const OTHER_PAGES: Array<[string, ReactNode]> = [
  ['the stories list', <SecurityStoriesListPage key="l" shell={false} storiesEndpoint="/content/api/stories" />],
  ['a CVE', <SecurityStoryCvePage key="c" shell={false} cveId="CVE-2025-1" endpoint="/content/api/stories" />],
  [
    'the knowledge base',
    <DocsHubPage
      key="d"
      shell={false}
      sourceId="openframe-docs"
      chatSource="openframe"
      docPath=""
      baseRoute="/kb"
      structureEndpoint="/content/api/docs/sources/docs/structure"
      contentEndpoint="/content/api/docs/sources/docs/content"
      documentTypeRenderers={{ markdown: () => null }}
    />,
  ],
];

describe('a page of an app that names its endpoints ends', () => {
  it.each(RECORD_PAGES)('%s: with its related content and its own FAQ', async (_name, type, id, types, page) => {
    show(page);
    expect(await screen.findByRole('link', { name: 'Mear Technology' })).toBeInTheDocument();
    expect(await screen.findByText('Where should I start?')).toBeInTheDocument();
    const [related, ...more] = asked('/content/api/related-content');
    expect(more).toEqual([]);
    expect(Object.fromEntries(related.searchParams)).toEqual({
      entityType: type,
      entityId: id,
      count: '3',
      sameTypeCount: '10',
      types,
    });
    expect(asked('/content/api/faqs').map(url => Object.fromEntries(url.searchParams))).toEqual([
      { entityType: type, entityId: id, count: '10' },
    ]);
  });

  it.each(OTHER_PAGES)('%s: with the FAQ written for the page', async (_name, page) => {
    show(page, { path: '/knowledge-base' });
    expect(await screen.findByText('Where should I start?')).toBeInTheDocument();
    expect(asked('/content/api/faqs').map(url => url.search)).toEqual(['?topic=%2Fknowledge-base']);
    expect(asked('/content/api/related-content')).toEqual([]);
  });

  it('reads a cover the hub draws itself through the app', async () => {
    show(guide());
    await screen.findByRole('link', { name: 'Mear Technology' });
    expect(document.body.innerHTML).toContain('/content/images/cover.png?title=Mear');
  });
});

describe('a host that draws them itself', () => {
  it.each([...RECORD_PAGES.map(([name, , , , page]) => [name, page] as const), ...OTHER_PAGES])(
    '%s: gets nothing from the library',
    async (_name, page) => {
      show(page, { host: HUB });
      await waitFor(() => expect(fetchMock).toHaveBeenCalled());
      await new Promise(resolve => setTimeout(resolve, 50));
      const urls = fetchMock.mock.calls.map(([url]) => String(url));
      expect(urls.filter(url => /faqs|related-content/.test(url))).toEqual([]);
    },
  );

  it("keeps the page's place for what it passes", async () => {
    show(guide(<p>From the host</p>));
    await screen.findByRole('heading', { name: 'SSO' });
    expect(screen.getByText('From the host')).toBeInTheDocument();
    expect(asked('/content/api/related-content')).toEqual([]);
  });
});

it('the FAQs page lists every question of the site, not the ones written for its own address', async () => {
  show(<FaqDocumentPage shell={false} />, { path: '/faqs' });
  expect(await screen.findByText('Where should I start?')).toBeInTheDocument();
  expect(asked('/content/api/faqs').map(url => url.search)).toEqual(['']);
});
