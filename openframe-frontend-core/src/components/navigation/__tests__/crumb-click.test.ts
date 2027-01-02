import type { MouseEvent } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { crumbClick, type CrumbClickOptions, stepsBackToCrumb } from '../crumb-click';

const BASE = 'https://tenant.example/';
const at = (...paths: string[]) => paths.map(path => ({ url: new URL(path, BASE).href }));

/** The Navigation API with these pages behind, the last one on screen. */
function historyOf(...paths: string[]) {
  vi.stubGlobal('navigation', {
    currentEntry: { index: paths.length - 1 },
    entries: () => paths.map(path => ({ url: new URL(path, window.location.href).href })),
  });
}

/** A crumb finds its page behind this one only when this one was opened over it (CU-17tkuw6dnq7). */
describe('stepsBackToCrumb', () => {
  it('finds the list one entry back, whatever its filters', () => {
    const entries = at('/devices/?search=hp&page=2', '/devices/details/?id=1');
    expect(stepsBackToCrumb('/devices', entries, 1, BASE)).toBe(1);
  });

  it("skips the entries this page added for itself (a paged table's pages)", () => {
    const entries = at(
      '/devices/',
      '/devices/details/?id=1',
      '/devices/details/?id=1&page=2',
      '/devices/details/?id=1&page=3',
    );
    expect(stepsBackToCrumb('/devices', entries, 3, BASE)).toBe(3);
  });

  it('opens the link when the user came from elsewhere: ticket → device, "Devices"', () => {
    const entries = at('/devices/', '/tickets/dialog/?id=7', '/devices/details/?id=1');
    expect(stepsBackToCrumb('/devices', entries, 2, BASE)).toBeNull();
  });

  it('climbs on past a page this one led to: the list this page was opened from on its earlier visit', () => {
    const entries = at(
      '/customers/?search=acme',
      '/customers/details/?id=7',
      '/devices/details/?id=1',
      '/customers/details/?id=7',
    );
    expect(stepsBackToCrumb('/customers', entries, 3, BASE)).toBe(3);
    // The earlier visit came from elsewhere, so the list further back is not the one this page was opened from.
    const fromTicket = at(
      '/customers/?search=acme',
      '/tickets/dialog/?id=7',
      '/customers/details/?id=7',
      '/devices/details/?id=1',
      '/customers/details/?id=7',
    );
    expect(stepsBackToCrumb('/customers', fromTicket, 4, BASE)).toBeNull();
  });

  it("matches the crumb's own params: another tab is another page", () => {
    const opened = (list: string) => at(list, '/monitoring/policy/?id=1');
    expect(stepsBackToCrumb('/monitoring?tab=policies', opened('/monitoring/?tab=queries'), 1, BASE)).toBeNull();
    expect(stepsBackToCrumb('/monitoring?tab=policies', opened('/monitoring/?tab=policies&search=disk'), 1, BASE)).toBe(
      1,
    );
  });

  it('finds a middle level: the device behind its remote shell, never another device', () => {
    const entries = at('/devices/', '/devices/details/?id=1&tab=hardware', '/devices/details/remote-shell/?id=1');
    expect(stepsBackToCrumb('/devices/details?id=1', entries, 2, BASE)).toBe(1);
    expect(stepsBackToCrumb('/devices/details?id=2', entries, 2, BASE)).toBeNull();
  });

  it("tells a record from its list where they share a path, by the page's own record param", () => {
    const entries = at('/desk?q=mail&page=2', '/desk?q=mail&page=2&story=a', '/desk?q=mail&page=2&story=a&part=faq');
    expect(stepsBackToCrumb('/desk', entries, 2, BASE, { recordParam: 'story' })).toBe(2);
    // A record opened from another one: the list is behind both.
    const chained = at('/desk?q=mail', '/desk?story=a', '/desk?story=b');
    expect(stepsBackToCrumb('/desk', chained, 2, BASE, { recordParam: 'story' })).toBe(2);
    // Without it the whole path is one page.
    expect(stepsBackToCrumb('/desk', entries, 2, BASE)).toBeNull();
  });

  it('climbs past the pages under the same crumb: one record opened from the next', () => {
    const stories = at('/stories?page=2', '/stories/a', '/stories/b', '/stories/b/fix', '/stories/c');
    expect(stepsBackToCrumb('/stories', stories, 4, BASE)).toBe(4);
    // Anything else between them, and the list is not what this page was opened from.
    const throughTicket = at('/stories?page=2', '/stories/a', '/tickets/7', '/stories/b');
    expect(stepsBackToCrumb('/stories', throughTicket, 3, BASE)).toBeNull();
    // A name that only starts the same is another section.
    expect(stepsBackToCrumb('/stories', at('/stories?page=2', '/stories-old/a', '/stories/b'), 2, BASE)).toBeNull();
    // Every page is under Home: only the one opened straight from it goes back to it as it was.
    expect(stepsBackToCrumb('/', at('/?q=av', '/vendor/a', '/vendor/b'), 2, BASE)).toBeNull();
    expect(stepsBackToCrumb('/', at('/?q=av', '/vendor/a'), 1, BASE)).toBe(1);
  });

  it('climbs past the records beside this one, whose list is at another address', () => {
    const list = '/roadmap-and-releases?tab=product-releases';
    const releases = at(`${list}&page=2`, '/releases/a', '/releases/b', '/releases/c');
    expect(stepsBackToCrumb(list, releases, 3, BASE)).toBe(3);
    const throughPost = at(`${list}&page=2`, '/releases/a', '/blog/a', '/releases/b');
    expect(stepsBackToCrumb(list, throughPost, 3, BASE)).toBeNull();
    // Two top pages are no records of one kind.
    expect(stepsBackToCrumb('/blog', at('/blog?page=2', '/pricing', '/about'), 2, BASE)).toBeNull();
  });

  it('opens a level on another page that shows it, past the records in between', () => {
    const shownAt = (page: URL) => page.pathname === '/devices/details/' && page.searchParams.get('tab') === 'activity';
    const entries = at('/devices/details/?id=1&tab=activity&page=2', '/logs/event/?id=a', '/logs/event/?id=b');
    expect(stepsBackToCrumb('/logs?tab=audit', entries, 2, BASE, { shownAt })).toBe(2);
    expect(stepsBackToCrumb('/logs?tab=audit', entries, 2, BASE)).toBeNull();
    const otherTab = at('/devices/details/?id=1&tab=logs', '/logs/event/?id=a');
    expect(stepsBackToCrumb('/logs?tab=audit', otherTab, 1, BASE, { shownAt })).toBeNull();
  });

  it('opens the link with nothing behind, or an entry it cannot read', () => {
    const here = at('/devices/details/?id=1');
    expect(stepsBackToCrumb('/devices', here, 0, BASE)).toBeNull();
    expect(stepsBackToCrumb('/devices', [{ url: null }, ...here], 1, BASE)).toBeNull();
    expect(stepsBackToCrumb('/devices', [{ url: 'https://elsewhere.example/devices' }, ...here], 1, BASE)).toBeNull();
  });
});

