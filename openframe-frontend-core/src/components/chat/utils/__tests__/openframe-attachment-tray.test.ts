/**
 * The OpenFrame tray's transitions without React: staging a pick, the server's status applied, the waiting files and
 * the wait limit, the failed-read count, the ready files, the chat's file count beside the server's, and the files
 * waiting on a limit checked again when a slot frees.
 */

import { describe, expect, it } from 'vitest';
import type { OpenFrameAttachmentItem } from '../../../../chat-protocol/attachment-profiles';
import { OpenFrameAttachmentUploadError } from '../../../../chat-protocol/attachment-uploader';
import {
  applyOpenFrameLimitRefill,
  applyOpenFrameServerStatus,
  countOpenFrameStatusFailure,
  isFinalOpenFrameStatus,
  OPENFRAME_EMPTY_CHAT_TALLY,
  OPENFRAME_STATUS_FAILURES_ALLOWED,
  type OpenFrameChatTally,
  type OpenFrameTrayEntry,
  openFrameChatFileCount,
  openFrameChatTallyAt,
  openFrameChatTallyRestored,
  openFrameChatTallySent,
  openFrameLimitRefills,
  openFrameReadyAttachments,
  openFrameStagedCount,
  openFrameUploadErrorCode,
  openFrameUploadPercent,
  openFrameWaitingFiles,
  overdueOpenFrameFiles,
  restoredOpenFrameItems,
  stageOpenFrameChecks,
} from '../openframe-attachment-tray';

const file = (name: string) => new File(['x'], name);

/** A file whose bytes are up, waiting for the server's answer: `uploading` with no percent. */
const item = (id: string, extra: Partial<OpenFrameAttachmentItem> = {}): OpenFrameAttachmentItem => ({
  id,
  name: `${id}.png`,
  size: 1,
  state: 'uploading',
  ...extra,
});

describe('stageOpenFrameChecks', () => {
  it('queues the accepted files with a preview and keeps the refused ones as errors, in pick order', () => {
    let next = 0;
    const pick = stageOpenFrameChecks(
      [
        { file: file('a.png'), ok: true, mediaType: 'image/png' },
        { file: file('b.exe'), ok: false, error: 'TYPE_NOT_ALLOWED' },
        { file: file('c.txt'), ok: true, mediaType: 'text/plain' },
      ],
      () => `f${(next += 1)}`,
      (_, mediaType) => (mediaType === 'image/png' ? 'blob:a' : undefined),
    );

    expect(pick.queued).toEqual(['f1', 'f3']);
    expect(
      pick.additions.map(({ id, state, error, progress, thumbnailUrl }) => [id, state, error, progress, thumbnailUrl]),
    ).toEqual([
      ['f1', 'uploading', undefined, 0, 'blob:a'],
      ['f2', 'error', 'TYPE_NOT_ALLOWED', undefined, undefined],
      ['f3', 'uploading', undefined, 0, undefined],
    ]);
    expect(pick.entries.map(([id, entry]) => [id, entry.mediaType])).toEqual([
      ['f1', 'image/png'],
      ['f2', undefined],
      ['f3', 'text/plain'],
    ]);
  });

  it("marks a file the pick's own limit check refused as waiting for a slot, with its type; no other refusal", () => {
    let next = 0;
    const pick = stageOpenFrameChecks(
      [
        { file: file('a.csv'), ok: false, error: 'CHAT_LIMIT', mediaType: 'text/csv' },
        { file: file('b.txt'), ok: false, error: 'MESSAGE_LIMIT', mediaType: 'text/plain' },
        { file: file('c.exe'), ok: false, error: 'TYPE_NOT_ALLOWED' },
        { file: file('d.txt'), ok: false, error: 'CHAT_LIMIT' },
      ],
      () => `f${(next += 1)}`,
      () => undefined,
    );

    expect(pick.queued).toEqual([]);
    expect(pick.entries.map(([id, entry]) => [id, entry.mediaType, entry.limitRefused])).toEqual([
      ['f1', 'text/csv', true],
      ['f2', 'text/plain', true],
      ['f3', undefined, undefined],
      ['f4', undefined, undefined],
    ]);
    expect(pick.additions.map(({ state, error, mediaType }) => [state, error, mediaType])).toEqual([
      ['error', 'CHAT_LIMIT', undefined],
      ['error', 'MESSAGE_LIMIT', undefined],
      ['error', 'TYPE_NOT_ALLOWED', undefined],
      ['error', 'CHAT_LIMIT', undefined],
    ]);
  });
});

