import { fireEvent, render, screen } from '@testing-library/react';
import { type MouseEvent, useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ViewportBreakpoints } from '../../../hooks/ui/use-content-breakpoint';
import type { LeavePage } from '../../navigation/crumb-click';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';
import { PageTrail } from '../page-trail';
import { PageTrailSlot, useColumnCrumbs, useColumnParents } from '../page-trail-slot';
import { TitleBlock } from '../title-block';

const DEVICES = [{ label: 'Devices', href: '/devices' }];
const trail = () => screen.queryByRole('navigation', { name: 'breadcrumb' });

/**
 * A work-area page column whose header draws the breadcrumbs: the page's title block hands its levels to the header, so
 * the page has one trail at every width; outside a slot it draws the row itself, above its title (CU-17tkuw6hyv9).
 */
describe('PageTrailSlot', () => {
  it('outside a slot, the title block draws its trail: the levels, then the title, at every width', () => {
    render(<TitleBlock title="Recording" breadcrumbs={DEVICES} />);
    expect(trail()).toHaveTextContent('Devices/Recording');
    expect(trail()).not.toHaveClass('hidden');
    expect(screen.getByRole('link', { name: 'Devices' })).toHaveAttribute('href', '/devices');
  });

  it('draws no trail for a page that names no levels', () => {
    render(<TitleBlock title="Devices" />);
    expect(trail()).toBeNull();
  });

  it('inside a slot, the levels go to the header and nothing is drawn in the page', () => {
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <TitleBlock title="Recording" breadcrumbs={DEVICES} />
      </PageTrailSlot>,
    );
    expect(trail()).toBeNull();
    expect(screen.getByText('Devices / Recording')).toBeInTheDocument();
  });

  it('a page that draws its own title hands its trail the same way (PageTrail)', () => {
    const page = <PageTrail parents={DEVICES} current="CVE-2026-1" />;
    const { rerender } = render(
      <PageTrailSlot>
        <HeaderCrumbs />
        {page}
      </PageTrailSlot>,
    );
    expect(trail()).toBeNull();
    expect(screen.getByText('Devices / CVE-2026-1')).toBeInTheDocument();
    rerender(page);
    expect(trail()).toHaveTextContent('Devices/CVE-2026-1');
  });

  it('a disabled slot changes nothing', () => {
    render(
      <PageTrailSlot enabled={false}>
        <HeaderCrumbs />
        <TitleBlock title="Recording" breadcrumbs={DEVICES} />
      </PageTrailSlot>,
    );
    expect(screen.getByText('no crumbs')).toBeInTheDocument();
    expect(trail()).toHaveTextContent('Devices/Recording');
  });

  it('a page without levels of its own is told apart from a main page: an empty list is a trail', () => {
    const { rerender } = render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <TitleBlock title="Devices" />
      </PageTrailSlot>,
    );
    expect(screen.getByText('no crumbs')).toBeInTheDocument();
    rerender(
      <PageTrailSlot>
        <HeaderCrumbs />
        <TitleBlock title="Printer" breadcrumbs={[]} />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Printer', { selector: 'span' })).toBeInTheDocument();
  });

  it('the trail goes when its page goes', () => {
    function Page() {
      const [shown, setShown] = useState(true);
      return (
        <>
          <button type="button" onClick={() => setShown(false)}>
            leave
          </button>
          {shown && <TitleBlock title="Recording" breadcrumbs={DEVICES} />}
        </>
      );
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Page />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Devices / Recording')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'leave' }));
    expect(screen.getByText('no crumbs')).toBeInTheDocument();
  });

  it('window chrome opened from the column keeps its own trail', () => {
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <ViewportBreakpoints>
          <TitleBlock title="In a modal" breadcrumbs={DEVICES} />
        </ViewportBreakpoints>
      </PageTrailSlot>,
    );
    expect(screen.getByText('no crumbs')).toBeInTheDocument();
    expect(trail()).toHaveTextContent('Devices/In a modal');
  });

  it('turning the slot off gives the page its own trail again', () => {
    function Host() {
      const [enabled, setEnabled] = useState(true);
      return (
        <PageTrailSlot enabled={enabled}>
          <button type="button" onClick={() => setEnabled(false)}>
            one column
          </button>
          <HeaderCrumbs />
          <TitleBlock title="Recording" breadcrumbs={DEVICES} />
        </PageTrailSlot>
      );
    }
    render(<Host />);
    expect(trail()).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'one column' }));
    expect(screen.getByText('no crumbs')).toBeInTheDocument();
    expect(trail()).toHaveTextContent('Devices/Recording');
  });

  it('says so when a page names its levels twice, and draws the ones of its title block', () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    function Page() {
      useColumnParents([{ label: 'Printer', href: '/devices/details?id=1' }]);
      return <TitleBlock title="Recording" breadcrumbs={DEVICES} />;
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Page />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Devices / Recording')).toBeInTheDocument();
    expect(error).toHaveBeenCalledWith(expect.stringContaining('names its levels twice'));
    error.mockRestore();
  });
});

