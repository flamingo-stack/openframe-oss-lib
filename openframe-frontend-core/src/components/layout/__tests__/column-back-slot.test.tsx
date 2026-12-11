import { fireEvent, render, screen } from '@testing-library/react';
import { type MouseEvent, useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ViewportBreakpoints } from '../../../hooks/ui/use-content-breakpoint';
import {
  type ColumnParent,
  ColumnBackSlot,
  useColumnBack,
  useColumnCrumbs,
  useColumnParents,
} from '../column-back-slot';
import { TitleBlock } from '../title-block';

/**
 * A work-area page column whose header draws the page's Back (CU-17tkuw670yr): the
 * page's `TitleBlock` hands its `backButton` to the header, so the page has one Back
 * at every width; outside a slot nothing changes.
 */
function HeaderBack() {
  const back = useColumnBack();
  return back ? (
    <button type="button" onClick={back.onClick}>
      header {back.label ?? 'Back'}
    </button>
  ) : (
    <span>no header back</span>
  );
}

describe('ColumnBackSlot', () => {
  it('outside a slot, the title block draws its own Back', () => {
    render(<TitleBlock title="Recording" backButton={{ label: 'Back', onClick: vi.fn() }} />);
    expect(screen.getByRole('button', { name: /Back/ })).toBeInTheDocument();
  });

  it('inside a slot, the Back is handed to the header and not drawn in the page', () => {
    const onClick = vi.fn();
    render(
      <ColumnBackSlot>
        <HeaderBack />
        <TitleBlock title="Recording" backButton={{ label: 'Back to device', onClick }} />
      </ColumnBackSlot>,
    );
    expect(screen.getAllByRole('button')).toHaveLength(1);
    fireEvent.click(screen.getByRole('button', { name: 'header Back to device' }));
    expect(onClick).toHaveBeenCalledOnce();
  });

  it('a disabled slot changes nothing', () => {
    render(
      <ColumnBackSlot enabled={false}>
        <HeaderBack />
        <TitleBlock title="Recording" backButton={{ label: 'Back', onClick: vi.fn() }} />
      </ColumnBackSlot>,
    );
    expect(screen.getByText('no header back')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Back/ })).toBeInTheDocument();
  });

  it('a page without a Back leaves the header without one', () => {
    render(
      <ColumnBackSlot>
        <HeaderBack />
        <TitleBlock title="Devices" />
      </ColumnBackSlot>,
    );
    expect(screen.getByText('no header back')).toBeInTheDocument();
  });

  it('the Back goes when its page goes', () => {
    function Page() {
      const [shown, setShown] = useState(true);
      return (
        <>
          <button type="button" onClick={() => setShown(false)}>
            leave
          </button>
          {shown && <TitleBlock title="Recording" backButton={{ onClick: vi.fn() }} />}
        </>
      );
    }
    render(
      <ColumnBackSlot>
        <HeaderBack />
        <Page />
      </ColumnBackSlot>,
    );
    expect(screen.getByRole('button', { name: 'header Back' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'leave' }));
    expect(screen.getByText('no header back')).toBeInTheDocument();
  });

  it('runs the latest handler without registering again on every render', () => {
    const calls: string[] = [];
    function Page() {
      const [n, setN] = useState(0);
      return (
        <>
          <button type="button" onClick={() => setN(v => v + 1)}>
            rerender
          </button>
          {/* A new function each render, as most pages pass it. */}
          <TitleBlock title="Recording" backButton={{ onClick: () => calls.push(`render ${n}`) }} />
        </>
      );
    }
    render(
      <ColumnBackSlot>
        <HeaderBack />
        <Page />
      </ColumnBackSlot>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'rerender' }));
    fireEvent.click(screen.getByRole('button', { name: 'rerender' }));
    fireEvent.click(screen.getByRole('button', { name: 'header Back' }));
    expect(calls).toEqual(['render 2']);
  });

  it('window chrome opened from the column keeps its own Back', () => {
    render(
      <ColumnBackSlot>
        <HeaderBack />
        <ViewportBreakpoints>
          <TitleBlock title="In a modal" backButton={{ label: 'Back', onClick: vi.fn() }} />
        </ViewportBreakpoints>
      </ColumnBackSlot>,
    );
    expect(screen.getByText('no header back')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Back/ })).toBeInTheDocument();
  });

  it('turning the slot off gives the page its own Back again', () => {
    function Host() {
      const [enabled, setEnabled] = useState(true);
      return (
        <ColumnBackSlot enabled={enabled}>
          <button type="button" onClick={() => setEnabled(false)}>
            one column
          </button>
          <HeaderBack />
          <TitleBlock title="Recording" backButton={{ label: 'Back', onClick: vi.fn() }} />
        </ColumnBackSlot>
      );
    }
    render(<Host />);
    expect(screen.getByRole('button', { name: 'header Back' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'one column' }));
    expect(screen.getByText('no header back')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Back$/ })).toBeInTheDocument();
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
      <button type="button" onClick={crumbs.onLeave}>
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
  parents: ColumnParent[];
  title?: string;
  loading?: boolean;
  onLeave?: () => void;
}) {
  useColumnParents(parents, { onLeave });
  return <TitleBlock title={title} loading={loading} backButton={{ onClick: vi.fn() }} />;
}

