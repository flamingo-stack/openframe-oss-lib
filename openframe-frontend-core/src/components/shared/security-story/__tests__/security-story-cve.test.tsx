import { render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { SecurityStoryCve, SecurityStoryCveRecord, SecurityStoryCveText } from '../../../../types/security-story';
import {
  affectedProductName,
  affectedVersionsText,
  cveAffectedLines,
  cveAssignerName,
  cveFixedVersions,
  cvePageDescription,
  cvePageHeading,
  cvePageLead,
  cvePageSubtitle,
  cvePageTitle,
  cveSoftware,
  cveSsvcLines,
  cvssBand,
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
const CVE_PAGE: SecurityStoryCve = {
  cveId: 'CVE-2025-53770',
  listings: [LISTING],
  stories: [STORY_FIXTURE],
  storyCount: 1,
  inRecap: [STORY_FIXTURE.id],
  record: RECORD,
  epss: { score: 0.86, percentile: 0.993, date: '2025-07-23' },
  nvd: null,
};

describe('a CVE page in words', () => {
  it("names the software as the CVE's story does, before the exploited-flaws list's official name", () => {
    expect(cveSoftware(CVE_PAGE)).toBe('SharePoint Server');
    expect(cveSoftware({ ...CVE_PAGE, stories: [] })).toBe('Microsoft SharePoint');
    expect(cvePageTitle(CVE_PAGE)).toBe('CVE-2025-53770 in SharePoint Server: who is affected');
    expect(cvePageSubtitle(CVE_PAGE)).toBe(
      'A critical security flaw in SharePoint Server that is being used in attacks. Our story says whether it affects you and what to do.',
    );
  });

  it("names the stories' software when no list names the flaw, and never says it is used in attacks", () => {
    const page = {
      cveId: 'CVE-2026-1234',
      listings: [],
      storyCount: 2,
      stories: [{ ...STORY_FIXTURE, softwareNames: ['GeoServer'] }],
    };
    expect(cvePageTitle(page)).toBe('CVE-2026-1234 in GeoServer: who is affected');
    expect(cvePageSubtitle(page)).toBe(
      'A security flaw in GeoServer. Our 2 stories say whether it affects you and what to do.',
    );
    // A CVE no story covers (a page reached from an OpenFrame tenant's CVE list): its record names the software.
    const uncovered = { cveId: 'CVE-2026-1', listings: [], storyCount: 0, stories: [], record: RECORD };
    expect(cveSoftware(uncovered)).toBe('Microsoft SharePoint Server Subscription Edition');
    expect(cvePageSubtitle(uncovered)).toBe(
      'A critical security flaw in Microsoft SharePoint Server Subscription Edition that is being used in attacks. We have not written a story about it yet.',
    );
    expect(cvePageSubtitle({ listings: [], storyCount: 1 })).toBe(
      'A security flaw. Our story says whether it affects you and what to do.',
    );
  });
});

describe('the name of a CVE whose story is about several products', () => {
  const affected = (...products: string[]) => ({
    ...RECORD,
    affected: products.map(product => ({ vendor: 'VMware', product, ranges: [], versions: [] })),
  });
  const VMWARE = {
    cveId: 'CVE-2026-149557',
    listings: [],
    stories: [
      {
        ...STORY_FIXTURE,
        softwareNames: ['VMware ESX', 'VMware vCenter', 'VMware Workstation', 'VMware Fusion', 'VMware Remote Console'],
      },
    ],
  };

  it('names only the products its own record lists, their maker once', () => {
    expect(cveSoftware({ ...VMWARE, record: affected('VMware Fusion', 'VMware Workstation') })).toBe(
      'VMware Workstation and Fusion',
    );
    expect(
      cveSoftware({
        ...VMWARE,
        record: affected('VMware Cloud Foundation (ESX)', 'VMware ESX', 'VMware Fusion', 'VMware Workstation'),
      }),
    ).toBe('VMware ESX, Workstation and Fusion');
    expect(cveSoftware({ ...VMWARE, record: affected('VMware vCenter') })).toBe('VMware vCenter');
  });

  it("reads past a maker the record keeps apart and a product's version", () => {
    const mitel = {
      ...VMWARE,
      stories: [{ ...STORY_FIXTURE, softwareNames: ['Mitel MiCollab', 'Mitel MiVoice Business'] }],
    };
    const record = { ...RECORD, affected: [{ vendor: 'Mitel', product: 'MiCollab', ranges: [], versions: [] }] };
    expect(cveSoftware({ ...mitel, record })).toBe('Mitel MiCollab');
    const iis = {
      ...VMWARE,
      stories: [{ ...STORY_FIXTURE, softwareNames: ['Microsoft IIS', 'Microsoft .NET Framework (ASP.NET)'] }],
    };
    const dotnet = {
      ...RECORD,
      affected: [{ vendor: 'Microsoft', product: 'Microsoft .NET Framework 4.8', ranges: [], versions: [] }],
    };
    expect(cveSoftware({ ...iis, record: dotnet })).toBe('Microsoft .NET Framework (ASP.NET)');
  });

  it('names no product when nothing says which one the flaw is in', () => {
    expect(cveSoftware(VMWARE)).toBeNull();
    expect(cvePageTitle(VMWARE)).toBe('CVE-2026-149557: who is affected');
  });

  /** A CVE whose one story is about these products, all of them in its record. */
  const about = (...softwareNames: string[]) => ({
    ...VMWARE,
    stories: [{ ...STORY_FIXTURE, softwareNames }],
    record: affected(...softwareNames),
  });

  it('drops the ending when the title would pass 60 characters', () => {
    expect(cvePageTitle(about('VMware ESX', 'VMware Workstation', 'VMware Fusion'))).toBe(
      'CVE-2026-149557 in VMware ESX, Workstation and Fusion',
    );
    // 60 exactly still carries it.
    expect(cvePageTitle(about('Microsoft .NET Framework'))).toHaveLength(60);
  });

  it("finds a product its record names by the words of the story's abbreviation, and titles it by that", () => {
    const cisco = {
      ...VMWARE,
      cveId: 'CVE-2026-131524',
      stories: [
        {
          ...STORY_FIXTURE,
          softwareNames: ['Cisco Secure Firewall ASA', 'Cisco Secure Firewall Threat Defense (FTD)'],
        },
      ],
      record: {
        ...RECORD,
        affected: [
          'Cisco Secure Firewall Adaptive Security Appliance (ASA) Software',
          'Cisco Secure Firewall Threat Defense (FTD) Software',
        ].map(product => ({ vendor: 'Cisco', product, ranges: [], versions: [] })),
      },
    };
    expect(cveSoftware(cisco)).toBe('Cisco Secure Firewall ASA and Threat Defense (FTD)');
    expect(cvePageTitle(cisco)).toBe('CVE-2026-131524 in Cisco Secure Firewall ASA and FTD');
  });

  it('says software too long for the title shorter: without brackets, then its first products', () => {
    expect(cvePageTitle(about('Microsoft .NET Framework (ASP.NET)'))).toBe(
      'CVE-2026-149557 in Microsoft .NET Framework: who is affected',
    );
    expect(cvePageTitle(about('VMware Workstation', 'VMware Fusion', 'VMware Remote Console'))).toBe(
      'CVE-2026-149557 in VMware Workstation, Fusion and more',
    );
    expect(cvePageTitle(about('Mitel MiCollab', 'Mitel MiVoice Business Solution Virtual Instance'))).toBe(
      'CVE-2026-149557 in Mitel MiCollab and more: who is affected',
    );
    // The page itself still names them all.
    expect(cveSoftware(about('VMware Workstation', 'VMware Fusion', 'VMware Remote Console'))).toBe(
      'VMware Workstation, Fusion and Remote Console',
    );
  });

  it('names no software in the title when even one name is too long', () => {
    expect(cvePageTitle(about('A product whose own name alone is longer than any title may be'))).toBe(
      'CVE-2026-149557: who is affected',
    );
  });
});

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
    expect(epssRankText({ score: 0.001, percentile: 0.2, date: null })).toBeNull();
  });

  it("words CISA's assessment and the affected versions", () => {
    expect(cveSsvcLines(RECORD.ssvc)).toEqual([
      'Being used in attacks',
      'Attackers can run it at scale, with no one at the keyboard',
      'Full control of the affected system',
    ]);
    expect(
      affectedVersionsText({
        vendor: 'Drupal',
        product: 'Drupal core',
        ranges: [
          { from: '0.0.0', before: '10.6.23', through: null },
          { from: '11.0.0', before: '11.3.23', through: null },
        ],
        versions: [],
      }),
    ).toBe('before 10.6.23, 11.0.0 to before 11.3.23');
    expect(
      affectedVersionsText({ vendor: 'Cisco', product: 'Secure Email', ranges: [], versions: ['1', '2', '3', '4'] }),
    ).toBe('4 listed versions');
    expect(affectedProductName({ vendor: 'Cisco', product: 'Cisco Secure Email', ranges: [], versions: [] })).toBe(
      'Cisco Secure Email',
    );
    expect(affectedProductName({ vendor: 'Drupal', product: 'core', ranges: [], versions: [] })).toBe('Drupal core');
    expect(cveAssignerName(RECORD)).toBe('Microsoft');
    expect(cveAssignerName({ ...RECORD, assigner: 'GitHub_M' })).toBe('GitHub_M, which assigned the CVE');
    expect(cweUrl('CWE-502')).toBe('https://cwe.mitre.org/data/definitions/502.html');
    expect(cveRecordUrl('CVE-2025-53770')).toBe('https://www.cve.org/CVERecord?id=CVE-2025-53770');
  });
});

