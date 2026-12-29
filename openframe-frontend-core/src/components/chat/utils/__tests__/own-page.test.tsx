/**
 * A link to a page the host has too (`navigation.ownPage`) opens the host's own, whoever wrote the address: an answer, a
 * document, a cited record, a button. One that names a platform or a tab means that site and is never redirected.
 */
import { act, fireEvent, render, renderHook, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../../contexts/chat-runtime-context';
import { type OwnRoutes, ownRouteOf } from '../../../../utils/own-routes';
import { OGLinkPreview } from '../../../embeds/og-link-preview';
import { ListSearchBar } from '../../../shared/list-search/list-search-bar';
import { useRecordSearch } from '../../../shared/record-search/use-record-search';
import { MarkdownEngine } from '../../../ui/markdown';
import { CaseStudyCard } from '../../entity-cards/case-study-card';
import { RecordChip } from '../../entity-cards/record-chip';
import { useContentCardLink } from '../../entity-cards/use-content-card-link';
import { NavLinkAnchorViaRuntime, useNavigateViaRuntime } from '../../nav-link-anchor-via-runtime';
import { resolveRecordDestination } from '../card-destination';
import { navLinkTarget } from '../nav-anchor-props';

const TERMS = 'https://www.flamingo.run/payment-terms#refunds';
const OWN = '/help/legal/payment#refunds';
const ON_THIS_SITE = new URL(OWN, document.baseURI).href;
const PRICING = 'https://www.flamingo.run/pricing';

const navigate = vi.fn().mockReturnValue(true);
const openExternal = vi.fn();
const routes: OwnRoutes = { '/payment-terms': '/help/legal/payment', '/trust-center': '/help/trust-center' };

function runtimeWith(navigation: Partial<ChatRuntime['navigation']> = {}): ChatRuntime {
  return {
    endpoints: { chatStreamUrl: '/chat' },
    navigation: {
      mode: 'host',
      navigate,
      openExternal,
      ownPage: href => ownRouteOf(href, routes),
      ...navigation,
    },
    source: 'openframe',
  } as ChatRuntime;
}

const inRuntime = (runtime = runtimeWith()) =>
  function Wrapper({ children }: { children: ReactNode }) {
    return <ChatRuntimeContext.Provider value={runtime}>{children}</ChatRuntimeContext.Provider>;
  };

beforeEach(() => {
  navigate.mockClear();
  openExternal.mockClear();
});

describe('navLinkTarget', () => {
  it("opens the host's own page, in this tab", () => {
    expect(navLinkTarget(runtimeWith(), TERMS)).toEqual({ href: OWN, isNewTab: false, hostRoute: true });
  });

  it('leaves a link that names its platform or its tab, and a page the host has not', () => {
    const runtime = runtimeWith();
    expect(navLinkTarget(runtime, TERMS, 'flamingo').href).toBe(TERMS);
    expect(navLinkTarget(runtime, TERMS, null, { openIn: 'new-tab' })).toMatchObject({ href: TERMS, isNewTab: true });
    expect(navLinkTarget(runtime, PRICING)).toEqual({ href: PRICING, isNewTab: true, hostRoute: false });
    expect(navLinkTarget(runtimeWith({ ownPage: undefined }), TERMS).href).toBe(TERMS);
  });
});

describe.each(['host', 'embed'] as const)('a click in %s mode', mode => {
  const runtime = () => runtimeWith({ mode, defaultContentOrigin: 'https://www.flamingo.run' });

  it("an anchor holds the host's address and follows it", () => {
    render(<NavLinkAnchorViaRuntime href={TERMS}>Payment Terms</NavLinkAnchorViaRuntime>, {
      wrapper: inRuntime(runtime()),
    });
    const link = screen.getByRole('link');
    expect(link).toHaveAttribute('href', OWN);
    expect(link).not.toHaveAttribute('target');
    fireEvent.click(link);
    expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ href: OWN }));
    expect(openExternal).not.toHaveBeenCalled();
  });

  it('a button follows it too, never the address it was given', () => {
    const { result } = renderHook(() => useNavigateViaRuntime(), { wrapper: inRuntime(runtime()) });
    result.current({ href: TERMS });
    expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ href: OWN }));
    result.current({ href: PRICING });
    expect(openExternal).toHaveBeenCalledWith(PRICING);
  });

  it("a document's path goes with the address it was given for, never with the host's own page", () => {
    const { result } = renderHook(() => useNavigateViaRuntime(), { wrapper: inRuntime(runtime()) });
    result.current({ href: TERMS, path: 'docs/terms.md' });
    expect(navigate).toHaveBeenLastCalledWith(expect.objectContaining({ href: OWN, path: null }));
    render(
      <>
        <NavLinkAnchorViaRuntime href={TERMS} path="docs/terms.md">
          Theirs
        </NavLinkAnchorViaRuntime>
        <NavLinkAnchorViaRuntime href="/help/docs/setup.md" path="docs/setup.md" hostRoute>
          Ours
        </NavLinkAnchorViaRuntime>
      </>,
      { wrapper: inRuntime(runtime()) },
    );
    fireEvent.click(screen.getByRole('link', { name: 'Theirs' }));
    expect(navigate).toHaveBeenLastCalledWith(expect.objectContaining({ href: OWN, path: null }));
    fireEvent.click(screen.getByRole('link', { name: 'Ours' }));
    expect(navigate).toHaveBeenLastCalledWith(
      expect.objectContaining({ href: '/help/docs/setup.md', path: 'docs/setup.md' }),
    );
  });

  it("a click that asks for a new tab opens the host's own page there, on this site", () => {
    const { result } = renderHook(() => useNavigateViaRuntime(), { wrapper: inRuntime(runtime()) });
    result.current({ href: TERMS, modifierEvent: { button: 0, metaKey: true } });
    expect(openExternal).toHaveBeenLastCalledWith(ON_THIS_SITE);
    result.current({ href: PRICING, modifierEvent: { button: 0, metaKey: true } });
    expect(openExternal).toHaveBeenLastCalledWith(PRICING);
  });

  it('a search result opens the same page on a plain click and on one that asks for a new tab', () => {
    const { result } = renderHook(() => useRecordSearch({ source: 'openframe', baseRoute: '' }), {
      wrapper: inRuntime(runtime()),
    });
    const row = { id: 'p', title: 'Payment Terms', metadata: { url: TERMS, sourceId: 'record://site_page/p' } };
    act(() => result.current.handleResultSelect(row));
    expect(navigate).toHaveBeenLastCalledWith(expect.objectContaining({ href: OWN }));
    act(() => result.current.handleResultSelect(row, { metaKey: true }));
    expect(openExternal).toHaveBeenLastCalledWith(ON_THIS_SITE);
  });

  it("a list's suggestion does too", async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(Response.json({}))),
    );
    const suggest = {
      urlOf: () => '/api/items',
      itemsOf: () => [{ sourceId: 'record://site_page/p', title: 'Payment Terms', href: TERMS }],
      emptyText: 'None',
    };
    render(<ListSearchBar placeholder="Search" search="" onSearch={vi.fn()} suggest={suggest} />, {
      wrapper: inRuntime(runtime()),
    });
    fireEvent.change(screen.getByRole('textbox'), { target: { value: 'pay' } });
    fireEvent.click(await screen.findByRole('option'), { metaKey: true });
    expect(openExternal).toHaveBeenLastCalledWith(ON_THIS_SITE);
    vi.unstubAllGlobals();
  });

  it.each([TERMS, OWN])("a chip's new-tab control opens the host's own page of %s on this site", href => {
    render(<RecordChip type="site_page" id="p" label="Payment Terms" href={href} />, { wrapper: inRuntime(runtime()) });
    const newTab = screen.getByRole('link', { name: 'Open in new tab' });
    expect(newTab).toHaveAttribute('href', OWN);
    expect(newTab).toHaveAttribute('target', '_blank');
    fireEvent.click(newTab);
    expect(openExternal).toHaveBeenCalledWith(ON_THIS_SITE);
    expect(navigate).not.toHaveBeenCalled();
  });
});

