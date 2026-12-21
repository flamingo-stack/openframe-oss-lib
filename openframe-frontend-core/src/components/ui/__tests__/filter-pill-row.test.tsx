import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { FilterPillRow } from '../filter-pill-row';
import { LoadingScope } from '../loading-scope';

const OPTIONS = [
  { value: 'all', label: 'All', count: 113 },
  { value: 'github', label: 'GitHub', count: 14, icon: <svg data-testid="github-icon" /> },
  { value: 'hubspot', label: 'HubSpot', count: 7 },
];

// The row every filter of the hub draws: one line, its label beside a group of options that scrolls on its own.
describe('FilterPillRow', () => {
  it('marks the selected option, draws counts and icons, and reports a pick', () => {
    const onValueChange = vi.fn();
    render(<FilterPillRow label="System" selectedValue="github" onValueChange={onValueChange} options={OPTIONS} />);
    expect(screen.getByRole('button', { name: /GitHub \(14\)/ })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: /All \(113\)/ })).toHaveAttribute('aria-pressed', 'false');
    expect(screen.getByTestId('github-icon')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /HubSpot \(7\)/ }));
    expect(onValueChange).toHaveBeenCalledWith('hubspot');
  });

  it('keeps the label outside the scrolling group of options', () => {
    render(<FilterPillRow label="System" selectedValue="all" onValueChange={vi.fn()} options={OPTIONS} />);
    const group = screen.getByRole('group', { name: 'System' });
    expect(group).not.toHaveTextContent('System');
    expect(group.className).toContain('overflow-x-auto');
  });

  it('draws the count line, and a bar in its place while the count is read', () => {
    const { rerender } = render(
      <FilterPillRow
        label="Status"
        selectedValue="all"
        onValueChange={vi.fn()}
        options={OPTIONS}
        countLabel="20 of 113"
      />,
    );
    expect(screen.getByText('20 of 113')).toBeInTheDocument();
    rerender(
      <FilterPillRow
        label="Status"
        selectedValue="all"
        onValueChange={vi.fn()}
        options={OPTIONS}
        countLabel="20 of 113"
        countLoading
      />,
    );
    expect(screen.queryByText('20 of 113')).not.toBeInTheDocument();
  });

  it('draws the options still read as boxes after the stated ones, loading or in a loading scope', () => {
    const stated = [{ value: 'all', label: 'All Platforms' }];
    const { rerender } = render(
      <FilterPillRow
        label="Platform"
        selectedValue="all"
        onValueChange={vi.fn()}
        options={stated}
        optionsLoading
        skeletonOptionCount={3}
      />,
    );
    const boxes = () => screen.getAllByTestId('filter-pill-loading');
    expect(screen.getByRole('button', { name: 'All Platforms', hidden: true })).toBeInTheDocument();
    expect(boxes()).toHaveLength(3);
    rerender(
      <LoadingScope>
        <FilterPillRow
          label="Platform"
          selectedValue="all"
          onValueChange={vi.fn()}
          options={stated}
          skeletonOptionCount={3}
        />
      </LoadingScope>,
    );
    expect(screen.getByRole('button', { name: 'All Platforms', hidden: true })).toBeInTheDocument();
    expect(boxes()).toHaveLength(3);
  });

  it('places custom content in the row as it is, outside the scrolling options line', () => {
    render(
      <FilterPillRow label="Range" selectedValue="" onValueChange={vi.fn()} options={[]}>
        <select aria-label="Custom range" />
      </FilterPillRow>,
    );
    expect(screen.getByLabelText('Custom range')).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Range' })).not.toBeInTheDocument();
  });
});

describe('a disabled pill', () => {
  it('stays reachable and announced, with its state, and takes no click', async () => {
    const { FilterPill } = await import('../filter-pill');
    const click = vi.fn();
    render(<FilterPill label="Yes" selected disabled onClick={click} />);
    const pill = screen.getByRole('button', { name: 'Yes' });
    expect(pill.getAttribute('aria-disabled')).toBe('true');
    expect(pill.getAttribute('aria-pressed')).toBe('true');
    expect(pill.getAttribute('tabindex')).toBeNull();
    pill.click();
    expect(click).not.toHaveBeenCalled();
  });
});
