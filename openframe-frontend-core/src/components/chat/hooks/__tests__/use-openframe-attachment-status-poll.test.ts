/**
 * The status reads behind the OpenFrame uploads hook: a read as soon as one is booked, then one per tick for the files
 * still waiting, a cancel that stops both the read in flight and the one booked, and failed reads that count only
 * against the files they asked about.
 */

import { renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { OpenFrameAttachmentUploader } from '../../../../chat-protocol/attachment-uploader';
import { useOpenFrameAttachmentStatusPoll } from '../use-openframe-attachment-status-poll';

function setup() {
  const getStatuses = vi.fn<OpenFrameAttachmentUploader['getStatuses']>(ids =>
    Promise.resolve(ids.map(attachmentId => ({ attachmentId, state: 'uploading' as const }))),
  );
  const uploader: OpenFrameAttachmentUploader = { createUpload: vi.fn(), completeUpload: vi.fn(), getStatuses };
  const onFail = vi.fn();
  const waiting = { files: [{ id: 'f1', attachmentId: 'att_1', uploadedAt: Date.now() }] };
  const { result } = renderHook(() =>
    useOpenFrameAttachmentStatusPoll({
      waiting: () => waiting.files,
      uploader,
      onStatus: vi.fn(),
      onFail,
      pollMs: 1000,
      maxWaitMs: 60_000,
    }),
  );
  return { poll: result.current, getStatuses, onFail, waiting };
}

describe('useOpenFrameAttachmentStatusPoll', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('reads the waiting files at once, books once, then reads every tick while they wait', async () => {
    const { poll, getStatuses } = setup();
    poll.schedule();
    poll.schedule();
    await vi.advanceTimersByTimeAsync(0);
    expect(getStatuses).toHaveBeenCalledTimes(1);
    expect(getStatuses).toHaveBeenCalledWith(['att_1'], expect.any(AbortSignal));

    await vi.advanceTimersByTimeAsync(999);
    expect(getStatuses).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(getStatuses).toHaveBeenCalledTimes(2);
  });

  it('cancelRead drops a booked read, and a later schedule books a new one', async () => {
    const { poll, getStatuses } = setup();
    poll.schedule();
    poll.cancelRead();
    await vi.advanceTimersByTimeAsync(5000);
    expect(getStatuses).not.toHaveBeenCalled();

    poll.schedule();
    await vi.advanceTimersByTimeAsync(0);
    expect(getStatuses).toHaveBeenCalledTimes(1);
  });

  it('does not hold failed reads of files that stopped waiting against the next file', async () => {
    const { poll, getStatuses, onFail, waiting } = setup();
    getStatuses.mockRejectedValue(new Error('network'));
    poll.schedule();
    await vi.advanceTimersByTimeAsync(1000);
    expect(getStatuses).toHaveBeenCalledTimes(2);

    // The file was removed before a third failure: the reads go idle with two counted.
    waiting.files = [];
    await vi.advanceTimersByTimeAsync(5000);
    expect(getStatuses).toHaveBeenCalledTimes(2);

    waiting.files = [{ id: 'f2', attachmentId: 'att_2', uploadedAt: Date.now() }];
    poll.schedule();
    await vi.advanceTimersByTimeAsync(0);
    expect(getStatuses).toHaveBeenCalledTimes(3);
    expect(onFail).not.toHaveBeenCalled();
  });
});