describe('a cited record', () => {
  const page = (externalUrl: string) =>
    resolveRecordDestination({ documentType: 'site_page', id: 'p', title: 'Page', externalUrl }, runtimeWith());

  it("opens the host's own page of a website page", () => {
    expect(page(TERMS)).toMatchObject({ url: OWN, isNewTab: false, hostRoute: true });
    expect(page('https://www.flamingo.run/trust-center')).toMatchObject({ url: '/help/trust-center', isNewTab: false });
  });

  it('opens the website for a page the host has not', () => {
    expect(page(PRICING)).toMatchObject({ url: PRICING, isNewTab: true, hostRoute: false });
  });

  it("names no document of the address the host's own page replaced", () => {
    const doc = (externalUrl: string) =>
      resolveRecordDestination(
        { documentType: 'site_page', id: 'p', title: 'Page', path: 'terms.md', externalUrl },
        runtimeWith(),
      );
    expect(doc(TERMS)).toMatchObject({ url: OWN, path: null });
    expect(doc(PRICING)).toMatchObject({ url: PRICING, path: 'terms.md' });
  });

  it("a content card's address and click agree", () => {
    const { result } = renderHook(() => useContentCardLink({ type: 'site_page', slug: 'payment-terms', url: TERMS }), {
      wrapper: inRuntime(),
    });
    expect(result.current).toMatchObject({ href: OWN, target: undefined });
  });
});

