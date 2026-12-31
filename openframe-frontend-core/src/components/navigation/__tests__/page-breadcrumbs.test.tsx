import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { Profiler } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mockPush } from '../../../../vitest.setup';
import { HOVER_MEDIA_QUERY } from '../../../hooks/ui/use-clipped-label-tooltip';
import { PageBreadcrumbs } from '../page-breadcrumbs';

/** 10px a character, 4px a dot (as in the ladder's own test). */
const measure = (text: string) => Array.from(text).reduce((sum, char) => sum + (char === '.' ? 4 : 10), 0);

/**
 * jsdom lays nothing out: the row is `px` wide, and the ResizeObserver reports it as soon as it observes (the
 * setup's own never fires). Returns a resize: the row takes the new width and the observer reports it.
 */
function row(px: number): (next: number) => void {
  let width = px;
  const observers: { callback: ResizeObserverCallback; observer: ResizeObserver }[] = [];
  Object.defineProperty(HTMLElement.prototype, 'clientWidth', { configurable: true, get: () => width });
  vi.stubGlobal(
    'ResizeObserver',
    class {
      constructor(private readonly callback: ResizeObserverCallback) {}
      observe() {
        observers.push({ callback: this.callback, observer: this });
        this.callback([], this);
      }
      unobserve() {}
      disconnect() {}
    },
  );
  return next => {
    width = next;
    act(() => {
      for (const { callback, observer } of observers) callback([], observer);
    });
  };
}

/** The device's pointer: one that can hover (a mouse), or none (a touch screen). */
function pointer(canHover: boolean) {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: canHover && query === HOVER_MEDIA_QUERY,
    media: query,
    onchange: null,
    addEventListener() {},
    removeEventListener() {},
    addListener() {},
    removeListener() {},
    dispatchEvent: () => false,
  }));
}

async function tooltipOnHover(text: string): Promise<HTMLElement | null> {
  fireEvent(screen.getByText(text), new MouseEvent('mouseenter', { bubbles: true }));
  await act(async () => {
    await new Promise(resolve => setTimeout(resolve, 20));
  });
  return screen.queryByRole('tooltip');
}

beforeEach(() => pointer(true));

afterEach(() => {
  vi.unstubAllGlobals();
  delete (HTMLElement.prototype as unknown as Record<string, unknown>).clientWidth;
});

const KB = { label: 'Knowledge Base', href: '/knowledge-base' };
const DOCS = { label: 'Docs', href: '/knowledge-base/docs' };
const CURRENT = 'Printer offline guide';
/** Room for the labels at the ladder's last step: "Kn.." / "Do.." / "Print…" (+ two separators, four gaps, 1px). */
const LAST_STEP_ROW = 139 + 2 * 10 + 4 * 8 + 1;