describe('the versions a CVE affects', () => {
  const product = (ranges: Array<[string | null, string | null, string?]>, versions: string[] = []) => ({
    vendor: 'VMware',
    product: 'VMware vCenter',
    ranges: ranges.map(([from, before, through]) => ({ from, before, through: through ?? null })),
    versions,
  });

  it('are named oldest first, whatever order the record has them in', () => {
    expect(
      affectedVersionsText(
        product([
          ['10.2.0', '10.2.4'],
          ['9.1.0', '9.1.9'],
          ['0', '8.0.1'],
        ]),
      ),
    ).toBe('before 8.0.1, 9.1.0 to before 9.1.9, 10.2.0 to before 10.2.4');
    // A wildcard is its branch's first version; a single version stands among the ranges.
    expect(
      affectedVersionsText(
        product(
          [
            ['9.1.x.x', '9.1.2.0100'],
            ['8.0', '8.0 U3n'],
          ],
          ['9.0.x.x'],
        ),
      ),
    ).toBe('8.0 to before 8.0 U3n, 9.0.x.x, 9.1.x.x to before 9.1.2.0100');
    expect(
      affectedVersionsText(
        product([
          [null, '15.84.7'],
          ['0', '15.84.325'],
          ['0', '15.84.2'],
        ]),
      ),
    ).toBe('before 15.84.2, before 15.84.7, before 15.84.325');
  });

  it('stay in the order of the record when a start is not a plain version', () => {
    expect(
      affectedVersionsText(
        product([
          ['26H1', '26H2'],
          ['17.0', '17.6'],
        ]),
      ),
    ).toBe('26H1 to before 26H2, 17.0 to before 17.6');
    // Named releases all start open: nothing says which is older.
    expect(
      affectedVersionsText(
        product([
          ['0', 'Zurich Patch 12'],
          ['0', 'Australia Patch 5a'],
        ]),
      ),
    ).toBe('before Zurich Patch 12, before Australia Patch 5a');
  });

  it('leave out a range that ends below its start', () => {
    expect(affectedVersionsText(product([['3.5.0', '2.0.50727.9192']]))).toBeNull();
    expect(affectedVersionsText(product([['4.8', null, '4.7.2']]))).toBeNull();
    expect(affectedVersionsText(product([['4.8', null, '4.8']]))).toBe('4.8 through 4.8');
    expect(affectedVersionsText(product([['9.1.2', '9.1.x']]))).toBe('9.1.2 to before 9.1.x');
  });

  it('are one line a product, however often the record lists it, and never name the maker twice', () => {
    const record = {
      ...RECORD,
      affected: [
        { ...product([['0', '15.84.7']]), vendor: 'TeamViewer', product: 'Host' },
        { ...product([['0', '15.84.2']]), vendor: 'TeamViewer', product: 'Host' },
        { ...product([['8.2.*', '8.2.35']]), vendor: 'PHP Group', product: 'PHP' },
        { ...product([]), vendor: 'SAP_SE', product: 'SAP NetWeaver' },
        { ...product([]), vendor: 'nodejs', product: 'node' },
      ],
    };
    expect(cveAffectedLines({ listings: [], record })).toEqual([
      'TeamViewer Host: before 15.84.2, before 15.84.7',
      'PHP: 8.2.* to before 8.2.35',
      'SAP NetWeaver',
      'node',
    ]);
    const listed = { ...LISTING, vendor: 'ServiceNow', product: 'ServiceNow AI Platform' };
    expect(cveSoftware({ listings: [listed] })).toBe('ServiceNow AI Platform');
    expect(cveSoftware({ listings: [{ ...LISTING, vendor: 'Grafana', product: 'Grafana' }] })).toBe('Grafana');
    expect(cveAffectedLines({ listings: [], record: null })).toEqual([]);
  });

  it('say which versions fix it: where each affected range ends', () => {
    const nextJs = product([
      ['15.0.0', '15.2.3'],
      ['12.0.0', '12.3.5'],
      ['3.5.0', '2.0.50727'],
      ['11.0.0', null, '11.9'],
    ]);
    const record = {
      ...RECORD,
      affected: [
        { ...nextJs, vendor: 'Vercel', product: 'Next.js' },
        { ...product([]), product: 'Fusion' },
      ],
    };
    expect(cveFixedVersions(record)).toEqual(['Vercel Next.js 12.3.5', 'Vercel Next.js 15.2.3']);
    expect(cveFixedVersions(null)).toEqual([]);
  });
});

