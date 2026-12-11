/**
 * The narrow-screen filter sheet (`FilterModal`) with groups whose options are read when it opens (`loadOnOpen`,
 * `loading`, `onOpenChange` on a group, as on `meta.filter`) and a group with its own search field.
 */

import { fireEvent, render, screen, within } from '@testing-library/react';
import { useEffect, useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { FilterModal, type FilterGroup } from '../filter-modal';

const ACTIONS = [
  { id: 'ticket.edited', label: 'Ticket edited', count: 12 },
  { id: 'ticket.deleted', label: 'Ticket deleted', count: 3 },
  { id: 'user.login', label: 'User logged in', count: 1204 },
];

const OUTCOMES = [
  { id: 'SUCCESS', label: 'Success' },
  { id: 'FAILURE', label: 'Failure' },
];

/** A group's loading rows are aria-hidden skeletons: its polite status says they are there. */
const loading = (title: string) => screen.queryByText(`Loading ${title} options`);

/**
 * A page that reads every asked facet in one request, as a host batching its state does: each group's `onOpenChange`
 * adds or drops its id, and an effect sends what is asked once per change.
 */
function SheetHost({ requests, answered = {} }: { requests: string[][]; answered?: Record<string, typeof ACTIONS> }) {
  const [open, setOpen] = useState(false);
  const [asked, setAsked] = useState<string[]>([]);
  useEffect(() => {
    if (asked.length > 0) requests.push(asked);
  }, [asked, requests]);
  const facet = (id: string, title: string): FilterGroup => ({
    id,
    title,
    options: answered[id] ?? [],
    loadOnOpen: true,
    loading: asked.includes(id) && !answered[id],
    onOpenChange: isOpen => setAsked(prev => (isOpen ? [...prev, id] : prev.filter(other => other !== id))),
  });
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        Open filters
      </button>
      <span data-testid="asked">{asked.join(',')}</span>
      <FilterModal
        isOpen={open}
        onClose={() => setOpen(false)}
        filterGroups={[
          facet('actor', 'Actor'),
          facet('action', 'Action'),
          { id: 'outcome', title: 'Outcome', options: OUTCOMES },
        ]}
        onFilterChange={vi.fn()}
      />
    </>
  );
}

describe('FilterModal groups read on opening', () => {
  it('asks every such group in one pass when it opens, so the page sends one request', () => {
    const requests: string[][] = [];
    render(<SheetHost requests={requests} />);
    expect(requests).toEqual([]);
    fireEvent.click(screen.getByRole('button', { name: 'Open filters' }));
    expect(requests).toEqual([['actor', 'action']]);
  });

  it('tells them it closed, each once', () => {
    const requests: string[][] = [];
    render(<SheetHost requests={requests} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open filters' }));
    expect(screen.getByTestId('asked')).toHaveTextContent('actor,action');
    fireEvent.click(screen.getByRole('button', { name: 'Apply Filters' }));
    expect(screen.getByTestId('asked')).toHaveTextContent('');
  });

  it('draws the loading rows of each group in flight, and the groups that are not as usual', () => {
    render(<SheetHost requests={[]} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open filters' }));
    expect(screen.getByText('Actor')).toBeInTheDocument();
    expect(screen.getByText('Action')).toBeInTheDocument();
    expect(loading('Actor')).toBeInTheDocument();
    expect(loading('Action')).toBeInTheDocument();
    expect(loading('Outcome')).toBeNull();
    expect(screen.getByRole('checkbox', { name: 'Success' })).toBeInTheDocument();
  });

  it('draws the options once they are read, with their counts', () => {
    render(<SheetHost requests={[]} answered={{ action: ACTIONS }} />);
    fireEvent.click(screen.getByRole('button', { name: 'Open filters' }));
    expect(screen.getByRole('checkbox', { name: 'Ticket edited' })).toBeInTheDocument();
    expect(screen.getByText('1,204')).toBeInTheDocument();
    // Actor is still in flight, Action is not.
    expect(loading('Actor')).toBeInTheDocument();
    expect(loading('Action')).toBeNull();
  });

  it('counts a group read on opening as content: it is drawn, saying it has nothing, instead of the empty state', () => {
    render(
      <FilterModal
        isOpen
        onClose={vi.fn()}
        filterGroups={[{ id: 'action', title: 'Action', options: [], loadOnOpen: true }]}
        onFilterChange={vi.fn()}
        emptyStateTitle="No filters available"
      />,
    );
    expect(screen.queryByText('No filters available')).toBeNull();
    expect(screen.getByText('No options')).toBeInTheDocument();
  });

  it('does not ask a group that is not read on opening', () => {
    const onOpenChange = vi.fn();
    render(
      <FilterModal
        isOpen
        onClose={vi.fn()}
        filterGroups={[{ id: 'outcome', title: 'Outcome', options: OUTCOMES, onOpenChange }]}
        onFilterChange={vi.fn()}
      />,
    );
    expect(onOpenChange).not.toHaveBeenCalled();
  });

  it('tells the groups it closed when it goes away open', () => {
    const onOpenChange = vi.fn();
    const { unmount } = render(
      <FilterModal
        isOpen
        onClose={vi.fn()}
        filterGroups={[{ id: 'action', title: 'Action', options: [], loadOnOpen: true, onOpenChange }]}
        onFilterChange={vi.fn()}
      />,
    );
    unmount();
    expect(onOpenChange.mock.calls).toEqual([[true], [false]]);
  });
});

describe('FilterModal group search', () => {
  function SearchHost({ selected }: { selected?: string[] }) {
    const [open, setOpen] = useState(true);
    return (
      <>
        <button type="button" onClick={() => setOpen(true)}>
          Open filters
        </button>
        <FilterModal
          isOpen={open}
          onClose={() => setOpen(false)}
          filterGroups={[
            { id: 'action', title: 'Action', options: ACTIONS, search: { placeholder: 'Search actions' } },
            { id: 'outcome', title: 'Outcome', options: OUTCOMES },
          ]}
          currentFilters={selected ? { action: selected } : {}}
          onFilterChange={vi.fn()}
        />
      </>
    );
  }
  const field = () => screen.getByRole('textbox', { name: 'Search actions' });
  const actionRows = () =>
    ['Ticket edited', 'Ticket deleted', 'User logged in'].filter(name => screen.queryByRole('checkbox', { name }));

  it('filters the group’s options by the start of their words, and no other group', () => {
    render(<SearchHost />);
    fireEvent.change(field(), { target: { value: 'tic ed' } });
    expect(actionRows()).toEqual(['Ticket edited']);
    expect(screen.getByRole('checkbox', { name: 'Success' })).toBeInTheDocument();
    fireEvent.change(field(), { target: { value: 'dited' } });
    expect(actionRows()).toEqual([]);
    expect(screen.getByText('No matches')).toBeInTheDocument();
  });

  it('keeps a ticked option in sight whatever the query', () => {
    render(<SearchHost selected={['user.login']} />);
    fireEvent.change(field(), { target: { value: 'edi' } });
    expect(actionRows()).toEqual(['Ticket edited', 'User logged in']);
  });

  it('drops the query when the sheet closes', () => {
    render(<SearchHost />);
    fireEvent.change(field(), { target: { value: 'edi' } });
    fireEvent.click(within(document.body).getByRole('button', { name: 'Apply Filters' }));
    fireEvent.click(screen.getByRole('button', { name: 'Open filters' }));
    expect(field()).toHaveValue('');
    expect(actionRows()).toEqual(['Ticket edited', 'Ticket deleted', 'User logged in']);
  });
});