/** What a plain click does: the crumb's page is a new entry, so the browser's Back returns here (CU-17tkuw6gtya). */
describe('crumbClick', () => {
  const push = vi.fn();
  let go: ReturnType<typeof vi.spyOn>;

  beforeEach(() => {
    push.mockReset();
    go = vi.spyOn(window.history, 'go').mockImplementation(() => undefined);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  function click(href: string, options: Partial<CrumbClickOptions> = {}): { prevented: boolean } {
    const preventDefault = vi.fn();
    crumbClick(href, { push, ...options })({ preventDefault } as unknown as MouseEvent<HTMLAnchorElement>);
    return { prevented: preventDefault.mock.calls.length > 0 };
  }

  it('opens the list as the user left it, as a new entry', () => {
    historyOf('/devices/?search=hp&page=2', '/devices/details/?id=1');
    expect(click('/devices').prevented).toBe(true);
    expect(push).toHaveBeenCalledExactlyOnceWith('/devices/?search=hp&page=2');
    expect(go).not.toHaveBeenCalled();
  });

  it('leaves the click to the link when the user came from elsewhere, or the browser does not list its history', () => {
    historyOf('/devices/?search=hp', '/tickets/dialog/?id=7', '/devices/details/?id=1');
    expect(click('/devices').prevented).toBe(false);
    vi.unstubAllGlobals();
    expect(click('/devices').prevented).toBe(false);
    expect(push).not.toHaveBeenCalled();
    expect(go).not.toHaveBeenCalled();
  });

  it("goes back in history from a page the host names, so the browser's Back does not connect again", () => {
    historyOf('/devices/details/?id=1', '/devices/details/remote-shell/?id=1');
    const leavesByHistory = vi.fn((path: string) => path === '/devices/details/remote-shell');
    expect(click('/devices/details?id=1', { leavesByHistory }).prevented).toBe(true);
    expect(go).toHaveBeenCalledExactlyOnceWith(-1);
    expect(push).not.toHaveBeenCalled();
  });

  it('opens the other page a level is shown at, as the user left it', () => {
    historyOf('/devices/details/?id=1&tab=activity&q=vpn', '/logs/event/?id=a');
    expect(click('/logs?tab=audit', { shownAt: page => page.searchParams.get('tab') === 'activity' }).prevented).toBe(
      true,
    );
    expect(push).toHaveBeenCalledExactlyOnceWith('/devices/details/?id=1&tab=activity&q=vpn');
  });

  it("runs the page's onLeave before it navigates", () => {
    historyOf('/devices/', '/devices/details/?id=1');
    const onLeave = vi.fn(() => expect(push).not.toHaveBeenCalled());
    click('/devices', { onLeave });
    // Told where the crumb leads: another view of the same page asks nothing.
    expect(onLeave).toHaveBeenCalledExactlyOnceWith('/devices');
    expect(push).toHaveBeenCalledOnce();
  });

  it('stays on the page when onLeave says no', () => {
    historyOf('/devices/', '/devices/details/?id=1');
    expect(click('/devices', { onLeave: () => false }).prevented).toBe(true);
    expect(push).not.toHaveBeenCalled();
  });

  it("runs a level's own click after onLeave, and never when the page is kept", () => {
    historyOf('/logs/?q=vpn', '/logs/event/?id=1');
    const calls: string[] = [];
    const onClick = () => void calls.push('own');
    click('/logs', { onLeave: () => void calls.push('leave'), onClick });
    expect(calls).toEqual(['leave', 'own']);
    // Where the level goes is its own click's rule.
    expect(push).not.toHaveBeenCalled();
    click('/logs', { onLeave: () => false, onClick });
    expect(calls).toEqual(['leave', 'own']);
  });

  it.each([
    ['yes, over its list', ['/products?q=ninja', '/products/7'], true, ['/products?q=ninja']],
    ['yes, from elsewhere', ['/products/7'], true, ['/products']],
    ['no', ['/products?q=ninja', '/products/7'], false, []],
  ])('waits for a question the page asks: %s', async (_name, pages, answer, opened) => {
    historyOf(...pages);
    let decide: (leaves: boolean) => void = () => undefined;
    const asked = new Promise<boolean>(resolve => {
      decide = resolve;
    });
    expect(click('/products', { onLeave: () => asked }).prevented).toBe(true);
    expect(push).not.toHaveBeenCalled();
    decide(answer);
    await asked;
    await Promise.resolve();
    expect(push.mock.calls.map(([href]) => String(href))).toEqual(opened);
  });
});