/** The page header's breadcrumbs (CU-17tkuw6dnq7). */
describe('PageBreadcrumbs', () => {
  it('draws the parents as grey links and the page in the primary colour, "/" between them', () => {
    row(1000);
    render(
      <PageBreadcrumbs
        parents={[{ label: 'Devices', href: '/devices' }]}
        current="Remote shell"
        measureText={measure}
      />,
    );
    const link = screen.getByRole('link', { name: 'Devices' });
    expect(link.getAttribute('href')).toBe('/devices');
    expect(link.className).toContain('hover:text-ods-text-primary');
    const list = screen.getByRole('list');
    expect(list.className).toContain('text-ods-text-panel-secondary');
    expect(list.className).toContain('text-shell-body');
    expect(list.className).toContain('gap-[var(--spacing-system-xsf)]');
    const current = screen.getByText('Remote shell');
    expect(current.getAttribute('aria-current')).toBe('page');
    expect(current.className).toContain('text-ods-text-primary');
    expect(current.className).toContain('font-medium');
    const separator = screen.getByText('/');
    expect(separator.getAttribute('aria-hidden')).toBe('true');
    expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('0');
  });

  it("hands a plain click to the host; a modifier click is the browser's (a new tab)", () => {
    row(1000);
    const onClick = vi.fn();
    render(
      // jsdom cannot follow a link: the page stays, after the crumb's own handler has run.
      <div onClick={event => event.preventDefault()}>
        <PageBreadcrumbs parents={[{ ...KB, onClick }]} current={CURRENT} measureText={measure} />
      </div>,
    );
    const link = screen.getByRole('link', { name: 'Knowledge Base' });
    fireEvent.click(link);
    expect(onClick).toHaveBeenCalledOnce();
    fireEvent.click(link, { metaKey: true });
    fireEvent.click(link, { ctrlKey: true });
    fireEvent.click(link, { shiftKey: true });
    expect(onClick).toHaveBeenCalledOnce();
  });

  it('opens a level as the user left it when the host gives no click of its own, once the page lets go', () => {
    row(1000);
    vi.stubGlobal('navigation', {
      currentEntry: { index: 1 },
      entries: () =>
        [`${KB.href}?q=vpn&page=2`, '/here'].map(path => ({ url: new URL(path, window.location.href).href })),
    });
    const { rerender } = render(
      <PageBreadcrumbs parents={[KB]} current={CURRENT} measureText={measure} onLeave={() => false} />,
    );
    fireEvent.click(screen.getByRole('link', { name: 'Knowledge Base' }));
    expect(mockPush).not.toHaveBeenCalled();
    rerender(<PageBreadcrumbs parents={[KB]} current={CURRENT} measureText={measure} />);
    fireEvent.click(screen.getByRole('link', { name: 'Knowledge Base' }));
    expect(mockPush).toHaveBeenCalledExactlyOnceWith(`${KB.href}?q=vpn&page=2`);
    vi.unstubAllGlobals();
  });

  it('shrinks by the ladder: at the last step the parents are 2 letters + ".."', () => {
    row(LAST_STEP_ROW);
    render(<PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />);
    expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('5');
    // Each keeps its whole name as its accessible name.
    expect(screen.getByRole('link', { name: 'Knowledge Base' })).toHaveTextContent(/^Kn\.\.$/);
    expect(screen.getByRole('link', { name: 'Docs' })).toHaveTextContent(/^Do\.\.$/);
    expect(screen.getByText('Print…').getAttribute('aria-label')).toBe(CURRENT);
  });

  it('shows a shortened parent its whole name in a tooltip, and a whole one none', async () => {
    row(LAST_STEP_ROW);
    const { unmount } = render(<PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />);
    expect(await tooltipOnHover('Kn..')).toHaveTextContent('Knowledge Base');
    unmount();

    row(1000);
    render(<PageBreadcrumbs parents={[KB]} current={CURRENT} measureText={measure} />);
    expect(await tooltipOnHover('Knowledge Base')).toBeNull();
  });

  it('offers no tooltip to a touch screen, and keeps the whole name as the accessible name', async () => {
    pointer(false);
    row(LAST_STEP_ROW);
    render(<PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />);
    expect(await tooltipOnHover('Kn..')).toBeNull();
    expect(screen.getByRole('link', { name: 'Knowledge Base' })).toBeInTheDocument();
  });

  it('draws a level still being read as a bar, and the rest as usual', () => {
    row(1000);
    render(
      <PageBreadcrumbs
        parents={[{ label: '', href: '/devices/1', loading: true }]}
        current="Remote shell"
        measureText={measure}
      />,
    );
    // No link but the page itself; the level keeps its place and its separator.
    expect(screen.getAllByRole('link')).toEqual([screen.getByRole('link', { current: 'page' })]);
    expect(screen.getAllByText('/')).toHaveLength(1);
    expect(screen.getByRole('link', { current: 'page' })).toHaveTextContent('Remote shell');
  });

  it('keeps two levels with one link apart (a level read later beside its section)', () => {
    row(1000);
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    render(
      <PageBreadcrumbs
        parents={[
          { label: 'Scripts', href: '/scripts' },
          { label: '', href: '/scripts', loading: true },
        ]}
        current="Script Execution Details"
        measureText={measure}
      />,
    );
    expect(screen.getAllByText('/')).toHaveLength(2);
    expect(error.mock.calls.flat().join(' ')).not.toContain('same key');
    error.mockRestore();
  });

  it('draws the page as a bar while its name is read', () => {
    row(1000);
    render(<PageBreadcrumbs parents={[KB]} current="" currentLoading measureText={measure} />);
    expect(screen.queryByRole('link', { current: 'page' })).toBeNull();
    expect(screen.getByRole('link', { name: 'Knowledge Base' })).toBeInTheDocument();
  });

  it('renders again on a resize only when the drawn trail changes (WEBVIEW-002)', () => {
    const resize = row(1000);
    const commits = vi.fn();
    render(
      <Profiler id="trail" onRender={commits}>
        <PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />
      </Profiler>,
    );
    expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('0');
    const settled = commits.mock.calls.length;
    // Everything still fits: the trail draws the same at every one of these widths.
    for (const px of [990, 900, 800, 600]) resize(px);
    expect(commits).toHaveBeenCalledTimes(settled);
    resize(LAST_STEP_ROW);
    expect(commits.mock.calls.length).toBeGreaterThan(settled);
    expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('5');
  });

  it('draws every crumb whole until the row is measured (the server, the first render)', () => {
    // The setup's ResizeObserver never fires.
    render(<PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />);
    expect(screen.getByRole('navigation').hasAttribute('data-step')).toBe(false);
    expect(screen.getByRole('link', { name: 'Knowledge Base' })).toHaveTextContent('Knowledge Base');
    expect(screen.getByText(CURRENT).className).toContain('truncate');
  });
  describe('a trail too deep for the last step (CU-17tkuw6e71m)', () => {
    const SEVEN = ['Knowledge Base', 'Engineering', 'Platform', 'Runbooks', 'Printers', 'Office', 'Floor 2'].map(
      (label, i) => ({ label, href: `/knowledge-base/folders?id=${i}` }),
    );

    it('folds the middle levels into one "…" button and keeps the rest as links', () => {
      row(401);
      render(<PageBreadcrumbs parents={SEVEN} current={CURRENT} measureText={measure} />);
      expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('6');
      expect(screen.getByRole('button', { name: 'Hidden levels: Engineering, Platform' })).toHaveTextContent('…');
      expect(screen.queryByRole('link', { name: 'Engineering' })).toBeNull();
      expect(screen.getByRole('link', { name: 'Runbooks' })).toHaveAttribute('href', '/knowledge-base/folders?id=3');
      // One separator per crumb: five parents, the "…" crumb.
      expect(screen.getAllByText('/')).toHaveLength(6);
    });

    it('opens a menu of links to the folded levels by keyboard', async () => {
      row(401);
      render(<PageBreadcrumbs parents={SEVEN} current={CURRENT} measureText={measure} />);
      fireEvent.keyDown(screen.getByRole('button', { name: /Hidden levels/ }), { key: 'Enter' });
      expect(await screen.findByRole('menuitem', { name: 'Engineering' })).toHaveAttribute(
        'href',
        '/knowledge-base/folders?id=1',
      );
      expect(screen.getByRole('menuitem', { name: 'Platform' })).toHaveAttribute(
        'href',
        '/knowledge-base/folders?id=2',
      );
    });

    it("hands a plain click on a folded level to the host, as a drawn one does; a modifier click is the browser's", async () => {
      row(401);
      const onClick = vi.fn((event: { preventDefault: () => void }) => event.preventDefault());
      const parents = SEVEN.map((parent, i) => (i === 1 ? { ...parent, onClick } : parent));
      render(<PageBreadcrumbs parents={parents} current={CURRENT} measureText={measure} />);
      const openMenu = () => fireEvent.keyDown(screen.getByRole('button', { name: /Hidden levels/ }), { key: 'Enter' });

      openMenu();
      // The host's preventDefault keeps the menu's link from navigating: the host routes it.
      expect(fireEvent.click(await screen.findByRole('menuitem', { name: 'Engineering' }))).toBe(false);
      expect(onClick).toHaveBeenCalledOnce();

      openMenu();
      fireEvent.click(await screen.findByRole('menuitem', { name: 'Engineering' }), { metaKey: true });
      expect(onClick).toHaveBeenCalledOnce();
    });

    it('opens the same menu on a touch screen, which has no tooltips', async () => {
      pointer(false);
      row(401);
      render(<PageBreadcrumbs parents={SEVEN} current={CURRENT} measureText={measure} />);
      fireEvent.pointerDown(screen.getByRole('button', { name: /Hidden levels/ }), { button: 0, pointerType: 'touch' });
      expect(await screen.findByRole('menuitem', { name: 'Engineering' })).toBeInTheDocument();
    });

    describe('from the keyboard (CU-17tkuw6fm0v)', () => {
      const trigger = () => screen.getByRole('button', { name: /Hidden levels/ });
      const level = (name: string) => screen.getByRole('menuitem', { name });

      async function openByKeyboard() {
        trigger().focus();
        fireEvent.keyDown(trigger(), { key: 'Enter' });
        await waitFor(() => expect(level('Engineering')).toHaveFocus());
      }

      it('gives the first level the focus when Enter opens the menu, and the arrows move it between levels', async () => {
        row(401);
        render(<PageBreadcrumbs parents={SEVEN} current={CURRENT} measureText={measure} />);
        await openByKeyboard();
        expect(screen.getByRole('menu')).toContainElement(level('Engineering'));

        fireEvent.keyDown(level('Engineering'), { key: 'ArrowDown' });
        expect(level('Platform')).toHaveFocus();
        fireEvent.keyDown(level('Platform'), { key: 'ArrowDown' });
        expect(level('Engineering')).toHaveFocus();
        fireEvent.keyDown(level('Engineering'), { key: 'ArrowUp' });
        expect(level('Platform')).toHaveFocus();
        fireEvent.keyDown(level('Platform'), { key: 'Home' });
        expect(level('Engineering')).toHaveFocus();
        fireEvent.keyDown(level('Engineering'), { key: 'End' });
        expect(level('Platform')).toHaveFocus();
      });

      it('opens a level on Space as on a click: the host routes it and the menu closes', async () => {
        row(401);
        const onClick = vi.fn((event: { preventDefault: () => void }) => event.preventDefault());
        const parents = SEVEN.map((parent, i) => (i === 2 ? { ...parent, onClick } : parent));
        render(<PageBreadcrumbs parents={parents} current={CURRENT} measureText={measure} />);
        await openByKeyboard();

        fireEvent.keyDown(level('Engineering'), { key: 'ArrowDown' });
        fireEvent.keyDown(level('Platform'), { key: ' ' });
        expect(onClick).toHaveBeenCalledOnce();
        await waitFor(() => expect(screen.queryByRole('menu')).toBeNull());
      });

      it('keeps each level a link to its folder, so Enter follows it', async () => {
        row(401);
        render(<PageBreadcrumbs parents={SEVEN} current={CURRENT} measureText={measure} />);
        await openByKeyboard();
        expect(level('Engineering').tagName).toBe('A');
        expect(level('Engineering')).toHaveAttribute('href', '/knowledge-base/folders?id=1');
      });

      it('closes on Escape and gives the focus back to "…"', async () => {
        row(401);
        render(<PageBreadcrumbs parents={SEVEN} current={CURRENT} measureText={measure} />);
        await openByKeyboard();
        fireEvent.keyDown(level('Engineering'), { key: 'Escape' });
        await waitFor(() => expect(screen.queryByRole('menu')).toBeNull());
        expect(trigger()).toHaveFocus();
      });
    });
  });

  describe('a row narrower than the last step (CU-17tkuw6egnh)', () => {
    // "Kn.." and "Do.." are 28px, "Print…" 60px, "…" 10px; a crumb's separator and gaps 26px; 1px kept free.
    const strip = () => screen.getByRole('navigation');

    it("folds the page's own parent, the module staying first and the page keeping its 5 characters", () => {
      row(153);
      render(<PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />);
      expect(strip().getAttribute('data-step')).toBe('6');
      const folded = screen.getByRole('button', { name: 'Hidden levels: Docs' });
      expect(folded).toHaveTextContent('…');
      expect(screen.getByRole('link', { name: 'Knowledge Base' })).toHaveTextContent(/^Kn\.\.$/);
      expect(screen.getByText('Print…')).toBeInTheDocument();
      // The first crumb never moves.
      expect(strip().textContent).toBe('Kn../…/Print…');
    });

    it('leaves the page out when even its first letter does not fit, ending in the "…" and never in "/"', async () => {
      // "Kn.." (28) + "…" (10) + two crumbs' separators and gaps (52) + "P…" (20) = 110, with 1px kept free.
      row(111);
      const { unmount } = render(<PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />);
      expect(strip().textContent).toBe('Kn../…/P…');
      unmount();
      row(110);
      render(<PageBreadcrumbs parents={[KB, DOCS]} current={CURRENT} measureText={measure} />);
      expect(strip().textContent).toBe('Kn../…');
      expect(screen.queryAllByText('/')).toHaveLength(1);
      fireEvent.keyDown(screen.getByRole('button', { name: /Hidden levels/ }), { key: 'Enter' });
      expect(await screen.findByRole('menuitem', { name: 'Docs' })).toHaveAttribute('href', '/knowledge-base/docs');
    });

    it('never folds a single parent: with the page left out the trail ends in it, not in "/"', () => {
      row(60);
      render(<PageBreadcrumbs parents={[KB]} current={CURRENT} measureText={measure} />);
      expect(screen.queryByRole('button', { name: /Hidden levels/ })).toBeNull();
      expect(screen.getByRole('link', { name: 'Knowledge Base' })).toHaveTextContent(/^Kn\.\.$/);
      expect(strip().textContent).toBe('Kn..');
      expect(screen.queryAllByText('/')).toHaveLength(0);
    });

    it('keeps one "…" when a level still being read sits between two folded ones', () => {
      row(260);
      render(
        <PageBreadcrumbs
          parents={[
            KB,
            { label: 'Engineering', href: '/knowledge-base/engineering' },
            { label: '', href: '/knowledge-base/loading', loading: true },
            DOCS,
          ]}
          current={CURRENT}
          measureText={measure}
        />,
      );
      expect(screen.getAllByRole('button', { name: /Hidden levels/ })).toHaveLength(1);
      expect(screen.getByRole('button', { name: 'Hidden levels: Engineering, Docs' })).toBeInTheDocument();
      expect(strip().textContent).toBe('Kn../…/Print…');
    });

    it('without the current page folds the last level, rather than leave it out, and keeps the first', () => {
      row(30);
      render(
        <PageBreadcrumbs
          parents={[KB, { label: CURRENT, href: '/knowledge-base/articles?id=1' }]}
          measureText={measure}
        />,
      );
      expect(screen.getByRole('button', { name: `Hidden levels: ${CURRENT}` })).toBeInTheDocument();
      expect(strip().textContent).toBe('Kn../…');
    });
  });

  describe('without the current page: the levels alone (CU-17tkuw6e71m)', () => {
    const GUIDE = { label: CURRENT, href: '/knowledge-base/articles?id=1' };

    it('ends at the last level, still a link, with no separator after it', () => {
      row(1000);
      render(<PageBreadcrumbs parents={[KB, DOCS]} measureText={measure} />);
      expect(screen.getAllByRole('link').map(link => link.textContent)).toEqual(['Knowledge Base', 'Docs']);
      expect(screen.getByRole('link', { name: 'Docs' })).toHaveAttribute('href', '/knowledge-base/docs');
      expect(screen.queryByRole('link', { current: 'page' })).toBeNull();
      expect(screen.getAllByText('/')).toHaveLength(1);
      expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('0');
    });

    it('shrinks the last level as the page would be: at the last step "Print…", its whole name kept', () => {
      row(LAST_STEP_ROW);
      render(<PageBreadcrumbs parents={[KB, DOCS, GUIDE]} measureText={measure} />);
      expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('5');
      expect(screen.getByRole('link', { name: 'Knowledge Base' })).toHaveTextContent(/^Kn\.\.$/);
      expect(screen.getByRole('link', { name: 'Docs' })).toHaveTextContent(/^Do\.\.$/);
      expect(screen.getByRole('link', { name: CURRENT })).toHaveTextContent(/^Print…$/);
    });

    it('folds a deep trail as it would with the page, keeping the last level a link', () => {
      const levels = ['Knowledge Base', 'Engineering', 'Platform', 'Runbooks', 'Printers', 'Office', 'Floor 2'].map(
        (label, i) => ({ label, href: `/knowledge-base/folders?id=${i}` }),
      );
      row(401);
      render(<PageBreadcrumbs parents={[...levels, GUIDE]} measureText={measure} />);
      expect(screen.getByRole('navigation').getAttribute('data-step')).toBe('6');
      expect(screen.getByRole('button', { name: 'Hidden levels: Engineering, Platform' })).toBeInTheDocument();
      expect(screen.getByRole('link', { name: CURRENT })).toHaveAttribute('href', GUIDE.href);
      // One separator after every crumb but the last: five levels and the "…" crumb.
      expect(screen.getAllByText('/')).toHaveLength(6);
    });

    it('draws a last level still being read as a bar, with no separator after it', () => {
      row(1000);
      render(
        <PageBreadcrumbs
          parents={[KB, { label: '', href: '/knowledge-base/docs', loading: true }]}
          measureText={measure}
        />,
      );
      expect(screen.getAllByRole('link').map(link => link.textContent)).toEqual(['Knowledge Base']);
      expect(screen.getAllByText('/')).toHaveLength(1);
    });
  });
});
