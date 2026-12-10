import { render, fireEvent, screen } from '@testing-library/react';
import { describe, it, expect, beforeAll, vi } from 'vitest';
import { mockPush, mockReplace, mockSearchParams, setMockSearchParams } from '../../../../vitest.setup';
import { registerNavigation } from '../../../embed-shims/next-navigation';
import {
  TabNavigation,
  TabNavigationVariantProvider,
  type TabItem,
  type TabNavigationUrlSyncOptions,
} from '../tab-navigation';

beforeAll(() => {
  // jsdom ships no ResizeObserver; the tab strip observes itself on mount to
  // keep the edge fades and the underline in sync with its own width.
  globalThis.ResizeObserver = class {
    observe() {}
    unobserve() {}
    disconnect() {}
  };
});

const TABS: TabItem[] = [
  { id: 'general', label: 'General' },
  { id: 'software', label: 'Software' },
];

/**
 * Renders with `urlSync` and reports the tab id the BODY was last rendered with
 * — the one thing a consumer actually observes, and the value the deferred
 * render settles on once React has flushed.
 */
function renderNav(tabs: TabItem[]) {
  let seen = '__never-rendered__';
  const element = (next: TabItem[]) => (
    <TabNavigation tabs={next} urlSync>
      {active => {
        seen = active;
        return null;
      }}
    </TabNavigation>
  );
  const utils = render(element(tabs));
  return {
    get active() {
      return seen;
    },
    rerenderWith(next: TabItem[]) {
      utils.rerender(element(next));
    },
  };
}