const TEXT: SecurityStoryCveText = {
  heading: 'CVE-2025-53770 in Microsoft SharePoint',
  summary: 'An outsider can take over the server.',
  fix: 'Install the July 2025 update.',
  affected: 'Every version older than the fixed ones',
  fixedIn: ['SharePoint 2019: build 16.0.10417', 'SharePoint 2016: build 16.0.5513'],
  notAffected: 'SharePoint Online.',
  description: 'CVE-2025-53770 affects SharePoint Server.',
  source: 'https://example.com/notice',
  lastChecked: '2026-12-23T18:00:00.000Z',
};
const WRITTEN: SecurityStoryCve = { ...CVE_PAGE, text: TEXT };

describe('a CVE page with its own text', () => {
  it('says what the editor wrote, and what the records say where nothing is written', () => {
    expect([cvePageHeading(WRITTEN), cvePageLead(WRITTEN), cvePageDescription(WRITTEN)]).toEqual([
      TEXT.heading,
      TEXT.summary,
      TEXT.description,
    ]);
    expect([cvePageHeading(CVE_PAGE), cvePageLead(CVE_PAGE), cvePageDescription(CVE_PAGE)]).toEqual([
      'CVE-2025-53770',
      cvePageSubtitle(CVE_PAGE),
      cvePageSubtitle(CVE_PAGE),
    ]);
  });

  it('draws it in the order a reader needs it, the source first among the advisories', () => {
    const { container } = render(<SecurityStoryCvePage initialData={WRITTEN} />);
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('CVE-2025-53770 in Microsoft SharePoint');
    const said = container.textContent ?? '';
    const places = [
      TEXT.heading,
      TEXT.summary,
      `Fix: ${TEXT.fix}`,
      'How serious it is',
      'Who this affects',
      TEXT.affected,
      'Fixed in',
      TEXT.fixedIn[0],
      TEXT.fixedIn[1],
      TEXT.notAffected,
      'The story about it',
      'In-depth technical details',
      'Last checked Dec 23, 2026',
    ].map(words => said.indexOf(words ?? ''));
    expect(places).toEqual([...places].sort((a, b) => a - b));
    expect(places[0]).toBeGreaterThanOrEqual(0);
    // The override replaces the record's products and versions.
    expect(said).not.toContain('16.0.18526.20508');
    const advisories = screen.getAllByRole('link').map(link => link.getAttribute('href'));
    expect(advisories.indexOf(TEXT.source)).toBeLessThan(advisories.indexOf(RECORD.references[0].url));
  });

  it('names the products an editor picked, whatever its stories and record say', () => {
    const page = { ...WRITTEN, text: { ...TEXT, products: ['VMware Workstation', 'VMware Fusion'] } };
    expect(cvePageTitle(page)).toBe('CVE-2025-53770 in VMware Workstation and Fusion');
    expect(cvePageTitle({ ...page, text: { ...TEXT, products: [] } })).toBe(cvePageTitle(WRITTEN));
  });

  it('names a source the record already links once', () => {
    const source = `${RECORD.references[0].url}/`;
    render(<SecurityStoryCvePage initialData={{ ...WRITTEN, text: { ...TEXT, source } }} />);
    expect(screen.getAllByRole('link', { name: 'msrc.microsoft.com · CVE-2025-53770' })).toHaveLength(1);
  });

  it('shows no date before an editor checked it, and no empty block for a part that is not written', () => {
    const text = { ...TEXT, lastChecked: null, fix: null, fixedIn: [], notAffected: null };
    render(<SecurityStoryCvePage initialData={{ ...CVE_PAGE, text }} />);
    for (const words of [/Last checked/, /Fix:/, 'Fixed in', 'Who is not affected'])
      expect(screen.queryByText(words)).toBeNull();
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
    expect(screen.getByText(cvePageSubtitle(CVE_PAGE))).toBeInTheDocument();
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
    expect(screen.getByText('Higher than 99% of scored flaws')).toBeInTheDocument();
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

  it('says a rejected CVE names no flaw', () => {
    expect(cvePageSubtitle({ ...CVE_PAGE, record: { ...RECORD, state: 'rejected' } })).toBe(
      'This CVE number was rejected: it was withdrawn and names no security flaw.',
    );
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
  });
});