const DEVICE: ColumnParent = { label: 'Printer', href: '/devices/details/1' };

describe('ColumnBackSlot crumbs', () => {
  it("hands the page's title along with its Back", () => {
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <TitleBlock title="Recording" backButton={{ onClick: vi.fn() }} />
      </ColumnBackSlot>,
    );
    expect(screen.getByText('Recording', { selector: 'span' })).toBeInTheDocument();
  });

  it('adds the levels the page passes, before its title', () => {
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} />
      </ColumnBackSlot>,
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
      <ColumnBackSlot>
        <HeaderCrumbs />
        <Page />
      </ColumnBackSlot>,
    );
    expect(screen.getByText('[bar] / Remote shell')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'loaded' }));
    expect(screen.getByText('Printer / Remote shell')).toBeInTheDocument();
  });

  it('draws no levels beside a page without a title', () => {
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} title="" />
      </ColumnBackSlot>,
    );
    expect(screen.getByText('(none)')).toBeInTheDocument();
  });

  it('keeps the levels while the title is read', () => {
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} title="" loading />
      </ColumnBackSlot>,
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
      <ColumnBackSlot>
        <HeaderCrumbs />
        <Page />
      </ColumnBackSlot>,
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
          <TitleBlock title={earlier} backButton={{ label: 'Back 1', onClick: vi.fn() }} />
          <TitleBlock title="On screen" backButton={{ label: 'Back 2', onClick: vi.fn() }} />
        </>
      );
    }
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <Pages />
      </ColumnBackSlot>,
    );
    expect(screen.getByText('On screen', { selector: 'span' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'rename' }));
    expect(screen.getByText('On screen', { selector: 'span' })).toBeInTheDocument();
  });

  it('lets a page name its own crumb where its title would repeat its level (an edit page)', () => {
    function EditPage() {
      useColumnParents([{ label: 'Disk check', href: '/monitoring/policy?id=1' }], { current: 'Edit' });
      return <TitleBlock title="Disk check" loading backButton={{ onClick: vi.fn() }} />;
    }
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <EditPage />
      </ColumnBackSlot>,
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
          {next && <TitleBlock title="Devices list" backButton={{ onClick: vi.fn() }} />}
        </>
      );
    }
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <Pages />
      </ColumnBackSlot>,
    );
    expect(screen.getByText('Printer / Remote shell')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'next' }));
    expect(screen.getByText('Devices list', { selector: 'span' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'leave by a crumb' }));
    expect(leave).not.toHaveBeenCalled();
  });

  it('shows the page on screen its own levels while an earlier one leaves', () => {
    const SCRIPT: ColumnParent = { label: 'Clear temp files', href: '/scripts/details?id=7' };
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
      <ColumnBackSlot>
        <HeaderCrumbs />
        <Pages />
      </ColumnBackSlot>,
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
          <TitleBlock key={mount} title="Remote shell" backButton={{ onClick: vi.fn() }} />
        </>
      );
    }
    render(
      <ColumnBackSlot>
        <HeaderCrumbs />
        <Page />
      </ColumnBackSlot>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'remount the title' }));
    expect(screen.getByText('Printer / Remote shell')).toBeInTheDocument();
  });

  it('a disabled slot hands nothing', () => {
    render(
      <ColumnBackSlot enabled={false}>
        <HeaderCrumbs />
        <PageWithLevels parents={[DEVICE]} />
      </ColumnBackSlot>,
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
      return <TitleBlock title="Trash" backButton={{ onClick: vi.fn() }} />;
    }
    render(
      <ColumnBackSlot>
        <SectionReader />
        <TrashPage />
      </ColumnBackSlot>,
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
      <ColumnBackSlot>
        <ClickReader />
        <Page />
      </ColumnBackSlot>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'later' }));
    fireEvent.click(screen.getByRole('button', { name: 'clicks its own way' }));
    expect(first).not.toHaveBeenCalled();
    expect(second).toHaveBeenCalledOnce();
  });
});