describe('TabNavigation with urlSync', () => {
  describe('a tab list that arrives late', () => {
    // The sync effect is guarded on the URL value changing, so that our own
    // `router.replace` doesn't come back looking like someone else's edit. The
    // guard must not also swallow the tabs themselves arriving — an empty list
    // resolves to no active tab, and the URL never moves again to correct it.
    it('applies the deep-linked tab once the tabs arrive', () => {
      setMockSearchParams(new URLSearchParams('tab=software'));
      const nav = renderNav([]);
      expect(nav.active).toBe('');

      nav.rerenderWith(TABS);
      expect(nav.active).toBe('software');
    });

    it('falls back to the first tab once the tabs arrive', () => {
      const nav = renderNav([]);
      expect(nav.active).toBe('');

      nav.rerenderWith(TABS);
      expect(nav.active).toBe('general');
    });

    it('leaves a tab the user picked alone when the tabs array is merely re-created', () => {
      const nav = renderNav(TABS);
      fireEvent.click(screen.getByText('Software'));
      expect(nav.active).toBe('software');

      // Same ids, new array + new Set identity — what a consumer passing an
      // inline literal produces on every one of its renders.
      nav.rerenderWith([...TABS]);
      expect(nav.active).toBe('software');
    });
  });

  describe('clicking a tab', () => {
    // The regression this component was rewritten for: state moves on click,
    // `router.replace` lands a tick or more later, and an effect comparing the
    // state against the URL in between would read the tab just LEFT and push
    // the tab back to it.
    it('does not revert before the navigation lands', () => {
      const nav = renderNav(TABS);
      fireEvent.click(screen.getByText('Software'));

      // The URL has deliberately NOT been updated here — this is the window in
      // which the old effect fought its own click.
      expect(nav.active).toBe('software');
    });

    it('writes the tab to the URL without scrolling to the top', () => {
      renderNav(TABS);
      fireEvent.click(screen.getByText('Software'));

      expect(mockReplace).toHaveBeenCalledWith('/?tab=software', { scroll: false });
    });

    it('stays put when its own write finally lands', () => {
      const nav = renderNav(TABS);
      fireEvent.click(screen.getByText('Software'));

      setMockSearchParams(new URLSearchParams('tab=software'));
      nav.rerenderWith(TABS);
      expect(nav.active).toBe('software');
    });

    // Two clicks inside one navigation: the FIRST write lands while the second
    // is still in flight. Arriving out of step like that, it is indistinguishable
    // from an external change unless the component remembers what it wrote.
    it('ignores an earlier write landing after a second click', () => {
      const nav = renderNav(TABS);
      fireEvent.click(screen.getByText('Software'));
      fireEvent.click(screen.getByText('General'));
      expect(nav.active).toBe('general');

      setMockSearchParams(new URLSearchParams('tab=software'));
      nav.rerenderWith(TABS);
      expect(nav.active).toBe('general');

      setMockSearchParams(new URLSearchParams('tab=general'));
      nav.rerenderWith(TABS);
      expect(nav.active).toBe('general');
    });

    it('keeps unrelated query params', () => {
      setMockSearchParams(new URLSearchParams('page=2&tab=general'));
      renderNav(TABS);
      fireEvent.click(screen.getByText('Software'));

      expect(mockReplace).toHaveBeenCalledWith('/?page=2&tab=software', { scroll: false });
    });
  });

  describe('an external URL change', () => {
    it('moves the tab (back/forward, or a link into a tab)', () => {
      setMockSearchParams(new URLSearchParams('tab=general'));
      const nav = renderNav(TABS);
      expect(nav.active).toBe('general');

      setMockSearchParams(new URLSearchParams('tab=software'));
      nav.rerenderWith(TABS);
      expect(nav.active).toBe('software');
    });

    it('falls back when the URL names a tab that does not exist', () => {
      setMockSearchParams(new URLSearchParams('tab=general'));
      const nav = renderNav(TABS);

      setMockSearchParams(new URLSearchParams('tab=nonsense'));
      nav.rerenderWith(TABS);
      expect(nav.active).toBe('general');
    });
  });

  describe('with sync options', () => {
    function renderWith(options: TabNavigationUrlSyncOptions) {
      let seen = '__never-rendered__';
      render(
        <TabNavigation tabs={TABS} urlSync={options}>
          {active => {
            seen = active;
            return null;
          }}
        </TabNavigation>,
      );
      return {
        get active() {
          return seen;
        },
      };
    }

    it('reads and writes the param it was given, leaving `tab` alone', () => {
      setMockSearchParams(new URLSearchParams('tab=general&view=software'));
      const nav = renderWith({ paramName: 'view' });
      expect(nav.active).toBe('software');

      fireEvent.click(screen.getByText('General'));
      expect(mockReplace).toHaveBeenCalledWith('/?tab=general&view=general', { scroll: false });
    });

    it('pushes a history entry when `replaceState` is off', () => {
      setMockSearchParams(new URLSearchParams('tab=general'));
      renderWith({ replaceState: false });
      fireEvent.click(screen.getByText('Software'));

      expect(mockPush).toHaveBeenCalledWith('/?tab=software', { scroll: false });
      expect(mockReplace).not.toHaveBeenCalled();
    });
  });

  describe('a tab with a badge', () => {
    it('draws the stamp after the label and names the tab with it', () => {
      setMockSearchParams(new URLSearchParams('tab=general'));
      render(
        <TabNavigation tabs={[...TABS, { id: 'logs', label: 'Device Logs', badge: 'Beta' }]} urlSync>
          {() => null}
        </TabNavigation>,
      );

      const tab = screen.getByRole('button', { name: 'Device Logs (Beta)' });
      expect(tab.textContent).toBe('Device LogsBeta');
      // Tabs without a badge keep their label as the accessible name.
      expect(screen.getByRole('button', { name: 'General' }).textContent).toBe('General');
    });
  });

  describe('a tab with a tooltip', () => {
    const NOTE = 'Who did what, seen by every technician.';
    const WITH_NOTE: TabItem[] = [...TABS, { id: 'audit', label: 'Audit log', tooltip: NOTE }];

    it('shows its note on focus and is described by it', async () => {
      setMockSearchParams(new URLSearchParams('tab=general'));
      render(
        <TabNavigation tabs={WITH_NOTE} urlSync>
          {() => null}
        </TabNavigation>,
      );

      const tab = screen.getByRole('button', { name: 'Audit log' });
      expect(screen.queryByRole('tooltip')).toBeNull();
      fireEvent.focus(tab);

      expect((await screen.findByRole('tooltip')).textContent).toBe(NOTE);
      expect(tab).toHaveAccessibleDescription(NOTE);
    });

    it('stays a tab: it opens on click and keeps its open mark', () => {
      const nav = renderNav(WITH_NOTE);
      fireEvent.click(screen.getByRole('button', { name: 'Audit log' }));

      expect(nav.active).toBe('audit');
      expect(mockReplace).toHaveBeenCalledWith('/?tab=audit', { scroll: false });
      // The tooltip's own `data-state` would read "closed": the tab's wins, so the open tab is still marked open.
      expect(screen.getByRole('button', { name: 'Audit log' })).toHaveAttribute('data-state', 'active');
    });

    it('gives a tab without one no tooltip', () => {
      setMockSearchParams(new URLSearchParams('tab=software'));
      render(
        <TabNavigation tabs={WITH_NOTE} urlSync>
          {() => null}
        </TabNavigation>,
      );

      fireEvent.focus(screen.getByRole('button', { name: 'General' }));

      expect(screen.queryByRole('tooltip')).toBeNull();
      expect(screen.getByRole('button', { name: 'General' })).not.toHaveAttribute('data-state');
    });
  });

  describe('the underline', () => {
    it('is sized in real pixels rather than a scaled 1px bar', () => {
      // Regression guard. The underline used to be `w-px` stretched with
      // `scaleX(width)`, which is only exact when one CSS pixel lands on a whole
      // device pixel. At 125%/150% OS scaling or any browser zoom the base is
      // rasterized to the nearest whole device pixel and `scaleX` multiplies
      // that rounding by the tab's width, so the bar rendered visibly shorter or
      // longer than the tab it underlines — while `offsetWidth` had been right
      // all along. Asserting the STYLE (not the pixels, which jsdom has none of)
      // is what keeps the multiplier from coming back.
      const widthSpy = vi.spyOn(HTMLElement.prototype, 'offsetWidth', 'get').mockReturnValue(120);
      const leftSpy = vi.spyOn(HTMLElement.prototype, 'offsetLeft', 'get').mockReturnValue(40);

      try {
        setMockSearchParams(new URLSearchParams('tab=general'));
        render(
          <TabNavigation tabs={TABS} urlSync>
            {() => null}
          </TabNavigation>,
        );

        const underline = screen.getByTestId('tab-navigation-underline');
        expect(underline.style.width).toBe('120px');
        expect(underline.style.transform).toBe('translateX(40px)');
        expect(underline.style.transform).not.toContain('scaleX');
        expect(underline.className).not.toContain('w-px');
      } finally {
        widthSpy.mockRestore();
        leftSpy.mockRestore();
      }
    });
  });

  describe('the variant', () => {
    const ICON_TABS: TabItem[] = [
      { id: 'list', label: 'Scripts List', icon: props => <svg {...props} data-testid="icon-list" /> },
      { id: 'schedules', label: 'Scripts Schedules', icon: props => <svg {...props} data-testid="icon-schedules" /> },
    ];

    function strip() {
      return {
        open: screen.getByRole('button', { name: 'Scripts List' }),
        other: screen.getByRole('button', { name: 'Scripts Schedules' }),
        otherIcon: screen.getByTestId('icon-schedules'),
      };
    }

    it('draws `default` with the open tab marked by the underline alone', () => {
      render(<TabNavigation tabs={ICON_TABS} activeTab="list" onTabChange={() => {}} />);

      const { open, other, otherIcon } = strip();
      expect(open).not.toHaveAttribute('data-emphasis');
      expect(other).not.toHaveAttribute('data-emphasis');
      expect(otherIcon.getAttribute('class')).toContain('group-hover:text-ods-text-primary');
    });

    // Regression guard. The homepage demo's look once replaced the admin's on
    // every strip: the gap and the accent fade were gone, and an inactive tab's
    // icon lit up on hover while its label stayed grey.
    it('draws `admin` with the accent fade, and leaves an inactive icon its colour on hover', () => {
      render(<TabNavigation tabs={ICON_TABS} activeTab="list" onTabChange={() => {}} variant="admin" />);

      const { open, other, otherIcon } = strip();
      // The fade is the tab variant's, drawn for a tab marked `data-emphasis="fade"`: open, and hovered.
      expect(open.getAttribute('data-emphasis')).toBe('fade');
      expect(other.getAttribute('data-emphasis')).toBe('fade');
      expect(open.className).toContain('data-[emphasis=fade]:data-[state=active]:bg-gradient-to-b');
      expect(other.className).toContain('data-[emphasis=fade]:hover:bg-gradient-to-b');
      expect(otherIcon.getAttribute('class')).not.toContain('group-hover:');
    });

    it('takes the variant of the nearest provider, and a strip that names its own keeps it', () => {
      render(
        <TabNavigationVariantProvider variant="admin">
          <TabNavigation tabs={ICON_TABS} activeTab="list" onTabChange={() => {}} />
          <TabNavigation
            tabs={[{ id: 'own', label: 'Own Variant' }]}
            activeTab="own"
            onTabChange={() => {}}
            variant="default"
          />
        </TabNavigationVariantProvider>,
      );

      expect(strip().open.getAttribute('data-emphasis')).toBe('fade');
      expect(screen.getByRole('button', { name: 'Own Variant' })).not.toHaveAttribute('data-emphasis');
    });
  });
});

describe('which bars read the URL', () => {
  // A bar that reads the URL makes Next render its whole page in the browser when the page is prerendered, so a
  // page with a plain controlled tab strip could not be served from a CDN (CU-17tkuw5xp4q).
  it('only a URL-synced bar calls useSearchParams', () => {
    const read = vi.fn(() => mockSearchParams);
    registerNavigation({ useSearchParams: read });
    try {
      const { unmount } = render(<TabNavigation tabs={TABS} activeTab="general" onTabChange={() => {}} />);
      expect(read).not.toHaveBeenCalled();
      unmount();
      render(<TabNavigation tabs={TABS} urlSync />);
      expect(read).toHaveBeenCalled();
    } finally {
      registerNavigation({ useSearchParams: () => mockSearchParams });
    }
  });
});
