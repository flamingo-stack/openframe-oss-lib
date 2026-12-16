import { render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { SecurityStoryCve } from '../../../../types/security-story';
import { cvePageSubtitle, cvePageTitle, cveSoftware } from '../../../../utils/security-story-cve-copy';
import {
  normalizeCveId,
  nvdCveUrl,
  SECURITY_STORY_CVE_BASE_PATH,
  securityStoryCvePath,
} from '../../../../utils/security-story-url';
import { LoadingScope } from '../../../ui/loading-scope';
import { SecurityStoryCvePage } from '../security-story-cve-page';
import { StoryItDetails } from '../security-story-it-details';
import { STORY as STORY_FIXTURE } from './fixtures';

const STORY = {
  cveIds: ['CVE-2025-53770', 'CVE-2025-53771'],
  itDetails: [{ label: 'Fix', value: 'The July 2025 update' }],
};

describe('a story CVE ids', () => {
  it('link to the host CVE pages when the host serves them', () => {
    render(<StoryItDetails story={STORY} cveBasePath={SECURITY_STORY_CVE_BASE_PATH} />);
    expect(screen.getByRole('link', { name: 'CVE-2025-53770' })).toHaveAttribute('href', '/cves/CVE-2025-53770');
    expect(screen.getByRole('link', { name: 'CVE-2025-53771' })).toHaveAttribute('href', '/cves/CVE-2025-53771');
    expect(screen.getByText('The July 2025 update')).toBeInTheDocument();
  });

  it('stay plain text on a host with no CVE pages', () => {
    render(<StoryItDetails story={STORY} />);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    expect(screen.getByText('CVE-2025-53770, CVE-2025-53771')).toBeInTheDocument();
  });
});

describe('CVE addresses', () => {
  it('spell a CVE id one way and refuse anything else', () => {
    expect(normalizeCveId(' cve-2025-53770 ')).toBe('CVE-2025-53770');
    expect(normalizeCveId('CVE-2025-123456')).toBe('CVE-2025-123456');
    expect(normalizeCveId('CVE-25-1')).toBeNull();
    expect(normalizeCveId('../etc')).toBeNull();
    expect(normalizeCveId(null)).toBeNull();
  });

  it('name the CVE page and its NVD entry', () => {
    expect(securityStoryCvePath('CVE-2025-53770')).toBe('/cves/CVE-2025-53770');
    expect(securityStoryCvePath('CVE-2025-53770', '/security/cves')).toBe('/security/cves/CVE-2025-53770');
    expect(nvdCveUrl('CVE-2025-53770')).toBe('https://nvd.nist.gov/vuln/detail/CVE-2025-53770');
  });
});

const LISTING = {
  list: 'CISA',
  name: 'Microsoft SharePoint Deserialization of Untrusted Data Vulnerability',
  vendor: 'Microsoft',
  product: 'SharePoint',
  summary: 'Microsoft SharePoint Server on-premises contains a deserialization of untrusted data vulnerability.',
  addedAt: '2025-07-20T00:00:00.000Z',
  url: 'https://www.cisa.gov/known-exploited-vulnerabilities-catalog?search_api_fulltext=CVE-2025-53770',
};
const CVE_PAGE: SecurityStoryCve = {
  cveId: 'CVE-2025-53770',
  listings: [LISTING],
  stories: [STORY_FIXTURE],
  storyCount: 1,
  inRecap: [STORY_FIXTURE.id],
};

describe('a CVE page in words', () => {
  it('names the software and says what it means for a business when a list names it', () => {
    expect(cveSoftware(CVE_PAGE)).toBe('Microsoft SharePoint');
    expect(cvePageTitle(CVE_PAGE)).toBe('CVE-2025-53770 in Microsoft SharePoint: what it means for your business');
    expect(cvePageSubtitle(CVE_PAGE)).toBe(
      'A security flaw in Microsoft SharePoint that criminals are using in attacks. Our story says whether it affects you and what to do.',
    );
  });

  it("names the stories' software when no list names the flaw, and never says criminals use it", () => {
    const page = {
      cveId: 'CVE-2026-1234',
      listings: [],
      storyCount: 2,
      stories: [{ ...STORY_FIXTURE, softwareNames: ['GeoServer'] }],
    };
    expect(cvePageTitle(page)).toBe('CVE-2026-1234 in GeoServer: what it means for your business');
    expect(cvePageSubtitle(page)).toBe(
      'A security flaw in GeoServer. Our 2 stories say whether it affects you and what to do.',
    );
    expect(cvePageSubtitle({ listings: [], storyCount: 1 })).toBe(
      'A security flaw. Our story says whether it affects you and what to do.',
    );
  });
});

describe('SecurityStoryCvePage', () => {
  const fetchMock = vi.fn<typeof fetch>();
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
  });
  afterEach(() => vi.unstubAllGlobals());

  it('draws a seeded page without a request: the title line, the official records and the story', () => {
    render(<SecurityStoryCvePage initialData={CVE_PAGE} recapHref="/recap" />);
    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('CVE-2025-53770');
    expect(screen.getByText(cvePageSubtitle(CVE_PAGE))).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'CVE-2025-53770 in the National Vulnerability Database' })).toHaveAttribute(
      'href',
      'https://nvd.nist.gov/vuln/detail/CVE-2025-53770',
    );
    expect(screen.getByRole('link', { name: 'Jul 20, 2025' })).toHaveAttribute('href', LISTING.url);
    expect(screen.getByText('Microsoft SharePoint')).toBeInTheDocument();
    expect(screen.getByText(LISTING.summary)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: STORY_FIXTURE.title })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'recap' })).toHaveAttribute('href', '/recap');
  });

  it('says nothing of a recap on a host that has none', () => {
    render(<SecurityStoryCvePage initialData={CVE_PAGE} />);
    expect(screen.queryByText(/recap/)).not.toBeInTheDocument();
  });

  it("reads its own data from the host's story API", async () => {
    fetchMock.mockResolvedValue(
      new Response(JSON.stringify(CVE_PAGE), { status: 200, headers: { 'content-type': 'application/json' } }),
    );
    render(<SecurityStoryCvePage cveId="CVE-2025-53770" endpoint="/content/api/stories" />);
    expect(await screen.findByText(cvePageSubtitle(CVE_PAGE))).toBeInTheDocument();
    expect(String(fetchMock.mock.calls[0][0])).toBe('/content/api/stories/cves/CVE-2025-53770');
  });

  it('says no story covers a CVE it cannot read', async () => {
    fetchMock.mockResolvedValue(new Response('{}', { status: 404 }));
    render(<SecurityStoryCvePage cveId="CVE-2025-1" />);
    expect(await screen.findByText('No story covers this CVE')).toBeInTheDocument();
  });

  it('is its skeleton in a loading scope', () => {
    render(
      <LoadingScope>
        <SecurityStoryCvePage initialData={CVE_PAGE} />
      </LoadingScope>,
    );
    expect(screen.queryByText(STORY_FIXTURE.title)).not.toBeInTheDocument();
    expect(screen.queryByText(LISTING.summary)).not.toBeInTheDocument();
  });
});