describe('a record card', () => {
  it.each(['default', 'portrait', 'sm', 'menu', 'result'] as const)(
    "links to the host's own page on the %s card",
    size => {
      const metrics = [{ value: '50%', label: 'of routine tasks automated' }];
      const study = { id: 1, title: 'How Acme cut ticket time', summary: null, featured_image: null, metrics };
      render(<CaseStudyCard study={study} href={TERMS} size={size} placeholderUrl={null} />, { wrapper: inRuntime() });
      const links = screen.getAllByRole('link');
      expect(links.map(link => link.getAttribute('href'))).toEqual(links.map(() => OWN));
      for (const link of links) expect(link).not.toHaveAttribute('target');
    },
  );
});

describe('a link in a document', () => {
  const TEXT = `Read the [Trust Center](https://www.flamingo.run/trust-center), our [pricing](${PRICING}) and [NIST](https://www.nist.gov/).`;

  it("opens the host's own page here, and every other site in a new tab as before", () => {
    render(<MarkdownEngine content={TEXT} />, { wrapper: inRuntime() });
    const own = screen.getByRole('link', { name: 'Trust Center' });
    expect(own).toHaveAttribute('href', '/help/trust-center');
    expect(own).not.toHaveAttribute('target');
    fireEvent.click(own);
    expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ href: '/help/trust-center' }));
    for (const [name, href] of [
      ['pricing', PRICING],
      ['NIST', 'https://www.nist.gov/'],
    ]) {
      const link = screen.getByRole('link', { name });
      expect(link).toHaveAttribute('href', href);
      expect(link).toHaveAttribute('target', '_blank');
      expect(link).toHaveAttribute('rel', expect.stringContaining('noopener'));
    }
  });

  it("keeps the author's nofollow on both", () => {
    const html = `<a href="https://www.flamingo.run/trust-center" rel="nofollow">Ours</a> <a href="${PRICING}" rel="nofollow">Theirs</a>`;
    render(<MarkdownEngine content={html} />, { wrapper: inRuntime() });
    expect(screen.getByRole('link', { name: 'Ours' })).toHaveAttribute('rel', 'nofollow');
    expect(screen.getByRole('link', { name: 'Theirs' })).toHaveAttribute('rel', expect.stringContaining('nofollow'));
  });

  it("a pasted link's preview card opens the host's own page here too, and a news story in a new tab", () => {
    const card = (url: string) => <OGLinkPreview url={url} curatedTitle="Card" enablePlaceholder={false} />;
    const { rerender } = render(card('https://www.flamingo.run/trust-center'), { wrapper: inRuntime() });
    expect(screen.getByRole('link')).toHaveAttribute('href', '/help/trust-center');
    expect(screen.getByRole('link')).not.toHaveAttribute('target');
    rerender(card('https://news.example.com/story'));
    expect(screen.getByRole('link')).toHaveAttribute('href', 'https://news.example.com/story');
    expect(screen.getByRole('link')).toHaveAttribute('target', '_blank');
  });

  it('is a plain link where no runtime is mounted', () => {
    render(<MarkdownEngine content={TEXT} />);
    expect(screen.getByRole('link', { name: 'Trust Center' })).toHaveAttribute(
      'href',
      'https://www.flamingo.run/trust-center',
    );
  });
});