describe('the files waiting on a limit', () => {
  const held = (id: string, error: 'CHAT_LIMIT' | 'MESSAGE_LIMIT' = 'CHAT_LIMIT') =>
    item(id, { state: 'error', error });
  const tray = [item('a', { state: 'ready' }), held('b'), item('c', { state: 'ready' }), held('d'), held('e')];
  const waiting = new Set(['b', 'd', 'e']);

  it('leaves them all as they are while no slot is free', () => {
    expect(openFrameLimitRefills(tray, waiting, { message: 8, chat: 0 })).toEqual({ fit: [], relabel: [] });
  });

  it('lets in the first one in tray order when one slot frees', () => {
    expect(openFrameLimitRefills(tray, waiting, { message: 8, chat: 1 })).toEqual({ fit: ['b'], relabel: [] });
  });

  it('lets in as many as there are slots, in tray order', () => {
    expect(openFrameLimitRefills(tray, waiting, { message: 8, chat: 2 }).fit).toEqual(['b', 'd']);
    expect(openFrameLimitRefills(tray, waiting, { message: 8, chat: 5 }).fit).toEqual(['b', 'd', 'e']);
  });

  it('needs a slot in the message and in the chat', () => {
    expect(openFrameLimitRefills(tray, waiting, { message: 1, chat: 5 })).toEqual({
      fit: ['b'],
      relabel: [
        ['d', 'MESSAGE_LIMIT'],
        ['e', 'MESSAGE_LIMIT'],
      ],
    });
  });

  it('labels a file still held by the limit that holds it now, the chat first', () => {
    const mixed = [held('m', 'MESSAGE_LIMIT'), held('n', 'CHAT_LIMIT')];
    const ids = new Set(['m', 'n']);
    // The chat is full though message slots are free: no tile may say the message is.
    expect(openFrameLimitRefills(mixed, ids, { message: 3, chat: 0 }).relabel).toEqual([['m', 'CHAT_LIMIT']]);
    expect(openFrameLimitRefills(mixed, ids, { message: 0, chat: 3 }).relabel).toEqual([['n', 'MESSAGE_LIMIT']]);
    expect(openFrameLimitRefills(mixed, ids, { message: 0, chat: 0 }).relabel).toEqual([['m', 'CHAT_LIMIT']]);
  });

  it('never touches a refused file that is not waiting: the server refused it', () => {
    expect(openFrameLimitRefills([held('s'), held('t')], new Set(['t']), { message: 5, chat: 5 })).toEqual({
      fit: ['t'],
      relabel: [],
    });
  });

  it('sends a file that fits back to uploading with its type and picture, and relabels the rest', () => {
    const next = applyOpenFrameLimitRefill(
      [held('b'), held('d', 'MESSAGE_LIMIT'), item('x', { state: 'ready' })],
      { fit: ['b'], relabel: [['d', 'CHAT_LIMIT']] },
      new Map([['b', { mediaType: 'image/png', thumbnailUrl: 'blob:b' }]]),
    );
    expect(next).toEqual([
      item('b', { state: 'uploading', progress: 0, error: undefined, mediaType: 'image/png', thumbnailUrl: 'blob:b' }),
      item('d', { state: 'error', error: 'CHAT_LIMIT' }),
      item('x', { state: 'ready' }),
    ]);
  });

  it('returns the tray itself when nothing changes', () => {
    expect(applyOpenFrameLimitRefill(tray, { fit: [], relabel: [] }, new Map())).toBe(tray);
  });
});

