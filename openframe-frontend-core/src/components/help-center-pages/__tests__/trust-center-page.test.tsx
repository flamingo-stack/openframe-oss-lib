import { readFileSync } from 'node:fs';
import path from 'node:path';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { renderToString } from 'react-dom/server';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { setMockSearchParams } from '../../../../vitest.setup';
import { HelpCenterTitleSizeProvider } from '../../../contexts/help-center-title-size-context';
import {
  TRUST_CENTER_TAGLINE,
  TRUST_CENTER_TITLE,
  TRUST_CENTER_API_PATH,
  filterTrustControlDomains,
  trustCenterControlsUrl,
  type TrustCenterControlsPage,
  type TrustCenterPublic,
} from '../../../types/trust-center';
import { LoadingScope } from '../../ui/loading-scope';
import {
  TRUST_CENTER_FIXTURE_FAQ,
  TRUST_CENTER_FIXTURE_WINDOW_MS,
  makeTrustCenterData,
} from '../__fixtures__/trust-center';
import { TrustCenterPage } from '../trust-center-page';
import { TRUST_SECTION_LEADS } from '../trust-center-sections';

// The real ContactForm needs the endpoints + chat runtimes; the page only
// decides WHAT it is handed, so a stub that echoes its props is the honest
// seam for "the modal pre-fills the reason and stays on the page".
vi.mock('../../contact/contact-form', () => ({
  ContactForm: (props: {
    defaultValues?: { helpCategory?: string; message?: string };
    hideFields?: readonly string[];
    successText?: string;
    onSubmitSuccess?: () => void;
  }) => (
    <div data-testid="contact-form">
      <span data-testid="reason">{props.defaultValues?.helpCategory}</span>
      <span data-testid="message">{props.defaultValues?.message}</span>
      <span data-testid="hidden">{(props.hideFields ?? []).join('|')}</span>
      <span data-testid="success">{props.successText}</span>
      <button type="button" onClick={props.onSubmitSuccess}>
        stub-submit
      </button>
    </div>
  ),
}));

const WINDOW_MS = TRUST_CENTER_FIXTURE_WINDOW_MS;
const makeData = makeTrustCenterData;

const fetchMock = vi.fn<typeof fetch>();

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  setMockSearchParams(new URLSearchParams());
});

afterEach(() => {
  vi.unstubAllGlobals();
});

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });
}

/**
 * Stands in for the hub's controls endpoint (`/controls?domain=&q=`), answering
 * exactly as the server does over `data`, and records each request's params.
 */
function serveControls(data: TrustCenterPublic): Array<{ domain: string | null; query: string }> {
  const asked: Array<{ domain: string | null; query: string }> = [];
  fetchMock.mockImplementation(input => {
    const url = new URL(
      typeof input === 'string' ? input : input instanceof URL ? input.href : input.url,
      'http://hub',
    );
    const query = (url.searchParams.get('q') ?? '').trim();
    const wanted = url.searchParams.get('domain');
    asked.push({ domain: wanted, query });
    const all = data.controlDomains;
    const matching = query ? filterTrustControlDomains(all, query) : all;
    const domain = all.find(d => d.domain === wanted)?.domain ?? all[0]?.domain ?? null;
    const page: TrustCenterControlsPage = {
      domain,
      query,
      categories: all.map(d => ({
        domain: d.domain,
        count: matching.find(m => m.domain === d.domain)?.controls.length ?? 0,
      })),
      controls: matching.find(d => d.domain === domain)?.controls ?? [],
      total: all.reduce((sum, d) => sum + d.controls.length, 0),
    };
    return Promise.resolve(jsonResponse(page));
  });
  return asked;
}

function typeSearch(value: string) {
  fireEvent.change(screen.getByPlaceholderText('Search controls'), { target: { value } });
}

