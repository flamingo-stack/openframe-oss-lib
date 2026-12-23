/**
 * The sectioned variant (`variant: 'sectioned'`): every group a section of its own,
 * open until folded; the icon toggle (`toggle: 'icon'`); the section slot without
 * its divider (`sectionDivider: false`).
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { NavigationSidebarConfig, NavigationSidebarItem } from '../../../types/navigation';
import { NavigationSidebar } from '../navigation-sidebar';

const icon = <svg />;

function desktop() {
  vi.spyOn(window, 'matchMedia').mockImplementation(
    query =>
      ({
        matches: query === '(min-width: 800px)' || query === '(min-width: 1280px)',
        media: query,
        onchange: null,
        addEventListener: () => undefined,
        removeEventListener: () => undefined,
        addListener: () => undefined,
        removeListener: () => undefined,
        dispatchEvent: () => false,
      }) as MediaQueryList,
  );
}

const items: NavigationSidebarItem[] = [
  {
    id: 'service-desk',
    label: 'Service Desk',
    icon,
    children: [{ id: 'tickets', label: 'Tickets', icon, path: '/tickets' }],
  },
  {
    id: 'fleet',
    label: 'Fleet',
    icon,
    children: [{ id: 'devices', label: 'Devices', icon, path: '/devices' }],
  },
  { id: 'settings', label: 'Settings', icon, path: '/settings', section: 'secondary' },
];

function renderSidebar(config: Partial<NavigationSidebarConfig> = {}) {
  return render(<NavigationSidebar config={{ variant: 'sectioned', items, ...config }} />);
}

const section = (name: string) => screen.getByRole('button', { name });

beforeEach(() => {
  window.localStorage.clear();
  desktop();
});
afterEach(() => vi.restoreAllMocks());

describe('NavigationSidebar sectioned', () => {
  it('opens every section and draws its rows as links', () => {
    renderSidebar();
    expect(section('Service Desk')).toHaveAttribute('aria-expanded', 'true');
    expect(section('Fleet')).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('link', { name: 'Tickets' })).toHaveAttribute('href', '/tickets');
    expect(screen.getByRole('link', { name: 'Settings' })).toBeInTheDocument();
  });

  it('draws the stamp of a row after its label, before its count, and none on a row without one', () => {
    renderSidebar({
      items: [
        {
          id: 'mingo',
          label: 'Mingo',
          icon,
          children: [
            { id: 'memory', label: 'Memory', icon, path: '/memory', badge: 'Beta', unreadCount: 3 },
            { id: 'customization', label: 'Customization', icon, path: '/customization' },
          ],
        },
      ],
    });
    expect(screen.getByRole('link', { name: 'Memory (Beta)' })).toHaveTextContent('MemoryBeta3');
    expect(screen.getByRole('link', { name: 'Customization' })).toHaveTextContent(/^Customization$/);
  });

  it('folds and unfolds a section on its own and keeps the folds', () => {
    const { unmount } = renderSidebar({ groupsStorageKey: 'test.sections' });
    fireEvent.click(section('Fleet'));
    expect(section('Fleet')).toHaveAttribute('aria-expanded', 'false');
    expect(section('Service Desk')).toHaveAttribute('aria-expanded', 'true');
    // Folded rows stay mounted (the fold animates) but leave the tab order and the a11y tree.
    expect(screen.getByRole('group', { name: 'Fleet', hidden: true })).toHaveAttribute('inert');
    expect(JSON.parse(window.localStorage.getItem('test.sections') ?? 'null')).toEqual(['fleet']);
    unmount();
    renderSidebar({ groupsStorageKey: 'test.sections' });
    expect(section('Fleet')).toHaveAttribute('aria-expanded', 'false');
  });

  it('leaves no gap under a folded section', () => {
    renderSidebar();
    // The section box that holds the category button, read from the markup (no node access).
    const sectionBox = (name: string) =>
      new RegExp(`class="([^"]*)"(?: data-folded="true")?><button[^>]*aria-label="${name}"`).exec(
        document.body.innerHTML,
      )?.[1] ?? '';
    expect(sectionBox('Fleet')).not.toMatch(/\bgap-0\b/);
    fireEvent.click(section('Fleet'));
    expect(sectionBox('Fleet')).toMatch(/\bgap-0\b/);
  });

  it('marks a folded section, so the first one ends on the bottom border of the column headers', () => {
    renderSidebar();
    expect(document.body.innerHTML).toContain(
      '[&amp;&gt;:first-child[data-folded]]:pb-[calc(var(--spacing-system-sf)-1px)]',
    );
    expect(document.body.innerHTML).not.toMatch(/data-folded="true"><button[^>]*aria-label="Service Desk"/);
    fireEvent.click(section('Service Desk'));
    expect(document.body.innerHTML).toMatch(/data-folded="true"><button[^>]*aria-label="Service Desk"/);
  });

  it('marks the current page and unfolds its section', () => {
    window.localStorage.setItem('test.sections', JSON.stringify(['fleet']));
    const { rerender } = renderSidebar({ groupsStorageKey: 'test.sections', currentPath: '/tickets' });
    expect(section('Fleet')).toHaveAttribute('aria-expanded', 'false');
    rerender(
      <NavigationSidebar
        config={{ variant: 'sectioned', items, groupsStorageKey: 'test.sections', currentPath: '/devices' }}
      />,
    );
    expect(section('Fleet')).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('link', { name: 'Devices' })).toHaveAttribute('aria-current', 'page');
  });
});

describe('NavigationSidebar sectioned loading', () => {
  const sections = [
    { id: 'service-desk', rows: 2 },
    { id: 'fleet', rows: 3 },
  ];
  /** The placeholder rows a landmark draws: 32px category rows and 40px entry rows, and its section boxes. */
  const shape = (name: string) => {
    const html = screen.getByRole('navigation', { name, hidden: true }).innerHTML;
    const count = (pattern: RegExp) => html.match(pattern)?.length ?? 0;
    return {
      sections: count(/class="flex flex-col [^"]*border-t border-ods-border/g),
      categories: count(/class="flex w-full items-center[^"]* h-8"/g),
      rows: count(/class="flex w-full items-center[^"]* h-10"/g),
    };
  };

  it('draws the sections the host states, each a category row over its rows, and the bottom section', () => {
    renderSidebar({ loading: true, loadingRows: { sections, secondary: 3 } });
    expect(shape('Primary navigation')).toEqual({ sections: 2, categories: 2, rows: 5 });
    expect(shape('Secondary navigation')).toEqual({ sections: 1, categories: 0, rows: 3 });
    expect(screen.queryByRole('link', { name: 'Tickets' })).not.toBeInTheDocument();
  });

  it('draws a section the user folded folded, as the loaded navigation does', () => {
    window.localStorage.setItem('test.sections', JSON.stringify(['fleet']));
    renderSidebar({ loading: true, loadingRows: { sections, secondary: 0 }, groupsStorageKey: 'test.sections' });
    expect(shape('Primary navigation')).toEqual({ sections: 2, categories: 2, rows: 2 });
    expect(screen.getByRole('navigation', { name: 'Primary navigation', hidden: true }).innerHTML).toContain(
      'data-folded="true"',
    );
  });

  it('draws the primary rows as one section when the host states no sections', () => {
    renderSidebar({ loading: true, loadingRows: { primary: 4, secondary: 2 } });
    expect(shape('Primary navigation')).toEqual({ sections: 1, categories: 0, rows: 4 });
    expect(shape('Secondary navigation')).toEqual({ sections: 1, categories: 0, rows: 2 });
  });
});