describe('applyOpenFrameServerStatus', () => {
  const tray = [item('a', { thumbnailUrl: 'blob:local' }), item('b')];

  it('ready keeps the local picture over the server thumbnail and takes the token estimate', () => {
    const next = applyOpenFrameServerStatus(tray, 'a', {
      attachmentId: 'att_a',
      state: 'ready',
      tokenEstimate: 42,
      thumbnailUrl: 'https://server/thumb',
    });
    expect(next[0]).toMatchObject({
      state: 'ready',
      tokenEstimate: 42,
      thumbnailUrl: 'blob:local',
      progress: undefined,
    });
    expect(next[1]).toBe(tray[1]);
  });

  it('ready without a local picture takes the server thumbnail', () => {
    const next = applyOpenFrameServerStatus(tray, 'b', {
      attachmentId: 'att_b',
      state: 'ready',
      thumbnailUrl: 'https://server/thumb',
    });
    expect(next[1].thumbnailUrl).toBe('https://server/thumb');
  });

  it('ready keeps the token estimate an earlier status gave when it does not repeat it', () => {
    const scanning = applyOpenFrameServerStatus(tray, 'b', {
      attachmentId: 'att_b',
      state: 'scanning',
      tokenEstimate: 120,
    });
    const ready = applyOpenFrameServerStatus(scanning, 'b', { attachmentId: 'att_b', state: 'ready' });
    expect(ready[1]).toMatchObject({ state: 'ready', tokenEstimate: 120 });
  });

  it('blocked and failed refuse the file, failed with its own code or UPLOAD_FAILED', () => {
    expect(applyOpenFrameServerStatus(tray, 'a', { attachmentId: 'x', state: 'blocked' })[0]).toMatchObject({
      state: 'error',
      error: 'BLOCKED',
    });
    expect(
      applyOpenFrameServerStatus(tray, 'a', { attachmentId: 'x', state: 'failed', error: 'TOO_LARGE' })[0].error,
    ).toBe('TOO_LARGE');
    expect(applyOpenFrameServerStatus(tray, 'a', { attachmentId: 'x', state: 'failed' })[0].error).toBe(
      'UPLOAD_FAILED',
    );
  });

  it('scanning shows the scan only when the server says so, with the estimate when it gives one', () => {
    expect(
      applyOpenFrameServerStatus(tray, 'b', { attachmentId: 'x', state: 'scanning', tokenEstimate: 7 })[1],
    ).toMatchObject({ state: 'scanning', tokenEstimate: 7 });
    const scanning = applyOpenFrameServerStatus(tray, 'b', { attachmentId: 'x', state: 'scanning' });
    expect(scanning[1]).toMatchObject({ state: 'scanning' });
    expect(scanning[1].tokenEstimate).toBeUndefined();
    expect(scanning[0]).toBe(tray[0]);
  });

  it('a status still uploading only moves the token estimate, and returns the same tray when nothing changes', () => {
    expect(
      applyOpenFrameServerStatus(tray, 'b', { attachmentId: 'x', state: 'uploading', tokenEstimate: 7 })[1],
    ).toMatchObject({ state: 'uploading', tokenEstimate: 7 });
    expect(applyOpenFrameServerStatus(tray, 'b', { attachmentId: 'x', state: 'uploading' })).toBe(tray);
  });
});

describe('restoredOpenFrameItems', () => {
  const back = [
    { attachmentId: 'att_a', item: item('a', { state: 'ready', tokenEstimate: 5 }) },
    { attachmentId: 'att_b', item: item('b', { state: 'ready' }) },
  ];

  it('brings every file back as it was without a refusal', () => {
    const restored = restoredOpenFrameItems(back, undefined);
    expect(restored[0]).toBe(back[0].item);
    expect(restored[1]).toBe(back[1].item);
  });

  it('brings a file the refusal named back refused with its code, and the rest as they were', () => {
    const restored = restoredOpenFrameItems(back, new Map([['att_b', 'UPLOAD_FAILED']]));
    expect(restored[0]).toBe(back[0].item);
    expect(restored[1]).toMatchObject({ id: 'b', state: 'error', error: 'UPLOAD_FAILED', progress: undefined });
  });
});

describe('the wait for ready', () => {
  const entries = new Map<string, OpenFrameTrayEntry>([
    ['up', { file: file('up'), attachmentId: 'att_up', uploadedAt: 1_000 }],
    ['old', { file: file('old'), attachmentId: 'att_old', uploadedAt: 100 }],
    ['going', { file: file('going'), attachmentId: 'att_going' }],
    ['refused', { file: file('refused') }],
  ]);

  it('waits only on files whose bytes are up', () => {
    expect(openFrameWaitingFiles(entries).map(waiting => waiting.id)).toEqual(['up', 'old']);
  });

  it('names the files that waited longer than the limit', () => {
    expect(overdueOpenFrameFiles(openFrameWaitingFiles(entries), 1_500, 1_000)).toEqual(['old']);
    expect(overdueOpenFrameFiles(openFrameWaitingFiles(entries), 1_100, 1_000)).toEqual([]);
  });

  it('ends the wait on ready, blocked and failed only', () => {
    expect(
      ['ready', 'blocked', 'failed', 'scanning', 'uploading'].map(state =>
        isFinalOpenFrameStatus({ attachmentId: 'x', state: state as 'ready' }),
      ),
    ).toEqual([true, true, true, false, false]);
  });

  it('fails the waiting files on the third failed read in a row, then counts again', () => {
    let failures = 0;
    const verdicts: boolean[] = [];
    for (let read = 0; read < OPENFRAME_STATUS_FAILURES_ALLOWED + 1; read += 1) {
      const counted = countOpenFrameStatusFailure(failures);
      failures = counted.failures;
      verdicts.push(counted.failWaiting);
    }
    expect(verdicts).toEqual([false, false, true, false]);
    expect(failures).toBe(1);
  });
});