describe('TrustCenterPage', () => {
  it('before hydration the monitoring line claims nothing: neutral wording, never "monitored"', () => {
    const html = renderToString(<TrustCenterPage initialData={makeData()} />);
    expect(html).toContain('Checking monitoring status');
    expect(html).not.toMatch(/Controls (continuously )?monitored/);
  });

  it('in a loading scope: draws its skeleton (every section heading and lead real, no read words) and fetches nothing', () => {
    const html = renderToString(
      <LoadingScope>
        <TrustCenterPage />
      </LoadingScope>,
    );
    expect(fetchMock).not.toHaveBeenCalled();
    for (const lead of Object.values(TRUST_SECTION_LEADS)) expect(html).toContain(lead);
    expect(html).toContain('Security questions');
    expect(html).not.toContain('Checking monitoring status');
    expect(html).toMatch(/(?<![\w-])ods-skeleton(?![\w-])/);
  });

  it('does not fetch when initialData is given', () => {
    render(<TrustCenterPage initialData={makeData()} />);
    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.getByText('SOC 2 Type II')).toBeInTheDocument();
  });

  it('fetches the configured endpoint when no initialData is given', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(makeData()));
    render(<TrustCenterPage endpoint="/content/api/trust-center" />);
    await screen.findByText('SOC 2 Type II');
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(String(fetchMock.mock.calls[0][0])).toBe('/content/api/trust-center');
  });

  it('while it loads, the skeleton shows the real section headings and leads the content will fill', async () => {
    let answer: (response: Response) => void = () => {};
    fetchMock.mockReturnValueOnce(new Promise<Response>(resolve => (answer = resolve)));
    render(<TrustCenterPage endpoint="/content/api/trust-center" />);
    // The loading region's one status names what loads; the skeleton under it carries the real headings.
    expect(await screen.findByRole('status')).toHaveTextContent('Loading the trust center');
    const loading = document.body;
    for (const [label, lead] of [
      ['Compliance', TRUST_SECTION_LEADS.compliance],
      ['Controls', TRUST_SECTION_LEADS.controls],
      ['Documents', TRUST_SECTION_LEADS.documents],
    ] as const) {
      expect(within(loading).getByRole('heading', { level: 2, name: label, hidden: true })).toBeInTheDocument();
      expect(within(loading).getByText(lead as string)).toBeInTheDocument();
    }
    act(() => answer(jsonResponse(makeData())));
    expect(await screen.findByText('SOC 2 Type II')).toBeInTheDocument();
    expect(screen.queryByText('Loading the trust center')).toBeNull();
  });

  it('in a loading scope the page wears the chrome it is given: no title and subtitle means no header at all', () => {
    const { rerender } = render(
      <LoadingScope>
        <TrustCenterPage shell={false} title="" subtitle="" />
      </LoadingScope>,
    );
    expect(screen.queryByRole('heading', { level: 1, hidden: true })).toBeNull();
    rerender(
      <LoadingScope>
        <TrustCenterPage shell={false} />
      </LoadingScope>,
    );
    // The given title is drawn, in the title's box but no heading: the loaded page beside it holds the page's one h1.
    expect(screen.getByText(TRUST_CENTER_TITLE)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 1, hidden: true })).toBeNull();
  });

  it('is ONE page: every section is an anchored h2, in reading order — AI & data use after Subprocessors, Contact before FAQ', () => {
    render(<TrustCenterPage initialData={makeData()} />);
    const headings = screen.getAllByRole('heading', { level: 2 }).map(h => h.textContent);
    expect(headings).toEqual(['Compliance', 'Controls', 'Documents', 'Subprocessors', 'AI & data use', 'Contact']);
    // Each section is a labelled landmark (a deep-linkable `#id`).
    expect(screen.getByRole('region', { name: 'Controls' })).toHaveAttribute('id', 'controls');
    expect(screen.queryByRole('tab')).toBeNull();
  });

  it('AI statements: each Vanta FAQ as question over answer, the first marked as the commitment', () => {
    render(<TrustCenterPage initialData={makeData()} />);
    const ai = within(screen.getByRole('region', { name: 'AI & data use' }));
    expect(ai.getByText('Is customer data used to train AI models?')).toBeInTheDocument();
    expect(ai.getByText('No. We never use customer data to train AI models.')).toBeInTheDocument();
    expect(ai.getAllByRole('img', { name: 'Commitment' })).toHaveLength(1);
    expect(ai.getByText('Which AI model providers do you use?')).toBeInTheDocument();
  });

  it('no AI statements from Vanta → no AI section at all', () => {
    render(<TrustCenterPage initialData={makeData({ aiPractices: [] })} />);
    expect(screen.queryByRole('region', { name: 'AI & data use' })).toBeNull();
  });

  it("compliance: one row per Vanta framework with its description and Vanta's completion percentage — never a certification claim", () => {
    render(<TrustCenterPage initialData={makeData()} />);
    const compliance = within(screen.getByRole('region', { name: 'Compliance' }));
    expect(compliance.getByText('SOC 2 Type II')).toBeInTheDocument();
    expect(compliance.getByText('Type II audit in progress')).toBeInTheDocument();
    expect(compliance.getByText('16% complete')).toBeInTheDocument();
    // Each framework's logo comes from its standard (`soc2` → the SOC 2 badge); an unknown one keeps the shield.
    expect(compliance.getByRole('img', { name: 'AICPA SOC 2' })).toBeInTheDocument();
    expect(compliance.getByRole('img', { name: 'ISO 27001' })).toBeInTheDocument();
    expect(compliance.getByText('Planned')).toBeInTheDocument();
    expect(compliance.queryByText(/Certified/)).toBeNull();
  });

  it('questions go through the request form: no security address, no vulnerability or disclosure wording', async () => {
    render(<TrustCenterPage initialData={makeData()} />);
    expect(screen.queryByText(/vulnerab|disclosure|bug bounty|@/i)).toBeNull();
    expect(screen.queryAllByRole('link').filter(link => link.getAttribute('href')?.startsWith('mailto:'))).toEqual([]);
    fireEvent.click(screen.getByRole('button', { name: 'Get in touch' }));
    expect(await screen.findByTestId('contact-form')).toBeInTheDocument();
  });

  it("ONE access request, filed under the hub's category: the hero CTA asks for all gated documents, a row names its own in the message", async () => {
    render(<TrustCenterPage initialData={makeData({ documentRequestCategory: 'Security documents request' })} />);

    // PageLayout renders its actions once per breakpoint (desktop + mobile bar).
    fireEvent.click(screen.getAllByRole('button', { name: 'Request access' })[0]);
    let dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByTestId('reason')).toHaveTextContent('Security documents request');
    expect(within(dialog).getByTestId('hidden')).toHaveTextContent('companySize|referralSource|helpCategory');
    // Once sent, the window stays open and the form says who answers; the visitor closes it.
    expect(within(dialog).getByTestId('success')).toHaveTextContent('Our security team will follow up by email.');
    fireEvent.click(within(dialog).getByText('stub-submit'));
    expect(screen.getByTestId('contact-form')).toBeInTheDocument();
    fireEvent.keyDown(dialog, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByTestId('contact-form')).toBeNull());

    fireEvent.click(screen.getByRole('button', { name: 'Request SOC 2 report' }));
    dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByTestId('reason')).toHaveTextContent('Security documents request');
    expect(within(dialog).getByTestId('message')).toHaveTextContent('SOC 2 report');
  });

  it('public documents open in a new tab (a Vanta file or an outside link), without leaving the trust center', () => {
    render(<TrustCenterPage initialData={makeData()} />);
    expect(screen.getByRole('link', { name: 'View Privacy policy' })).toHaveAttribute('target', '_blank');
  });

  it("offers the page as a PDF: ONE small download button in the status line, the hub's pdf route beside the endpoint, in a new tab", () => {
    render(<TrustCenterPage endpoint="/content/api/trust-center?tenant=a" initialData={makeData()} />);
    const link = screen.getByRole('link', { name: 'Download PDF' });
    expect(link).toHaveAttribute('href', '/content/api/trust-center/pdf?tenant=a');
    expect(link).toHaveAttribute('target', '_blank');
    // One control only: never also a header action or part of the phone's fixed bottom bar (those are for Request access).
    expect(screen.getAllByText('Download PDF')).toHaveLength(1);
  });

  it('attribution={false}: the host states the sync line and its download, so the page keeps only the monitoring status', () => {
    render(<TrustCenterPage initialData={makeData()} attribution={false} />);
    expect(screen.queryByText(/Data from/)).toBeNull();
    expect(screen.queryByRole('link', { name: 'Download PDF' })).toBeNull();
  });

  it('still offers the PDF when monitoring is not connected (no source line to end)', () => {
    render(<TrustCenterPage initialData={makeData({ connected: false, syncedAt: null })} />);
    expect(screen.getByRole('link', { name: 'Download PDF' })).toHaveAttribute('href', '/api/trust-center/pdf');
    expect(screen.queryByText(/Data from/)).toBeNull();
  });

  it('with host content before it, the FAQ is the last thing on the page, after that content', () => {
    render(
      <TrustCenterPage
        initialData={makeData({ faqs: [TRUST_CENTER_FIXTURE_FAQ] })}
        beforeFaq={<h2>Why we build in the open</h2>}
      />,
    );
    const headings = screen.getAllByRole('heading', { level: 2 }).map(h => h.textContent);
    expect(headings.indexOf('Why we build in the open')).toBeGreaterThan(headings.indexOf('Contact'));
    expect(headings.indexOf('FAQ')).toBeGreaterThan(headings.indexOf('Why we build in the open'));
    expect(headings.filter(h => h === 'FAQ')).toHaveLength(1);
  });

  it('without host content the FAQ closes the sections column, as before', () => {
    render(<TrustCenterPage initialData={makeData({ faqs: [TRUST_CENTER_FIXTURE_FAQ] })} />);
    const headings = screen.getAllByRole('heading', { level: 2 }).map(h => h.textContent);
    expect(headings.indexOf('FAQ')).toBeGreaterThan(headings.indexOf('Contact'));
  });

  it('hides empty sections and the request CTA when nothing is gated', () => {
    render(
      <TrustCenterPage
        initialData={makeData({
          controlDomains: [],
          documents: [],
          subprocessors: [],
          aiPractices: [],
          faqs: [],
        })}
      />,
    );
    const headings = screen.getAllByRole('heading', { level: 2 }).map(h => h.textContent);
    expect(headings).toEqual(['Compliance', 'Contact']);
    expect(screen.queryByRole('button', { name: 'Request access' })).toBeNull();
    expect(screen.queryByText('System status')).toBeNull();
  });

  it('renders LoadError on a failed fetch and retries', async () => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {});
    fetchMock.mockResolvedValueOnce(jsonResponse({ error: 'boom' }, 500));
    render(<TrustCenterPage />);
    await screen.findByText('Could not load the trust center');

    fetchMock.mockResolvedValueOnce(jsonResponse(makeData()));
    fireEvent.click(screen.getByRole('button', { name: /try again/i }));
    await screen.findByText('SOC 2 Type II');
    expect(fetchMock).toHaveBeenCalledTimes(2);
    consoleError.mockRestore();
  });

  it('monitoring: monitored → paused when syncedAt is older than the window (the status line is the only claim)', () => {
    const { unmount } = render(<TrustCenterPage initialData={makeData()} />);
    expect(screen.getByText('Controls continuously monitored')).toBeInTheDocument();
    // WHEN it was synced is the shared attribution line, not the status.
    expect(screen.getByText('Data from Vanta')).toBeInTheDocument();
    // The synced-from logo is the site icon the hub names — the llama, like the subprocessor list.
    expect(screen.getByRole('img', { name: 'Vanta' })).toHaveAttribute('src', 'https://icons.example/vanta.com.png');
    expect(screen.getByText(/^Last updated: /)).toBeInTheDocument();
    unmount();

    render(
      <TrustCenterPage initialData={makeData({ syncedAt: new Date(Date.now() - WINDOW_MS - 60_000).toISOString() })} />,
    );
    expect(screen.getByText(/^Monitoring paused/)).toBeInTheDocument();
    expect(screen.queryByText(/continuously monitored/)).toBeNull();
  });

  it('not connected says so plainly — never "paused", never a monitoring claim', () => {
    render(<TrustCenterPage initialData={makeData({ connected: false, syncedAt: null })} />);
    expect(screen.getByText('Live control monitoring is not enabled yet')).toBeInTheDocument();
    expect(screen.queryByText(/paused/)).toBeNull();
    expect(screen.queryByText(/continuously monitored/)).toBeNull();
    expect(screen.queryByText('Data from Vanta')).toBeNull();
  });
  it('defaults to the brand-neutral title + tagline (a host adds its brand via props)', () => {
    render(<TrustCenterPage initialData={makeData()} />);
    expect(screen.getByRole('heading', { level: 1, name: TRUST_CENTER_TITLE })).toBeInTheDocument();
    expect(screen.getAllByText(TRUST_CENTER_TAGLINE).length).toBeGreaterThan(0);
    expect(screen.queryByText(/Flamingo/)).toBeNull();
  });

  it("sizes its title by the host's HelpCenterTitleSizeProvider: text-h1 without one, text-h2 under size h2", () => {
    const { unmount } = render(<TrustCenterPage initialData={makeData()} />);
    const title = () => screen.getByRole('heading', { level: 1, name: TRUST_CENTER_TITLE });
    expect(title()).toHaveClass('text-h1');
    expect(title()).not.toHaveClass('text-h2');
    unmount();

    render(
      <HelpCenterTitleSizeProvider size="h2">
        <TrustCenterPage initialData={makeData()} />
      </HelpCenterTitleSizeProvider>,
    );
    expect(title()).toHaveClass('text-h2');
    expect(title()).not.toHaveClass('text-h1');
  });

  it('documents: a Vanta link opens itself, a public Vanta file opens through the hub beside the endpoint, a gated one is requested', () => {
    render(<TrustCenterPage initialData={makeData()} endpoint="/content/api/trust-center" />);
    const documents = within(screen.getByRole('region', { name: 'Documents' }));
    expect(documents.getByRole('link', { name: 'View Privacy policy' })).toHaveAttribute(
      'href',
      'https://www.example.com/privacy',
    );
    expect(documents.getByRole('link', { name: 'View Penetration test summary' })).toHaveAttribute(
      'href',
      '/content/api/trust-center/documents/res-pentest',
    );
    expect(documents.getByRole('button', { name: 'Request SOC 2 report' })).toBeInTheDocument();
    expect(documents.getByText('Latest external test')).toBeInTheDocument();
  });

  it('monitoring: the clock is re-read when the data changes — a long-open tab flips to paused on revalidation', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    try {
      const data = makeData();
      render(<TrustCenterPage initialData={data} />);
      expect(screen.getByText(/^Controls continuously monitored/)).toBeInTheDocument();

      // Hours later the tab is refocused; the revalidated copy carries the SAME (now stale) syncedAt.
      vi.setSystemTime(Date.now() + WINDOW_MS + 60 * 60 * 1000);
      fetchMock.mockResolvedValueOnce(jsonResponse(data));
      Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
      fireEvent(document, new Event('visibilitychange'));

      await screen.findByText(/^Monitoring paused/);
      expect(fetchMock).toHaveBeenCalledTimes(1);
      expect(screen.queryByText(/continuously monitored/)).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('monitoring: a tab left open with NO revalidation still flips to paused as the clock passes the window', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    try {
      render(<TrustCenterPage initialData={makeData()} />);
      expect(screen.getByText(/^Controls continuously monitored/)).toBeInTheDocument();
      await act(() => vi.advanceTimersByTimeAsync(WINDOW_MS + 60 * 1000));
      expect(screen.getByText(/^Monitoring paused/)).toBeInTheDocument();
      expect(fetchMock).not.toHaveBeenCalled();
    } finally {
      vi.useRealTimers();
    }
  });

  it('subprocessors: a brand logo from the name, and the country with its flag', () => {
    render(
      <TrustCenterPage
        initialData={makeData({
          subprocessors: [
            {
              name: 'Google Cloud Platform',
              purpose: 'Hosting',
              description: null,
              location: 'United States',
              url: null,
              logoUrl: null,
            },
            {
              name: 'Acme Analytics',
              purpose: 'Analytics',
              description: null,
              location: 'Atlantis',
              url: null,
              logoUrl: null,
            },
          ],
        })}
      />,
    );
    const subprocessors = within(screen.getByRole('region', { name: 'Subprocessors' }));
    expect(subprocessors.getByRole('img', { name: 'Google Cloud Platform' })).toBeInTheDocument();
    expect(subprocessors.getByText('🇺🇸 United States')).toBeInTheDocument();
    // No brand mark and no known country: initials and the plain name.
    expect(subprocessors.getByText('Atlantis')).toBeInTheDocument();
  });

  it('subprocessors: the site icon from the website Vanta holds comes first, before any guess from the name', () => {
    render(
      <TrustCenterPage
        initialData={makeData({
          subprocessors: [
            {
              name: 'Google Cloud Platform',
              purpose: 'Cloud provider',
              description: null,
              location: null,
              url: 'https://cloud.google.com',
              logoUrl: 'https://icons.example/cloud.google.com.png',
            },
          ],
        })}
      />,
    );
    const subprocessors = within(screen.getByRole('region', { name: 'Subprocessors' }));
    expect(subprocessors.getByRole('img', { name: 'Google Cloud Platform' })).toHaveAttribute(
      'src',
      'https://icons.example/cloud.google.com.png',
    );
  });

  it('subprocessors: no location column when Vanta holds no location for any of them', () => {
    render(
      <TrustCenterPage
        initialData={makeData({
          subprocessors: [
            {
              name: 'Vanta',
              purpose: 'Security',
              description: null,
              location: null,
              url: 'https://vanta.com',
              logoUrl: null,
            },
          ],
        })}
      />,
    );
    const subprocessors = within(screen.getByRole('region', { name: 'Subprocessors' }));
    expect(subprocessors.getByText('Vanta')).toBeInTheDocument();
    expect(subprocessors.queryByText('Location')).toBeNull();
  });

  it('anchors: a rail click highlights the section at once and puts #section in the URL (replace, not push)', () => {
    // The shared setup stubs `window.location` without an origin; give it one for this navigation.
    const stubbed = window.location;
    Object.defineProperty(window, 'location', {
      value: {
        ...stubbed,
        origin: 'http://localhost:3000',
        pathname: '/trust-center',
        search: '',
        hash: '',
        href: 'http://localhost:3000/trust-center',
      },
      writable: true,
    });
    const replaceState = vi.spyOn(window.history, 'replaceState').mockImplementation(() => {});
    const pushState = vi.spyOn(window.history, 'pushState');
    try {
      render(<TrustCenterPage initialData={makeData()} />);
      const rail = within(screen.getByRole('complementary', { name: 'Trust center sections' }));
      fireEvent.click(rail.getByRole('button', { name: 'Documents' }));
      // The click IS the reader's position: the rail says so before any scroll
      // event lands (inside a `<main overflow-y-auto>` shell none ever did).
      expect(rail.getByRole('button', { name: 'Documents' })).toHaveAttribute('aria-current', 'location');
      expect(rail.getByRole('button', { name: 'Compliance' })).not.toHaveAttribute('aria-current');
      expect(replaceState).toHaveBeenCalledWith({ __hashSync: '#documents' }, '', '/trust-center#documents');
      expect(pushState).not.toHaveBeenCalled();
    } finally {
      replaceState.mockRestore();
      pushState.mockRestore();
      Object.defineProperty(window, 'location', { value: stubbed, writable: true });
    }
  });

  it('controls: one tab per category (no "All"); the first is server-rendered — all its controls, no request, no title inside the list', () => {
    render(<TrustCenterPage initialData={makeData()} />);
    expect(screen.queryByRole('button', { name: /^All/ })).toBeNull();
    expect(screen.getByRole('button', { name: 'Infrastructure security · 4' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Identification & authentication · 1' })).toBeInTheDocument();
    const list = within(screen.getByTestId('controls-list'));
    expect(list.getByText('Encryption at rest')).toBeInTheDocument();
    expect(list.getByText('Logging enabled')).toBeInTheDocument();
    expect(list.queryByText(/Infrastructure security/)).toBeNull();
    expect(screen.getByText('4 passing controls in Infrastructure security')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('controls: a tab switch is a SERVER request for that category, answered into the same fixed-height box', async () => {
    const data = makeData();
    const asked = serveControls(data);
    render(<TrustCenterPage initialData={data} />);
    const height = screen.getByTestId('controls-list').className;
    fireEvent.click(screen.getByRole('button', { name: 'Identification & authentication · 1' }));
    expect(await within(screen.getByTestId('controls-list')).findByText('Unique accounts')).toBeInTheDocument();
    expect(within(screen.getByTestId('controls-list')).queryByText('Encryption at rest')).toBeNull();
    expect(asked).toEqual([{ domain: 'Identification & authentication', query: '' }]);
    expect(String(fetchMock.mock.calls[0][0])).toBe(
      trustCenterControlsUrl(TRUST_CENTER_API_PATH, { domain: 'Identification & authentication' }),
    );
    expect(screen.getByTestId('controls-list').className).toBe(height);
  });

  it('controls: search is ONE debounced server request for the shown category; the tabs carry the server match counts', async () => {
    const data = makeData();
    const asked = serveControls(data);
    render(<TrustCenterPage initialData={data} />);
    typeSearch('l');
    typeSearch('lo');
    typeSearch('log');
    expect(screen.getByText(/Searching for/)).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Infrastructure security · 1' })).toBeInTheDocument();
    expect(asked).toEqual([{ domain: 'Infrastructure security', query: 'log' }]);
    expect(screen.getByRole('button', { name: 'Identification & authentication · 0' })).toBeInTheDocument();
    expect(screen.getByText(/1 in Infrastructure security match “log” · 5 controls in total/)).toBeInTheDocument();
  });

  it('controls: a row matched only by its description is listed as returned, with no emphasis; a category with no match says so', async () => {
    const data = makeData();
    data.controlDomains[0].controls[0] = {
      id: 'c1',
      name: 'Access reviewed',
      description: 'Quarterly attestation by owners',
    };
    serveControls(data);
    render(<TrustCenterPage initialData={data} />);
    typeSearch('attest');
    expect(await screen.findByText('Quarterly attestation by owners')).toBeInTheDocument();
    expect(screen.queryByText(/.+/, { selector: 'strong' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Identification & authentication · 0' }));
    expect(await screen.findByText('No matching controls')).toBeInTheDocument();
  });

  it('controls: a failed answer offers a retry, and the retry asks the server again', async () => {
    const data = makeData();
    fetchMock.mockResolvedValueOnce(jsonResponse({ error: 'down' }, 500));
    render(<TrustCenterPage initialData={data} />);
    typeSearch('log');
    expect(await screen.findByText('Could not load the controls')).toBeInTheDocument();
    serveControls(data);
    fireEvent.click(screen.getByRole('button', { name: /try again|retry/i }));
    await waitFor(() => expect(screen.queryByText('Could not load the controls')).toBeNull());
  });
});

describe('TrustCenterPage — reuse-only source check', () => {
  // Static on purpose: the rendered DOM legitimately contains these tags via
  // Button / DataTable / Modal. The PAGE sources must only reach them through
  // lib components (mirrors the hub's raw-html-elements rule).
  const FILES = ['trust-center-page.tsx', 'trust-center-sections.tsx'];
  const FORBIDDEN = [/<button[\s>]/, /<a\s/, /<table[\s>]/, /<time[\s>]/, /<input[\s>]/];

  it.each(FILES)('%s has no intrinsic <button>/<a>/<table>/<time>/<input>', file => {
    const source = readFileSync(path.resolve(__dirname, '..', file), 'utf8');
    for (const pattern of FORBIDDEN) {
      expect(source).not.toMatch(pattern);
    }
  });
});

describe('trustCenterControlsUrl', () => {
  it('builds /controls beside the endpoint, keeping an embed proxy query string, with domain and a normalized q', () => {
    expect(trustCenterControlsUrl('/api/trust-center')).toBe('/api/trust-center/controls');
    expect(trustCenterControlsUrl('/api/trust-center', { domain: 'A & B', query: '  a+b ' })).toBe(
      '/api/trust-center/controls?domain=A+%26+B&q=a%2Bb',
    );
    expect(trustCenterControlsUrl('/content/api/trust-center?x=1', { query: 'log' })).toBe(
      '/content/api/trust-center/controls?x=1&q=log',
    );
  });
});

describe('filterTrustControlDomains (the server-side filter)', () => {
  const domains = makeTrustCenterData().controlDomains;

  it('matches metacharacters literally and case-insensitively', () => {
    const withMeta = [{ ...domains[0], controls: [{ id: 'm', name: 'Tier a+b storage', description: null }] }];
    expect(filterTrustControlDomains(withMeta, 'A+B')).toHaveLength(1);
    expect(filterTrustControlDomains(withMeta, '.*')).toHaveLength(0);
  });

  it('a whitespace-only query keeps every domain', () => {
    expect(filterTrustControlDomains(domains, '   ')).toEqual(domains);
  });
});