/**
 * What a header drawing breadcrumbs reads (CU-17tkuw6dnq7): the levels, then the page's title.
 */
function HeaderCrumbs() {
  const crumbs = useColumnCrumbs();
  if (!crumbs) return <span>no crumbs</span>;
  const levels = crumbs.parents.map(parent => (parent.loading ? '[bar]' : parent.label));
  const title = crumbs.titleLoading ? '[bar]' : (crumbs.title ?? '(none)');
  return (
    <>
      <span>{[...levels, title].join(' / ')}</span>
      <button type="button" onClick={() => void crumbs.onLeave?.('/')}>
        leave by a crumb
      </button>
    </>
  );
}

function PageWithLevels({
  parents,
  title = 'Remote shell',
  loading,
  onLeave,
}: {
  parents: PageBreadcrumbParent[];
  title?: string;
  loading?: boolean;
  onLeave?: LeavePage;
}) {
  useColumnParents(parents, { onLeave });
  return <TitleBlock title={title} loading={loading} breadcrumbs={[]} />;
}

const DEVICE: PageBreadcrumbParent = { label: 'Printer', href: '/devices/details/1' };

describe('PageTrailSlot crumbs', () => {
  it("hands the page's title along with its levels", () => {
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <TitleBlock title="Recording" breadcrumbs={[]} />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Recording', { selector: 'span' })).toBeInTheDocument();
  });

  it('adds the levels the page passes, before its title', () => {
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Printer / Remote shell')).toBeInTheDocument();
  });

  it('a level read later replaces its bar, and a new array with the same levels changes nothing', () => {
    function Page() {
      const [loaded, setLoaded] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setLoaded(true)}>
            loaded
          </button>
          <PageWithLevels parents={[loaded ? DEVICE : { label: '', href: DEVICE.href, loading: true }]} />
        </>
      );
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Page />
      </PageTrailSlot>,
    );
    expect(screen.getByText('[bar] / Remote shell')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'loaded' }));
    expect(screen.getByText('Printer / Remote shell')).toBeInTheDocument();
  });

  it('draws no levels beside a page without a title', () => {
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} title="" />
      </PageTrailSlot>,
    );
    expect(screen.getByText('(none)')).toBeInTheDocument();
  });

  it('keeps the levels while the title is read', () => {
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} title="" loading />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Printer / [bar]')).toBeInTheDocument();
  });

  it("runs the page's latest onLeave when a crumb leaves it", () => {
    const calls: string[] = [];
    function Page() {
      const [n, setN] = useState(0);
      return (
        <>
          <button type="button" onClick={() => setN(v => v + 1)}>
            rerender
          </button>
          <PageWithLevels parents={[DEVICE]} onLeave={() => calls.push(`leave ${n}`)} />
        </>
      );
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Page />
      </PageTrailSlot>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'rerender' }));
    fireEvent.click(screen.getByRole('button', { name: 'leave by a crumb' }));
    expect(calls).toEqual(['leave 1']);
  });

  it('updates a page in place: an earlier one whose title changes stays behind the page on screen', () => {
    function Pages() {
      const [earlier, setEarlier] = useState('Leaving');
      return (
        <>
          <button type="button" onClick={() => setEarlier('Leaving, renamed')}>
            rename
          </button>
          <TitleBlock title={earlier} breadcrumbs={[]} />
          <TitleBlock title="On screen" breadcrumbs={[]} />
        </>
      );
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Pages />
      </PageTrailSlot>,
    );
    expect(screen.getByText('On screen', { selector: 'span' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'rename' }));
    expect(screen.getByText('On screen', { selector: 'span' })).toBeInTheDocument();
  });

  it('lets a page name its own crumb where its title would repeat its level (an edit page)', () => {
    function EditPage() {
      useColumnParents([{ label: 'Disk check', href: '/monitoring/policy?id=1' }], { current: 'Edit' });
      return <TitleBlock title="Disk check" loading breadcrumbs={[]} />;
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <EditPage />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Disk check / Edit')).toBeInTheDocument();
  });

  it("keeps a leaving page's levels and onLeave to it: the page on screen has none of its own", () => {
    const leave = vi.fn();
    function Pages() {
      const [next, setNext] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setNext(true)}>
            next
          </button>
          <PageWithLevels parents={[DEVICE]} onLeave={leave} />
          {next && <TitleBlock title="Devices list" breadcrumbs={[]} />}
        </>
      );
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Pages />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Printer / Remote shell')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'next' }));
    expect(screen.getByText('Devices list', { selector: 'span' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'leave by a crumb' }));
    expect(leave).not.toHaveBeenCalled();
  });

  it('shows the page on screen its own levels while an earlier one leaves', () => {
    const SCRIPT: PageBreadcrumbParent = { label: 'Clear temp files', href: '/scripts/details?id=7' };
    function Pages() {
      const [next, setNext] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setNext(true)}>
            next
          </button>
          <PageWithLevels parents={[DEVICE]} />
          {next && <PageWithLevels parents={[SCRIPT]} title="Run Script" />}
        </>
      );
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Pages />
      </PageTrailSlot>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'next' }));
    expect(screen.getByText('Clear temp files / Run Script')).toBeInTheDocument();
  });

  it('keeps the levels of a page alone whose title registers again after them', () => {
    function Page() {
      const [mount, setMount] = useState(0);
      useColumnParents([DEVICE]);
      return (
        <>
          <button type="button" onClick={() => setMount(n => n + 1)}>
            remount the title
          </button>
          <TitleBlock key={mount} title="Remote shell" breadcrumbs={[]} />
        </>
      );
    }
    render(
      <PageTrailSlot>
        <HeaderCrumbs />
        <Page />
      </PageTrailSlot>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'remount the title' }));
    expect(screen.getByText('Printer / Remote shell')).toBeInTheDocument();
  });

  it('a disabled slot hands nothing', () => {
    render(
      <PageTrailSlot enabled={false}>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} />
      </PageTrailSlot>,
    );
    expect(screen.getByText('no crumbs')).toBeInTheDocument();
  });
  it("lets a page replace its column's module as the first crumb (CU-17tkuw6e71m)", () => {
    function SectionReader() {
      const crumbs = useColumnCrumbs();
      return <span>{crumbs?.section ? `${crumbs.section.label} → ${crumbs.section.href}` : 'module'}</span>;
    }
    function TrashPage() {
      useColumnParents([{ label: 'Acme', href: '/customers/details?id=7' }], {
        section: { label: 'Customers', href: '/customers' },
      });
      return <TitleBlock title="Trash" breadcrumbs={[]} />;
    }
    render(
      <PageTrailSlot>
        <SectionReader />
        <TrashPage />
      </PageTrailSlot>,
    );
    expect(screen.getByText('Customers → /customers')).toBeInTheDocument();
  });

  it("hands a level's own click to the header, the latest one, without registering again (CU-17tkuw6e71m)", () => {
    const first = vi.fn();
    const second = vi.fn();
    function ClickReader() {
      const crumbs = useColumnCrumbs();
      const level = crumbs?.parents[0];
      return (
        <button type="button" onClick={event => level?.onClick?.(event as unknown as MouseEvent<HTMLAnchorElement>)}>
          {level?.onClick ? 'clicks its own way' : 'host click'}
        </button>
      );
    }
    function Page() {
      const [later, setLater] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setLater(true)}>
            later
          </button>
          <PageWithLevels
            parents={[{ label: 'Audit log', href: '/logs-page?tab=audit', onClick: later ? second : first }]}
          />
        </>
      );
    }
    render(
      <PageTrailSlot>
        <ClickReader />
        <Page />
      </PageTrailSlot>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'later' }));
    fireEvent.click(screen.getByRole('button', { name: 'clicks its own way' }));
    expect(first).not.toHaveBeenCalled();
    expect(second).toHaveBeenCalledOnce();
  });

  it("hands the header the param that names the page's record", () => {
    const params: (string | undefined)[] = [];
    function Reader() {
      params.push(useColumnCrumbs()?.recordParam);
      return null;
    }
    render(
      <PageTrailSlot>
        <Reader />
        <PageTrail parents={DEVICES} current="The story" recordParam="story" />
      </PageTrailSlot>,
    );
    expect(params[params.length - 1]).toBe('story');
  });

  it('hands the header where else a level is shown', () => {
    const shown: (boolean | undefined)[] = [];
    function Reader() {
      const level = useColumnCrumbs()?.parents[0];
      shown.push(level?.shownAt?.(new URL('https://tenant.example/devices/details?tab=activity')));
      return null;
    }
    render(
      <PageTrailSlot>
        <Reader />
        <PageWithLevels
          parents={[{ label: 'Audit log', href: '/logs-page', shownAt: page => page.searchParams.has('tab') }]}
        />
      </PageTrailSlot>,
    );
    expect(shown[shown.length - 1]).toBe(true);
  });
});
