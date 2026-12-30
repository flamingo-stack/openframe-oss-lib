import { renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { SlashCommandSummary } from '../../types/component.types';

const search = vi.fn<(...args: unknown[]) => Promise<unknown>>();
vi.mock('../use-playbook-records', () => ({
  searchPlaybookRecords: (...args: unknown[]) => search(...args),
}));
vi.mock('../../context-items-search', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  RECORD_SEARCH_DEBOUNCE_MS: 0,
}));

import { useRecordCommand } from '../use-record-command';

const devices: SlashCommandSummary = {
  id: 'devices',
  description: 'Device playbooks',
  actions: [],
  recordSource: 'playbooks',
  recordType: 'playbook',
};
const slashCommands = { fetchCommands: () => Promise.resolve([devices]) };

describe('useRecordCommand on a group', () => {
  beforeEach(() => {
    search.mockReset();
    search.mockResolvedValue({
      options: [
        { value: 'disk-scan', label: 'Disk scan', takes: { source: 'device', noun: 'device' } },
        { value: 'patch-everything', label: 'Patch everything' },
      ],
      hasMore: false,
    });
  });

  it('offers the group playbooks first', async () => {
    const { result } = renderHook(() => useRecordCommand('/devices ', slashCommands));
    await waitFor(() => expect(result.current.open?.command.recordSource).toBe('playbooks'));
  });

  it('asks for the record a playbook picked from the group works on', async () => {
    const { result } = renderHook(() => useRecordCommand('/devices disk-scan ', slashCommands));
    await waitFor(() =>
      expect(result.current.open?.command).toMatchObject({ id: 'devices disk-scan', recordSource: 'device' }),
    );
    expect(result.current.open?.typed).toBe('');
  });

  it('asks for nothing after a playbook that takes no record', async () => {
    const { result } = renderHook(() => useRecordCommand('/devices patch-everything ', slashCommands));
    await waitFor(() => expect(search).toHaveBeenCalled());
    expect(result.current.open).toBeNull();
  });

  it('asks once per name, after the typing rests', async () => {
    const { result, rerender } = renderHook(({ text }) => useRecordCommand(text, slashCommands), {
      initialProps: { text: '/devices disk-scan ' },
    });
    await waitFor(() => expect(result.current.open?.command.recordSource).toBe('device'));
    // The same name typed again, with a record started after it: its answer is kept, not asked for again.
    rerender({ text: '/devices disk-scan ACME' });
    rerender({ text: '/devices disk-scan ' });
    expect(search).toHaveBeenCalledTimes(1);
    expect(result.current.open?.command.recordSource).toBe('device');
  });

  it('asks again for a name whose lookup failed', async () => {
    search.mockResolvedValueOnce(null);
    const { result, rerender } = renderHook(({ text }) => useRecordCommand(text, slashCommands), {
      initialProps: { text: '/devices disk-scan ' },
    });
    await waitFor(() => expect(search).toHaveBeenCalledTimes(1));
    expect(result.current.open).toBeNull();
    rerender({ text: '/devices disk-sca' });
    rerender({ text: '/devices disk-scan ' });
    await waitFor(() => expect(result.current.open?.command.recordSource).toBe('device'));
  });
});

describe('useRecordCommand on a command the list has shown', () => {
  it('opens in the same render, with nothing asked: no gap between the list and the picker', () => {
    const fetchCommands = vi.fn(() => new Promise<SlashCommandSummary[]>(() => {}));
    const opensec: SlashCommandSummary = {
      id: 'opensec',
      description: 'Fix a security story',
      actions: [],
      recordSource: 'security-stories',
      recordType: 'security story',
    };
    const listed = new Map([[opensec.id, opensec]]);
    const { result } = renderHook(() => useRecordCommand('/opensec ', { fetchCommands }, listed));
    expect(result.current.open?.command).toBe(opensec);
    expect(fetchCommands).not.toHaveBeenCalled();
  });
});
