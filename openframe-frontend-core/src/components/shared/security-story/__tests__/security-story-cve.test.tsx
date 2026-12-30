import { render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { SecurityStoryCve, SecurityStoryCveRecord, SecurityStoryCveWords } from '../../../../types/security-story';
import {
  cveSsvcLines,
  cvssBand,
  cvssScorer,
  cvssScoreText,
  epssPercentText,
  epssRankText,
} from '../../../../utils/security-story-cve-copy';
import {
  normalizeCveId,
  cveRecordUrl,
  cweUrl,
  nvdCveUrl,
  SECURITY_STORY_CVE_BASE_PATH,
  securityStoryCvePath,
} from '../../../../utils/security-story-url';
import { LoadingScope } from '../../../ui/loading-scope';
import { CVE_NO_STORY_LINE, SecurityStoryCvePage } from '../security-story-cve-page';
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

  it('link to the address the host spells itself', () => {
    render(<StoryItDetails story={STORY} cveHref={id => `/security/cve?id=${id}`} />);
    expect(screen.getByRole('link', { name: 'CVE-2025-53770' })).toHaveAttribute(
      'href',
      '/security/cve?id=CVE-2025-53770',
    );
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
  dueDate: '2025-07-21',
  ransomware: true,
  status: 'listed' as const,
  removedAt: null,
};
const RECORD: SecurityStoryCveRecord = {
  state: 'published',
  publishedAt: '2025-07-20T01:00:00.000Z',
  updatedAt: '2025-07-22T01:00:00.000Z',
  assigner: 'microsoft',
  description: 'Deserialization of untrusted data in on-premises Microsoft Office SharePoint Server.',
  cvss: [
    {
      version: '3.1',
      score: 9.8,
      severity: 'CRITICAL',
      vector: 'CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H',
      source: 'microsoft',
      byAssigner: true,
    },
  ],
  ssvc: { exploitation: 'active', automatable: 'yes', technicalImpact: 'total' },
  weaknesses: [{ id: 'CWE-502', name: 'Deserialization of Untrusted Data' }],
  affected: [
    {
      vendor: 'Microsoft',
      product: 'Microsoft SharePoint Server Subscription Edition',
      ranges: [{ from: '16.0.0', before: '16.0.18526.20508', through: null }],
      versions: [],
    },
  ],
  references: [
    { url: 'https://msrc.microsoft.com/update-guide/vulnerability/CVE-2025-53770', name: null, vendorAdvisory: true },
  ],
};
/** The words the server sends while no editor has written for the page. */
const WORDS: SecurityStoryCveWords = {
  title: 'CVE-2025-53770 in SharePoint Server: who is affected',
  description: 'A critical security flaw in SharePoint Server.',
  heading: 'CVE-2025-53770',
  lead: 'A critical security flaw in SharePoint Server. Our story says whether it affects you and what to do.',
  software: 'SharePoint Server',
  assigner: 'Microsoft',
  fix: null,
  affected: ['Microsoft SharePoint Server Subscription Edition: 16.0.0 to before 16.0.18526.20508'],
  fixedIn: [],
  notAffected: null,
  advisories: RECORD.references,
  lastChecked: null,
};
const CVE_PAGE: SecurityStoryCve = {
  cveId: 'CVE-2025-53770',
  words: WORDS,
  listings: [LISTING],
  stories: [STORY_FIXTURE],
  storyCount: 1,
  inRecap: [STORY_FIXTURE.id],
  record: RECORD,
  epss: { score: 0.86, percentile: 0.993, date: '2025-07-23' },
  nvd: null,
};

describe("a CVE's figures in words", () => {
  it("bands a score as CVSS does, the record's own rating first", () => {
    expect(cvssBand({ score: 9.8, severity: null, version: '3.1' })).toBe('critical');
    expect(cvssBand({ score: 7.5, severity: null, version: '3.1' })).toBe('high');
    expect(cvssBand({ score: 9.8, severity: null, version: '2.0' })).toBe('high');
    expect(cvssBand({ score: 6.5, severity: 'MEDIUM', version: '3.1' })).toBe('medium');
    expect(cvssBand({ score: 0, severity: null, version: '4.0' })).toBe('none');
    expect(cvssScoreText(10)).toBe('10.0');
  });

  it('words the chance of attack and its rank', () => {
    expect(epssPercentText(0.553)).toBe('55%');
    expect(epssPercentText(0.004)).toBe('under 1%');
    expect(epssPercentText(0.9997)).toBe('over 99%');
    expect(epssRankText({ score: 0.94, percentile: 1, date: null })).toBe('higher than 99% of scored flaws');
    expect(epssRankText({ score: 0.5, percentile: 0.9906, date: null })).toBe('higher than 99% of scored flaws');
    // The lower half says its rank too, and the very lowest never reads "higher than 0%".
    expect(epssRankText({ score: 0.001, percentile: 0.2, date: null })).toBe('higher than 20% of scored flaws');
    expect(epssRankText({ score: 0.0001, percentile: 0.004, date: null })).toBe('among the lowest 1% of scored flaws');
  });

  it("words CISA's assessment and who scored a flaw", () => {
    expect(cveSsvcLines(RECORD.ssvc)).toEqual([
      'Being used in attacks',
      'Attackers can run it at scale, with no one at the keyboard',
      'Full control of the affected system',
    ]);
    const [own] = RECORD.cvss;
    expect(cvssScorer(own, 'Microsoft')).toBe('Microsoft');
    expect(cvssScorer(own, null)).toBe('microsoft');
    expect(cvssScorer({ ...own, source: 'CISA-ADP', byAssigner: false }, 'Microsoft')).toBe('CISA');
    expect(cvssScorer({ ...own, source: 'NVD', byAssigner: false }, 'Microsoft')).toBe('NVD');
    expect(cweUrl('CWE-502')).toBe('https://cwe.mitre.org/data/definitions/502.html');
    expect(cveRecordUrl('CVE-2025-53770')).toBe('https://www.cve.org/CVERecord?id=CVE-2025-53770');
  });
});

const WRITTEN_WORDS = {
  ...WORDS,
  heading: 'CVE-2025-53770 in Microsoft SharePoint',
  lead: 'An outsider can take over the server.',
  fix: 'Install the July 2025 update.',
  affected: ['Every version older than the fixed ones'],
  fixedIn: ['SharePoint 2019: build 16.0.10417', 'SharePoint 2016: build 16.0.5513'],
  notAffected: 'SharePoint Online.',
  advisories: [{ url: 'https://example.com/notice', name: null, vendorAdvisory: false }, ...RECORD.references],
  lastChecked: '2026-12-23T18:00:00.000Z',
};
const WRITTEN: SecurityStoryCve = { ...CVE_PAGE, words: WRITTEN_WORDS };

describe('a CVE page and the words the server sends', () => {
  it('draws them as they are, in the order a reader needs them', () => {
    const { container } = render(<SecurityStoryCvePage initialData={WRITTEN} />);
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(WRITTEN_WORDS.heading);
    const said = container.textContent ?? '';
    const places = [
      WRITTEN_WORDS.heading,
      WRITTEN_WORDS.lead,
      `Fix: ${WRITTEN_WORDS.fix}`,
      'How serious it is',
      'Who this affects',
      WRITTEN_WORDS.affected[0],
      'Fixed in',
      WRITTEN_WORDS.fixedIn[0],
      WRITTEN_WORDS.fixedIn[1],
      WRITTEN_WORDS.notAffected,
      'example.com · notice',
      'msrc.microsoft.com · CVE-2025-53770',
      'The story about it',
      'In-depth technical details',
      'Last checked Dec 23, 2026',
    ].map(words => said.indexOf(words));
    expect(places).toEqual([...places].sort((a, b) => a - b));
    expect(places[0]).toBeGreaterThanOrEqual(0);
    // The record's own versions are never worked out here.
    expect(said).not.toContain('16.0.18526.20508');
  });

  it('shows no date and no empty block for a part nobody wrote', () => {
    render(<SecurityStoryCvePage initialData={CVE_PAGE} />);
    for (const words of [/Last checked/, /Fix:/, 'Fixed in', 'Who is not affected'])
      expect(screen.queryByText(words)).toBeNull();
  });

  it('draws the figures of a page whose hub sends no words yet', () => {
    const { words: _words, ...older } = CVE_PAGE;
    render(<SecurityStoryCvePage initialData={older as SecurityStoryCve} />);
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('CVE-2025-53770');
    expect(screen.getByText('Critical 9.8')).toBeInTheDocument();
  });

  it("leads with the host's trail, and draws none on a host that gives none", () => {
    const trail = [
      { label: 'Home', href: '/' },
      { label: 'CVEs', href: '/cves' },
    ];
    const { unmount } = render(<SecurityStoryCvePage initialData={WRITTEN} breadcrumbs={trail} />);
    const nav = screen.getByRole('navigation', { name: 'breadcrumb' });
    expect(within(nav).getByRole('link', { name: 'CVEs' })).toHaveAttribute('href', '/cves');
    expect(within(nav).getByText('CVE-2025-53770')).toHaveAttribute('aria-current', 'page');
    unmount();
    render(<SecurityStoryCvePage initialData={WRITTEN} />);
    expect(screen.queryByRole('navigation', { name: 'breadcrumb' })).toBeNull();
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
    expect(screen.getByText(WORDS.lead)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'The National Vulnerability Database' })).toHaveAttribute(
      'href',
      'https://nvd.nist.gov/vuln/detail/CVE-2025-53770',
    );
    expect(screen.getByRole('link', { name: 'CVE-2025-53770 on cve.org' })).toHaveAttribute(
      'href',
      'https://www.cve.org/CVERecord?id=CVE-2025-53770',
    );
    expect(screen.getByRole('link', { name: 'Jul 20, 2025' })).toHaveAttribute('href', LISTING.url);
    // How serious it is: the three figures.
    // A figure draws its number large and its words smaller (`SecurityStoryFigureValue`): the headline reads as one line.
    expect(screen.getByText((_, el) => el?.tagName === 'B' && el.textContent === '9.8 of 10')).toBeInTheDocument();
    expect(screen.getByText('Critical: how bad an attack on it could be')).toBeInTheDocument();
    expect(screen.getByText('Scored by Microsoft')).toBeInTheDocument();
    // The band in the header, coloured as the urgency badge: the loud one for a critical flaw.
    expect(screen.getByText('Critical 9.8')).toBeInTheDocument();
    expect(screen.getByText('CISA has listed it as used in attacks since Jul 20, 2025')).toBeInTheDocument();
    expect(screen.getByText('86%')).toBeInTheDocument();
    // The rank is named before its meter, which a screen reader reads as the rank.
    const meter = screen.getByRole('img', { name: 'higher than 99% of scored flaws' });
    const title = screen.getByText('Compared with other scored flaws');
    const rank = screen.getByText('Higher than 99% of them');
    expect(title).toHaveClass('border-t');
    expect(title.compareDocumentPosition(meter)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    expect(meter.compareDocumentPosition(rank)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    expect(screen.getByRole('heading', { name: /Who this affects/ })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /In-depth technical details/ })).toBeInTheDocument();
    // The record's facts.
    expect(
      screen.getByText('Microsoft SharePoint Server Subscription Edition: 16.0.0 to before 16.0.18526.20508'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'CWE-502: Deserialization of Untrusted Data' })).toHaveAttribute(
      'href',
      'https://cwe.mitre.org/data/definitions/502.html',
    );
    expect(screen.getByText('Being used in attacks')).toBeInTheDocument();
    // CISA's deadline is a technical fact, not a figure tile.
    expect(screen.queryByText('Fix deadline')).toBeNull();
    expect(screen.getByText("CISA's fix deadline for US federal agencies")).toBeInTheDocument();
    expect(screen.getByText('Jul 21, 2025')).toBeInTheDocument();
    expect(screen.getByText('Yes, CISA says ransomware campaigns use it')).toBeInTheDocument();
    expect(screen.getByText(/CVSS 3\.1 9\.8 \(microsoft\) CVSS:3\.1\/AV:N/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'msrc.microsoft.com · CVE-2025-53770' })).toHaveAttribute(
      'href',
      RECORD.references[0].url,
    );
    expect(screen.getByText(LISTING.summary)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: STORY_FIXTURE.title })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'recap' })).toHaveAttribute('href', '/recap');
  });

  it('says a figure is not known yet when the record or the score is missing', () => {
    render(<SecurityStoryCvePage initialData={{ ...CVE_PAGE, listings: [], record: null, epss: null }} />);
    expect(screen.getAllByText('Not scored yet')).toHaveLength(2);
    expect(screen.getByText('Not known')).toBeInTheDocument();
    expect(screen.getByText('No list of exploited flaws names it')).toBeInTheDocument();
  });

  it.each([
    [0.2, 'Higher than 20% of them'],
    [0.004, 'Among the lowest 1% of them'],
  ])('says the rank of a flaw in the lower half too (%s)', (percentile, words) => {
    render(<SecurityStoryCvePage initialData={{ ...CVE_PAGE, epss: { score: 0.001, percentile, date: null } }} />);
    expect(screen.getByText(words)).toBeInTheDocument();
  });

  it("draws the host's slot (its FAQ) inside the article", () => {
    render(<SecurityStoryCvePage initialData={CVE_PAGE} relatedContent={<p>The page's questions</p>} />);
    expect(within(screen.getAllByRole('article')[0]).getByText("The page's questions")).toBeInTheDocument();
  });

  it('says so where the stories would be when no story covers the CVE', () => {
    render(
      <SecurityStoryCvePage
        initialData={{ ...CVE_PAGE, stories: [], storyCount: 0, inRecap: [] }}
        recapHref="/recap"
      />,
    );
    expect(screen.getByText(CVE_NO_STORY_LINE)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'recap' })).toBeNull();
    expect(screen.queryByText(/0 stories/)).toBeNull();
  });

  it('keeps a listing its list removed, says so, and no longer counts it as attacks', () => {
    const removed = { ...LISTING, status: 'removed' as const, removedAt: '2025-08-01T00:00:00.000Z' };
    const record = { ...RECORD, ssvc: null };
    render(<SecurityStoryCvePage initialData={{ ...CVE_PAGE, listings: [removed], record }} />);
    expect(screen.getByText('Not known')).toBeInTheDocument();
    expect(screen.getByText('CISA removed it from its list on Aug 1, 2025')).toBeInTheDocument();
    expect(screen.getByText(/, removed Aug 1, 2025/)).toBeInTheDocument();
    expect(screen.queryByText("CISA's fix deadline for US federal agencies")).toBeNull();
  });

  it("leads with NVD's own score when the record has none, and shows each source's status", () => {
    const nvd = {
      status: 'Analyzed',
      lastModified: '2025-07-25T00:00:00.000',
      cvss: [{ version: '3.1' as const, score: 7.5, severity: 'HIGH', vector: null, source: 'NVD', byAssigner: false }],
      weaknesses: [{ id: 'CWE-20', name: null }],
    };
    render(<SecurityStoryCvePage initialData={{ ...CVE_PAGE, record: { ...RECORD, cvss: [] }, nvd }} />);
    expect(screen.getByText((_, el) => el?.tagName === 'B' && el.textContent === '7.5 of 10')).toBeInTheDocument();
    expect(screen.getByText('Scored by NVD')).toBeInTheDocument();
    expect(screen.getByText('High 7.5')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Analyzed' })).toHaveAttribute(
      'href',
      'https://nvd.nist.gov/vuln/detail/CVE-2025-53770',
    );
    expect(screen.getByText('Published')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'CWE-20' })).toBeInTheDocument();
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
    expect(await screen.findByText(WORDS.lead)).toBeInTheDocument();
    expect(String(fetchMock.mock.calls[0][0])).toBe('/content/api/stories/cves/CVE-2025-53770');
  });

  it('says no story covers a CVE it cannot read', async () => {
    fetchMock.mockResolvedValue(new Response('{}', { status: 404 }));
    render(<SecurityStoryCvePage cveId="CVE-2025-1" />);
    expect(await screen.findByText('We could not find this CVE')).toBeInTheDocument();
  });

  it('is its skeleton in a loading scope', () => {
    render(
      <LoadingScope>
        <SecurityStoryCvePage initialData={CVE_PAGE} />
      </LoadingScope>,
    );
    expect(screen.queryByText(STORY_FIXTURE.title)).not.toBeInTheDocument();
    expect(screen.queryByText(LISTING.summary)).not.toBeInTheDocument();
    // The line that makes this tile the tallest is there while loading, so the row does not grow.
    expect(screen.getByText('Compared with other scored flaws')).toBeInTheDocument();
  });
});