describe('the tray read-outs', () => {
  it('hands back the ready files with their server ids, in tray order', () => {
    const items = [
      item('a', { state: 'ready' }),
      item('b'),
      item('c', { state: 'ready' }),
      item('d', { state: 'ready' }),
    ];
    const entries = new Map<string, OpenFrameTrayEntry>([
      ['a', { file: file('a'), attachmentId: 'att_a' }],
      ['c', { file: file('c'), attachmentId: 'att_c' }],
      ['d', { file: file('d') }],
    ]);
    expect(openFrameReadyAttachments(items, entries).map(ready => ready.attachmentId)).toEqual(['att_a', 'att_c']);
  });

  it('counts staged files without the refused ones', () => {
    const items = [item('a', { state: 'error' }), item('b', { state: 'ready' }), item('c', { state: 'uploading' })];
    expect(openFrameStagedCount(items)).toBe(2);
  });

  it('shows whole percents and never 100 before the answer', () => {
    expect([0, 0.426, 0.999, 1].map(openFrameUploadPercent)).toEqual([0, 42, 99, 99]);
  });

  it('keeps an upload error code and maps anything else to UPLOAD_FAILED', () => {
    expect(openFrameUploadErrorCode(new OpenFrameAttachmentUploadError('TOO_LARGE'))).toBe('TOO_LARGE');
    expect(openFrameUploadErrorCode(new Error('network'))).toBe('UPLOAD_FAILED');
  });
});

describe("the chat's file count", () => {
  const tally = (base: number | null, inFlight: string[] = []): OpenFrameChatTally => ({ base, inFlight });

  it('starts at the first count, and empties without one', () => {
    expect(openFrameChatTallyAt(OPENFRAME_EMPTY_CHAT_TALLY, 15)).toEqual(tally(15));
    expect(openFrameChatTallyAt(tally(15, ['a']), null)).toBe(OPENFRAME_EMPTY_CHAT_TALLY);
    expect(openFrameChatTallyAt(OPENFRAME_EMPTY_CHAT_TALLY, undefined)).toBe(OPENFRAME_EMPTY_CHAT_TALLY);
  });

  it('takes a rise as the oldest sends arriving, keeps the tally on the same count, and starts over on a fall', () => {
    const sent = tally(15, ['a', 'b', 'c']);
    expect(openFrameChatTallyAt(sent, 17)).toEqual(tally(17, ['c']));
    expect(openFrameChatTallyAt(sent, 30)).toEqual(tally(30));
    expect(openFrameChatTallyAt(sent, 15)).toBe(sent);
    expect(openFrameChatTallyAt(sent, 4)).toEqual(tally(4));
  });

  it("adds a send's files once each, and none before there is a count", () => {
    expect(openFrameChatTallySent(tally(15, ['a']), ['a', 'b'])).toEqual(tally(15, ['a', 'b']));
    const unchanged = tally(15, ['a']);
    expect(openFrameChatTallySent(unchanged, ['a'])).toBe(unchanged);
    expect(openFrameChatTallySent(OPENFRAME_EMPTY_CHAT_TALLY, ['a'])).toBe(OPENFRAME_EMPTY_CHAT_TALLY);
  });

  it("drops a failed send's files, which are the tray's again", () => {
    expect(openFrameChatTallyRestored(tally(15, ['a', 'b', 'c']), ['a', 'c', 'x'])).toEqual(tally(15, ['b']));
    const unchanged = tally(15, ['b']);
    expect(openFrameChatTallyRestored(unchanged, ['x'])).toBe(unchanged);
  });

  it('is the thread without a count, and with one the count and its sends unless the loaded thread shows more', () => {
    const none = new Set<string>();
    expect(openFrameChatFileCount(['a', 'b'], new Set(['b']))).toBe(1);
    expect(openFrameChatFileCount(['a', 'b'], none, tally(15, ['x', 'y']))).toBe(17);
    expect(openFrameChatFileCount(['a', 'b'], new Set(['y']), tally(15, ['x', 'y']))).toBe(16);
    expect(openFrameChatFileCount(['a', 'b', 'c'], none, tally(1))).toBe(3);
  });
});
