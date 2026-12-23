import { fireEvent, render, screen, within } from '@testing-library/react';
import { useState } from 'react';
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';
import { DEVICE_SELECTOR, IdleIntersectionObserver } from '../../feature-tables.fixtures';
import type { DeviceFilters } from '../types';
import { DeviceSelector } from './device-selector';
import type { DeviceSelectorNarrowing } from './device-selector.types';
import { EMPTY_NARROWING, narrowingToFilter } from './narrowing';

const FILTER_OPTIONS: DeviceFilters = {
  statuses: [{ value: 'ACTIVE', count: 3 }],
  connectivity: [],
  deviceTypes: [],
  osTypes: [{ value: 'WINDOWS', count: 3 }],
  organizationIds: [{ value: 'org-1', label: 'Default', count: 3 }],
  tagKeys: [],
  filteredCount: 3,
};

/** A server-narrowed picker, its narrowing held by the host as a page's state; every write reported to `onChange`. */
function ServerPicker({ onChange }: { onChange: (next: DeviceSelectorNarrowing) => void }) {
  const [narrowing, setNarrowing] = useState<DeviceSelectorNarrowing>(EMPTY_NARROWING);
  return (
    <DeviceSelector
      {...DEVICE_SELECTOR.loaded}
      selectedIds={new Set()}
      onSelectionChange={() => {}}
      server={{
        activeTab: 'available',
        onTabChange: () => {},
        search: '',
        onSearchChange: () => {},
        narrowing,
        onNarrowingChange: next => {
          setNarrowing(next);
          onChange(next);
        },
        filterOptions: FILTER_OPTIONS,
        selectedCount: 0,
        onAdd: () => {},
        onRemove: () => {},
        onAddAll: () => {},
        onRemoveAll: () => {},
      }}
    />
  );
}

/**
 * The Sort and Filter dialog of a server-narrowed picker (a narrow column): Apply hands the host the dialog's picks in
 * one narrowing. Two writes, columns and then tags, each carried the other half as it stood before Apply, so the tags'
 * write put the columns back and the OS / Customer / Management picks never reached the query (the OS policy picker
 * on QA, 2026-12-17).
 */
describe('DeviceSelector filter dialog, server mode', () => {
  beforeAll(() => vi.stubGlobal('IntersectionObserver', IdleIntersectionObserver));
  afterAll(() => vi.unstubAllGlobals());

  it('applies the dialog column picks in one narrowing', () => {
    const onChange = vi.fn();
    render(<ServerPicker onChange={onChange} />);

    fireEvent.click(screen.getAllByRole('button', { name: 'Device Tags' })[0]);
    const dialog = screen.getByRole('dialog');
    fireEvent.click(within(dialog).getByText('WINDOWS'));
    fireEvent.click(within(dialog).getByText('Default'));
    fireEvent.click(within(dialog).getByRole('button', { name: /apply/i }));

    expect(onChange).toHaveBeenCalledTimes(1);
    const applied = onChange.mock.calls[0][0] as DeviceSelectorNarrowing;
    expect(narrowingToFilter(applied)).toEqual({ osTypes: ['WINDOWS'], organizationIds: ['org-1'] });
  });
});