describe('NavigationSidebar icon toggle', () => {
  it('draws an icon button that collapses and expands', () => {
    const onCollapsedChange = vi.fn();
    const { rerender } = renderSidebar({ toggle: 'icon', collapsed: false, onCollapsedChange });
    fireEvent.click(screen.getByRole('button', { name: 'Hide Menu' }));
    expect(onCollapsedChange).toHaveBeenCalledWith(true);
    rerender(
      <NavigationSidebar
        config={{ variant: 'sectioned', items, toggle: 'icon', collapsed: true, onCollapsedChange }}
      />,
    );
    expect(screen.getByRole('button', { name: 'Show Menu' })).toBeInTheDocument();
  });
});

describe('NavigationSidebar sectionDivider', () => {
  it('keeps the section slot under the tree, with or without the divider', () => {
    renderSidebar({ sectionSlot: <p>chat list</p>, sectionDivider: false });
    expect(screen.getByText('chat list')).toBeInTheDocument();
  });
});

describe('NavigationSidebar panel surface (three-column shell colours)', () => {
  const aside = () => screen.getByRole('complementary', { name: 'Main navigation sidebar' });

  it('draws the panel ground; a left panel takes the subtle border, a right one the default', () => {
    const { unmount } = renderSidebar({ surface: 'panel' });
    expect(aside()).toHaveClass('bg-ods-panel', 'border-ods-border-panel');
    unmount();
    renderSidebar({ surface: 'panel', side: 'right' });
    expect(aside()).toHaveClass('bg-ods-panel', 'border-ods-border');
    expect(aside()).not.toHaveClass('border-ods-border-panel');
  });

  it('keeps the card ground by default', () => {
    renderSidebar();
    expect(aside()).toHaveClass('bg-ods-card');
  });

  it('opens at expandedWidth', () => {
    renderSidebar({ side: 'right', expandedWidth: 200 });
    expect(aside().style.getPropertyValue('--of-navigation-sidebar-end-width')).toBe('200px');
  });

  it('marks the current page with the tint, not the grouped pill', () => {
    renderSidebar({ currentPath: '/devices' });
    const devices = screen.getByRole('link', { name: 'Devices' });
    expect(devices).toHaveClass('bg-ods-accent-tint', 'text-ods-accent');
    expect(devices).not.toHaveClass('bg-ods-accent-secondary');
    expect(screen.getByRole('link', { name: 'Tickets' })).toHaveClass('text-ods-text-primary');
  });
});

describe('NavigationSidebar sectioned icon colours (Figma rail 1408:293333)', () => {
  // The icon is the row's first child span; read it through the row's own markup.
  it('lights a section child icon in the rail only, keeps the bottom section and the category grey', () => {
    const { container } = renderSidebar();
    const html = container.innerHTML;
    // Section child (Tickets): light in the rail, grey from 140px.
    expect(html).toContain('text-ods-text-primary @[140px]/of-nav-sidebar:text-ods-text-panel-secondary');
    // Category row: grey in both widths.
    expect(section('Service Desk')).toHaveClass('text-ods-text-panel-secondary');
  });
});
