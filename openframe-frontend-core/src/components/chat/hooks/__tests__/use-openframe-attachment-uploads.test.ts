/**
 * The OpenFrame uploader's states: a checked file asks the host for an upload URL, goes up with progress, waits on the
 * server's status and ends ready, blocked or failed; refusals never reach the host; remove cancels and drops the draft
 * on the server; send takes the ready files; a failed send brings them back, refused where the server named them, with
 * the server's notice on a refusal of the whole message. The chat limit counts the server's count of the whole chat.
 */

import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  OPENFRAME_MINGO_ATTACHMENT_PROFILE,
  type OpenFrameAttachmentProfile,
} from '../../../../chat-protocol/attachment-profiles';
import {
  type OpenFrameAttachmentServerStatus,
  type OpenFrameAttachmentUploader,
  OpenFrameAttachmentUploadError,
} from '../../../../chat-protocol/attachment-uploader';
import { putFileWithProgress } from '../../../../utils/put-file-with-progress';
import { type OpenFrameAttachmentUploads, useOpenFrameAttachmentUploads } from '../use-openframe-attachment-uploads';

vi.mock('../../../../utils/put-file-with-progress', () => ({ putFileWithProgress: vi.fn() }));
const put = vi.mocked(putFileWithProgress);

const PNG = new Uint8Array([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0x0d, 0x49, 0x48, 0x44, 0x52, 0, 0, 0, 1, 0, 0, 0, 1,
]);
const EXE = new Uint8Array([0x4d, 0x5a, 0x90, 0, 3, 0, 0, 0, 4, 0, 0, 0, 0xff, 0xff, 0, 0]);

const png = (name = 'shot.png') => new File([PNG], name, { type: 'image/png' });
const text = (name = 'notes.txt') => new File(['hello'], name, { type: 'text/plain' });
/** A file a send carried, by its server id. */
const sent = (id: string) => ({ id, name: `${id}.txt`, mediaType: 'text/plain' });

/** A host uploader whose statuses the test sets per server id. */
function fakeUploader() {
  let next = 0;
  const statuses = new Map<string, OpenFrameAttachmentServerStatus>();
  const uploader = {
    createUpload: vi.fn<OpenFrameAttachmentUploader['createUpload']>(() => {
      next += 1;
      return Promise.resolve({
        attachmentId: `att_${next}`,
        uploadUrl: `https://storage.test/${next}`,
        uploadHeaders: { a: 'b' },
      });
    }),
    completeUpload: vi.fn<OpenFrameAttachmentUploader['completeUpload']>(() => Promise.resolve()),
    // Until the test says otherwise the server is still checking the file: no scan, no answer yet.
    getStatuses: vi.fn<OpenFrameAttachmentUploader['getStatuses']>(ids =>
      Promise.resolve(ids.map(id => statuses.get(id) ?? { attachmentId: id, state: 'uploading' })),
    ),
    deleteUpload: vi.fn<NonNullable<OpenFrameAttachmentUploader['deleteUpload']>>(() => Promise.resolve()),
  };
  const setStatus = (status: OpenFrameAttachmentServerStatus) => statuses.set(status.attachmentId, status);
  return { uploader, setStatus };
}

function setup(
  uploader: OpenFrameAttachmentUploader,
  options: { profile?: OpenFrameAttachmentProfile; chatAttachmentIds?: string[]; statusMaxWaitMs?: number } = {},
) {
  return renderHook(() =>
    useOpenFrameAttachmentUploads({
      profile: options.profile ?? OPENFRAME_MINGO_ATTACHMENT_PROFILE,
      uploader,
      chatAttachmentIds: options.chatAttachmentIds ?? [],
      statusPollMs: 5,
      statusMaxWaitMs: options.statusMaxWaitMs,
    }),
  );
}

beforeEach(() => {
  put.mockReset();
  put.mockResolvedValue(undefined);
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:preview'), revokeObjectURL: vi.fn() }));
});
afterEach(() => {
  vi.unstubAllGlobals();
});

describe('useOpenFrameAttachmentUploads', () => {
  it('takes a checked file through uploading to ready, with its token estimate, never claiming a scan', async () => {
    const { uploader, setStatus } = fakeUploader();
    let finishPut: () => void = () => {};
    put.mockImplementation((_url, _file, options) => {
      options?.onProgress?.(0.42);
      return new Promise(resolve => {
        finishPut = () => resolve();
      });
    });
    const { result } = setup(uploader);

    act(() => result.current.addFiles([png()]));
    await waitFor(() => expect(result.current.items[0]?.progress).toBe(42));
    expect(result.current.items[0]).toMatchObject({
      state: 'uploading',
      mediaType: 'image/png',
      thumbnailUrl: 'blob:preview',
    });
    expect(uploader.createUpload).toHaveBeenCalledWith(
      { name: 'shot.png', mediaType: 'image/png', size: PNG.length },
      expect.any(AbortSignal),
    );
    expect(put).toHaveBeenCalledWith(
      'https://storage.test/1',
      expect.any(File),
      expect.objectContaining({ headers: { a: 'b' } }),
    );
    expect(result.current.pending).toBe(true);
    expect(uploader.completeUpload).not.toHaveBeenCalled();

    act(() => finishPut());
    await waitFor(() => expect(uploader.completeUpload).toHaveBeenCalledWith('att_1', expect.any(AbortSignal)));
    await waitFor(() => expect(uploader.getStatuses).toHaveBeenCalledWith(['att_1'], expect.any(AbortSignal)));
    // The bytes are up and the server has not answered: still uploading, without a percent, and Send still waits.
    expect(result.current.items[0]).toMatchObject({ state: 'uploading', progress: undefined });
    expect(result.current.pending).toBe(true);

    setStatus({ attachmentId: 'att_1', state: 'ready', tokenEstimate: 2600 });
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    expect(result.current.items[0]).toMatchObject({ tokenEstimate: 2600, thumbnailUrl: 'blob:preview' });
    expect(result.current.ready.map(r => r.attachmentId)).toEqual(['att_1']);
    expect(result.current.pending).toBe(false);
  });

  it("takes complete's answer that the file is ready, with no status read", async () => {
    const { uploader } = fakeUploader();
    uploader.completeUpload.mockResolvedValue({ attachmentId: 'att_1', state: 'ready', tokenEstimate: 9 });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]).toMatchObject({ state: 'ready', tokenEstimate: 9 }));
    expect(uploader.getStatuses).not.toHaveBeenCalled();
  });

  it('complete answers scanning: the tile scans, Send waits, and the status read runs until ready', async () => {
    const { uploader, setStatus } = fakeUploader();
    uploader.completeUpload.mockResolvedValue({ attachmentId: 'att_1', state: 'scanning' });
    setStatus({ attachmentId: 'att_1', state: 'scanning' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('scanning'));
    expect(result.current.pending).toBe(true);
    await waitFor(() => expect(uploader.getStatuses).toHaveBeenCalledWith(['att_1'], expect.any(AbortSignal)));
    expect(result.current.items[0]?.state).toBe('scanning');

    setStatus({ attachmentId: 'att_1', state: 'ready', tokenEstimate: 40 });
    await waitFor(() => expect(result.current.items[0]).toMatchObject({ state: 'ready', tokenEstimate: 40 }));
    expect(result.current.pending).toBe(false);
  });

  it('shows scanning only while the server says a scan is running', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'scanning' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('scanning'));
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
  });

  it('refuses a file the checks reject without asking the host', async () => {
    const { uploader } = fakeUploader();
    const { result } = setup(uploader);
    act(() => result.current.addFiles([new File([EXE], 'setup.exe')]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('error'));
    expect(result.current.items[0]?.error).toBe('TYPE_NOT_ALLOWED');
    expect(uploader.createUpload).not.toHaveBeenCalled();
  });

  it('refuses an empty file without asking the host', async () => {
    const { uploader } = fakeUploader();
    const { result } = setup(uploader);
    act(() => result.current.addFiles([new File([], 'empty.txt', { type: 'text/plain' })]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('error'));
    expect(result.current.items[0]?.error).toBe('EMPTY_FILE');
    expect(uploader.createUpload).not.toHaveBeenCalled();
  });

  it('shows the code the host names when it refuses the complete call: a file the server could not read', async () => {
    const { uploader } = fakeUploader();
    uploader.completeUpload.mockRejectedValueOnce(new OpenFrameAttachmentUploadError('UNREADABLE'));
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('broken.txt')]));
    await waitFor(() => expect(result.current.items[0]).toMatchObject({ state: 'error', error: 'UNREADABLE' }));
    expect(uploader.getStatuses).not.toHaveBeenCalled();
  });

  it('shows the code the host names, and UPLOAD_FAILED for anything else', async () => {
    const { uploader } = fakeUploader();
    uploader.createUpload
      .mockRejectedValueOnce(new OpenFrameAttachmentUploadError('CHAT_LIMIT'))
      .mockRejectedValueOnce(new Error('500'));
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('a.txt'), text('b.txt')]));
    await waitFor(() => expect(result.current.items.map(i => i.error)).toEqual(['CHAT_LIMIT', 'UPLOAD_FAILED']));
  });

  it('fails a file whose PUT fails', async () => {
    const { uploader } = fakeUploader();
    put.mockRejectedValueOnce(new Error('Upload failed with status 403'));
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.error).toBe('UPLOAD_FAILED'));
    expect(uploader.getStatuses).not.toHaveBeenCalled();
  });

  it('shows a blocked file as BLOCKED and a failed one with the server code', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'blocked' });
    setStatus({ attachmentId: 'att_2', state: 'failed', error: 'TYPE_NOT_ALLOWED' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('a.txt'), text('b.txt')]));
    await waitFor(() => expect(result.current.items.map(i => i.error)).toEqual(['BLOCKED', 'TYPE_NOT_ALLOWED']));
    expect(result.current.ready).toEqual([]);
  });

  it('fails the waiting files after three status reads fail in a row', async () => {
    const { uploader } = fakeUploader();
    uploader.getStatuses.mockRejectedValue(new Error('network'));
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.error).toBe('UPLOAD_FAILED'));
    expect(uploader.getStatuses).toHaveBeenCalledTimes(3);
  });

  it('fails a file the server never finishes checking', async () => {
    const { uploader } = fakeUploader();
    const { result } = setup(uploader, { statusMaxWaitMs: 20 });
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.error).toBe('UPLOAD_FAILED'));
  });

  it('never asks about a file again once it failed for taking too long, so a late ready cannot revive it', async () => {
    const { uploader, setStatus } = fakeUploader();
    const { result } = setup(uploader, { statusMaxWaitMs: 20 });
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.error).toBe('UPLOAD_FAILED'));
    const askedBefore = uploader.getStatuses.mock.calls.length;
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    await new Promise(resolve => setTimeout(resolve, 40));
    expect(uploader.getStatuses.mock.calls.slice(askedBefore).flatMap(([ids]) => [...ids])).not.toContain('att_1');
    expect(result.current.items[0]).toMatchObject({ state: 'error', error: 'UPLOAD_FAILED' });
  });

  it('cancels an upload when its file is removed', async () => {
    const { uploader } = fakeUploader();
    let signal: AbortSignal | undefined;
    put.mockImplementation((_url, _file, options) => {
      signal = options?.signal;
      return new Promise(() => {});
    });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([png()]));
    await waitFor(() => expect(signal).toBeDefined());
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    expect(signal?.aborted).toBe(true);
    expect(result.current.items).toEqual([]);
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:preview');
  });

  it('drops the draft on the server when a file is removed after the server made it, even mid-upload', async () => {
    const { uploader } = fakeUploader();
    put.mockImplementation(() => new Promise(() => {}));
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(put).toHaveBeenCalled());
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    expect(uploader.deleteUpload).toHaveBeenCalledWith('att_1');
  });

  it('lets go of the pictures of files that leave for good, and keeps those a failed send can bring back', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([png()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    expect(URL.revokeObjectURL).not.toHaveBeenCalled();

    vi.mocked(URL.createObjectURL).mockReturnValueOnce('blob:dropped');
    put.mockImplementation(() => new Promise(() => {}));
    act(() => result.current.addFiles([png('other.png')]));
    await waitFor(() => expect(result.current.items).toHaveLength(1));
    act(() => result.current.clear());
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:dropped');
    expect(URL.revokeObjectURL).not.toHaveBeenCalledWith('blob:preview');
  });

  it('drops the draft on the server when a file whose bytes are up is removed', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    expect(uploader.deleteUpload).toHaveBeenCalledWith('att_1');
    expect(result.current.items).toEqual([]);
  });

  it('removes the file from the tray when the server does not drop its draft', async () => {
    const { uploader, setStatus } = fakeUploader();
    uploader.deleteUpload.mockRejectedValue(new Error('network'));
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    await waitFor(() => expect(uploader.deleteUpload).toHaveBeenCalledTimes(1));
    expect(result.current.items).toEqual([]);
  });

  it('removes a file whose host cannot drop drafts', async () => {
    const { uploader, setStatus } = fakeUploader();
    const { deleteUpload: _unused, ...withoutDelete } = uploader;
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const { result } = setup(withoutDelete);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    expect(result.current.items).toEqual([]);
  });

  it('uploads three files at a time', async () => {
    const { uploader } = fakeUploader();
    put.mockImplementation(() => new Promise(() => {}));
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('1.txt'), text('2.txt'), text('3.txt'), text('4.txt')]));
    await waitFor(() => expect(uploader.createUpload).toHaveBeenCalledTimes(3));
    expect(result.current.items).toHaveLength(4);
    expect(result.current.items.every(i => i.state === 'uploading')).toBe(true);
  });

  it('counts the files of an earlier pick against the message limit', async () => {
    const { uploader } = fakeUploader();
    const profile = { ...OPENFRAME_MINGO_ATTACHMENT_PROFILE, maxFilesPerMessage: 1 };
    const { result } = setup(uploader, { profile });
    act(() => {
      result.current.addFiles([text('a.txt')]);
      result.current.addFiles([text('b.txt')]);
    });
    await waitFor(() => expect(result.current.items).toHaveLength(2));
    expect(result.current.items[1]?.error).toBe('MESSAGE_LIMIT');
  });

  it('counts the files sent before against the chat limit', async () => {
    const { uploader } = fakeUploader();
    const held = Array.from(
      { length: OPENFRAME_MINGO_ATTACHMENT_PROFILE.maxFilesPerChat },
      (_, index) => `sent_${index}`,
    );
    const { result } = setup(uploader, { chatAttachmentIds: held });
    expect(result.current.chatFileCount).toBe(held.length);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.error).toBe('CHAT_LIMIT'));
  });

  it("counts a file back from a failed send once, as the tray's, though its row is still in the thread", async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const thread: { ids: string[] } = { ids: ['old_1'] };
    const { result, rerender } = renderHook(() =>
      useOpenFrameAttachmentUploads({
        profile: OPENFRAME_MINGO_ATTACHMENT_PROFILE,
        uploader,
        chatAttachmentIds: thread.ids,
        statusPollMs: 5,
      }),
    );
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    // The failed send's row keeps its file in the thread, and the file comes back into the tray.
    thread.ids = ['old_1', 'att_1'];
    rerender();
    act(() => result.current.restore([{ id: 'att_1', name: 'notes.txt', mediaType: 'text/plain' }]));
    expect(result.current.chatFileCount).toBe(1);
    expect(result.current.items).toHaveLength(1);
  });

  it('drops the drafts of every staged file when the conversation changes, not of the files a send took', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    setStatus({ attachmentId: 'att_2', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('sent.txt')]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    act(() => result.current.addFiles([text('staged.txt')]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));

    act(() => result.current.clear());
    expect(uploader.deleteUpload).toHaveBeenCalledTimes(1);
    expect(uploader.deleteUpload).toHaveBeenCalledWith('att_2');
    expect(result.current.items).toEqual([]);
  });

  it('drops a pick still being checked when the conversation changes', async () => {
    const { uploader } = fakeUploader();
    const { result } = setup(uploader);
    act(() => {
      result.current.addFiles([text()]);
      result.current.clear();
    });
    await act(async () => {
      await new Promise(resolve => setTimeout(resolve, 20));
    });
    expect(result.current.items).toEqual([]);
    expect(uploader.createUpload).not.toHaveBeenCalled();
  });

  it('drops the draft of a file the server refused when a send empties the tray', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    setStatus({ attachmentId: 'att_2', state: 'failed', error: 'TYPE_NOT_ALLOWED' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('ok.txt'), text('bad.txt')]));
    await waitFor(() => expect(result.current.items.map(item => item.state)).toEqual(['ready', 'error']));
    act(() => {
      result.current.takeForSend();
    });
    expect(uploader.deleteUpload).toHaveBeenCalledWith('att_2');
    expect(uploader.deleteUpload).not.toHaveBeenCalledWith('att_1');
  });

  it('hands the ready files to the send and empties the tray', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('ok.txt'), new File([EXE], 'bad.exe')]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    let taken: ReturnType<typeof result.current.takeForSend> = [];
    act(() => {
      taken = result.current.takeForSend();
    });
    expect(taken.map(t => [t.attachmentId, t.item.name])).toEqual([['att_1', 'ok.txt']]);
    expect(result.current.items).toEqual([]);
    // The message carries them: nothing is dropped on the server.
    expect(uploader.deleteUpload).not.toHaveBeenCalled();
  });

  it('puts the files of a failed send back, ready, and sends them again', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready', tokenEstimate: 7 });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('ok.txt')]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    expect(result.current.items).toEqual([]);

    act(() => result.current.restore([{ id: 'att_1', name: 'ok.txt', mediaType: 'text/plain', size: 5 }]));
    expect(result.current.items).toEqual([
      expect.objectContaining({ name: 'ok.txt', state: 'ready', tokenEstimate: 7 }),
    ]);
    act(() => result.current.restore([{ id: 'att_1', name: 'ok.txt', mediaType: 'text/plain' }]));
    expect(result.current.items).toHaveLength(1);

    let again: ReturnType<typeof result.current.takeForSend> = [];
    act(() => {
      again = result.current.takeForSend();
    });
    expect(again.map(t => t.attachmentId)).toEqual(['att_1']);
  });

  it('puts back the files of a send that fails after a later send went out', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    setStatus({ attachmentId: 'att_2', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('first.txt')]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    act(() => result.current.addFiles([text('second.txt')]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });

    act(() => result.current.restore([{ id: 'att_1', name: 'first.txt', mediaType: 'text/plain' }]));
    expect(result.current.items.map(item => item.name)).toEqual(['first.txt']);
  });

  it('brings back a file the refusal of a send named as refused, with its code, and the rest ready', async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    setStatus({ attachmentId: 'att_2', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text('kept.txt'), text('gone.txt')]));
    await waitFor(() => expect(result.current.ready).toHaveLength(2));
    act(() => {
      result.current.takeForSend();
    });

    act(() =>
      result.current.restore(
        [
          { id: 'att_1', name: 'kept.txt', mediaType: 'text/plain' },
          { id: 'att_2', name: 'gone.txt', mediaType: 'text/plain' },
        ],
        new Map([['att_2', 'UPLOAD_FAILED']]),
      ),
    );
    expect(result.current.items).toEqual([
      expect.objectContaining({ name: 'kept.txt', state: 'ready' }),
      expect.objectContaining({ name: 'gone.txt', state: 'error', error: 'UPLOAD_FAILED' }),
    ]);
    expect(result.current.ready.map(r => r.attachmentId)).toEqual(['att_1']);
  });

  it("stops counting a failed send's file the user lets go, though its row stays in the thread", async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const thread: { ids: string[] } = { ids: [] };
    const { result, rerender } = renderHook(() =>
      useOpenFrameAttachmentUploads({
        profile: OPENFRAME_MINGO_ATTACHMENT_PROFILE,
        uploader,
        chatAttachmentIds: thread.ids,
        statusPollMs: 5,
      }),
    );
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    thread.ids = ['att_1'];
    rerender();
    act(() => result.current.restore([{ id: 'att_1', name: 'notes.txt', mediaType: 'text/plain' }]));
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    // Once the server dropped the draft, which proves it never took the file.
    await waitFor(() => expect(result.current.chatFileCount).toBe(0));
  });

  it("keeps counting a failed send's file the server would not drop: the send may have reached it", async () => {
    const { uploader, setStatus } = fakeUploader();
    uploader.deleteUpload.mockRejectedValue(new Error('Sent attachments cannot be deleted as drafts'));
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const thread: { ids: string[] } = { ids: [] };
    const { result, rerender } = renderHook(() =>
      useOpenFrameAttachmentUploads({
        profile: OPENFRAME_MINGO_ATTACHMENT_PROFILE,
        uploader,
        chatAttachmentIds: thread.ids,
        statusPollMs: 5,
      }),
    );
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    thread.ids = ['att_1'];
    rerender();
    act(() => result.current.restore([{ id: 'att_1', name: 'notes.txt', mediaType: 'text/plain' }]));
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    await waitFor(() => expect(uploader.deleteUpload).toHaveBeenCalledWith('att_1'));
    await act(async () => {
      await Promise.resolve();
    });
    expect(result.current.chatFileCount).toBe(1);
  });

  it('ignores files it did not take for a send', () => {
    const { uploader } = fakeUploader();
    const { result } = setup(uploader);
    act(() => result.current.restore([{ id: 'att_9', name: 'x.txt', mediaType: 'text/plain' }]));
    expect(result.current.items).toEqual([]);
  });

  it('cancels everything on unmount', async () => {
    const { uploader } = fakeUploader();
    let signal: AbortSignal | undefined;
    put.mockImplementation((_url, _file, options) => {
      signal = options?.signal;
      return new Promise(() => {});
    });
    const { result, unmount } = setup(uploader);
    act(() => result.current.addFiles([png()]));
    await waitFor(() => expect(signal).toBeDefined());
    unmount();
    expect(signal?.aborted).toBe(true);
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:preview');
  });

  it("keeps a refused send's notice, also with no file back, until the next pick, removal, send or clear", async () => {
    const { uploader, setStatus } = fakeUploader();
    setStatus({ attachmentId: 'att_1', state: 'ready' });
    const { result } = setup(uploader);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.state).toBe('ready'));
    act(() => {
      result.current.takeForSend();
    });
    const notice = 'Files do not fit the remaining chat context';

    act(() => result.current.restore([sent('att_1')], new Map(), notice));
    expect(result.current.notice).toBe(notice);
    expect(result.current.items).toEqual([expect.objectContaining({ name: 'notes.txt', state: 'ready' })]);
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    expect(result.current.notice).toBeUndefined();

    const leaves: Array<() => void> = [
      () => result.current.addFiles([text('other.txt')]),
      () => result.current.takeForSend(),
      () => result.current.clear(),
    ];
    for (const leave of leaves) {
      act(() => result.current.restore([], undefined, notice));
      expect(result.current.notice).toBe(notice);
      act(() => leave());
      expect(result.current.notice).toBeUndefined();
    }
  });
});

describe("useOpenFrameAttachmentUploads: the chat limit by the server's count", () => {
  /** The hook in a chat whose loaded thread and server count the test moves. */
  function inChat(uploader: OpenFrameAttachmentUploader, chat: { ids: string[]; count?: number | null }) {
    return renderHook(() =>
      useOpenFrameAttachmentUploads({
        profile: OPENFRAME_MINGO_ATTACHMENT_PROFILE,
        uploader,
        chatAttachmentIds: chat.ids,
        dialogAttachmentCount: chat.count,
        statusPollMs: 5,
      }),
    );
  }

  /** A fake uploader whose files are ready as soon as the server is asked. */
  function readyUploader() {
    const fake = fakeUploader();
    for (let n = 1; n <= 9; n += 1) fake.setStatus({ attachmentId: `att_${n}`, state: 'ready' });
    return fake.uploader;
  }

  async function stage(result: { current: OpenFrameAttachmentUploads }, count: number) {
    const before = result.current.ready.length;
    act(() => result.current.addFiles(Array.from({ length: count }, (_, index) => text(`f${index}.txt`))));
    await waitFor(() => expect(result.current.ready).toHaveLength(before + count));
  }

  it('counts the files of history pages not loaded: the 21st pick is refused here', async () => {
    const uploader = readyUploader();
    const { result } = inChat(uploader, { ids: ['a', 'b', 'c'], count: 20 });
    expect(result.current.chatFileCount).toBe(20);
    act(() => result.current.addFiles([text()]));
    await waitFor(() => expect(result.current.items[0]?.error).toBe('CHAT_LIMIT'));
    expect(uploader.createUpload).not.toHaveBeenCalled();
  });

  it('counts a send once, before the count holds it and after', async () => {
    const chat = { ids: ['o1', 'o2', 'o3', 'o4', 'o5'], count: 15 };
    const { result, rerender } = inChat(readyUploader(), chat);
    await stage(result, 3);
    act(() => {
      result.current.takeForSend();
    });
    chat.ids = [...chat.ids, 'att_1', 'att_2', 'att_3'];
    rerender();
    expect(result.current.chatFileCount).toBe(18);
    chat.count = 18;
    rerender();
    expect(result.current.chatFileCount).toBe(18);
    rerender();
    expect(result.current.chatFileCount).toBe(18);
  });

  it("counts a failed send's files as the tray's, not the chat's", async () => {
    const chat = { ids: [] as string[], count: 15 };
    const { result, rerender } = inChat(readyUploader(), chat);
    await stage(result, 2);
    act(() => {
      result.current.takeForSend();
    });
    expect(result.current.chatFileCount).toBe(17);
    chat.ids = ['att_1', 'att_2'];
    rerender();
    act(() => result.current.restore([sent('att_1'), sent('att_2')]));
    expect(result.current.chatFileCount).toBe(15);
    expect(result.current.items).toHaveLength(2);
  });

  it('counts the thread alone without a count', () => {
    const { result } = inChat(readyUploader(), { ids: ['a', 'b'], count: null });
    expect(result.current.chatFileCount).toBe(2);
  });

  it("starts over in another dialog: the last one's sends do not carry over", async () => {
    const chat: { ids: string[]; count: number | null } = { ids: [], count: 15 };
    const { result, rerender } = inChat(readyUploader(), chat);
    await stage(result, 1);
    act(() => {
      result.current.takeForSend();
    });
    expect(result.current.chatFileCount).toBe(16);
    chat.count = null;
    rerender();
    expect(result.current.chatFileCount).toBe(0);
    chat.count = 2;
    rerender();
    expect(result.current.chatFileCount).toBe(2);
  });

  it("never takes a rise of the count for a failed send's files the user let go", async () => {
    const chat = { ids: [] as string[], count: 10 };
    const { result, rerender } = inChat(readyUploader(), chat);
    await stage(result, 2);
    act(() => {
      result.current.takeForSend();
    });
    act(() => result.current.restore([sent('att_1'), sent('att_2')]));
    for (const { id } of [...result.current.items]) act(() => result.current.remove(id));
    await stage(result, 3);
    act(() => {
      result.current.takeForSend();
    });
    expect(result.current.chatFileCount).toBe(13);
    chat.count = 13;
    rerender();
    expect(result.current.chatFileCount).toBe(13);
  });

  it('counts the files of a send that failed and went again once', async () => {
    const chat = { ids: [] as string[], count: 10 };
    const { result, rerender } = inChat(readyUploader(), chat);
    await stage(result, 2);
    act(() => {
      result.current.takeForSend();
    });
    act(() => result.current.restore([sent('att_1'), sent('att_2')]));
    act(() => {
      result.current.takeForSend();
    });
    expect(result.current.chatFileCount).toBe(12);
    chat.count = 12;
    rerender();
    expect(result.current.chatFileCount).toBe(12);
  });
});

describe('useOpenFrameAttachmentUploads: a file held by a limit when a slot frees', () => {
  const csv = (name = 'data.csv') => new File(['p,q'], name, { type: 'text/csv' });
  const sentBefore = (count: number) => Array.from({ length: count }, (_, index) => `sent_${index}`);
  /** complete answers at once: ready, or refused with the code the test gives per server id. */
  function answering(refusals: Record<string, 'TEXT_TOO_LONG'> = {}) {
    const fake = fakeUploader();
    fake.uploader.completeUpload.mockImplementation(attachmentId =>
      Promise.resolve(
        refusals[attachmentId]
          ? { attachmentId, state: 'failed', error: refusals[attachmentId] }
          : { attachmentId, state: 'ready' },
      ),
    );
    return fake;
  }

  it("lets the file in when the server refuses another one of the pick (the ticket's steps)", async () => {
    const { uploader } = answering({ att_2: 'TEXT_TOO_LONG' });
    const { result } = setup(uploader, { chatAttachmentIds: sentBefore(17) });

    act(() => result.current.addFiles([text('a.txt'), text('big.txt'), text('c.txt'), csv()]));
    await waitFor(() =>
      expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['ready', 'TEXT_TOO_LONG', 'ready', 'ready']),
    );
    expect(result.current.items[3]).toMatchObject({ name: 'data.csv', mediaType: 'text/csv' });
    expect(uploader.createUpload).toHaveBeenCalledTimes(4);
    expect(result.current.ready.map(r => r.item.name)).toEqual(['a.txt', 'c.txt', 'data.csv']);
  });

  it('lets in the first held file in tray order when one is removed, and keeps the next one held', async () => {
    const { uploader } = answering();
    const { result } = setup(uploader, { chatAttachmentIds: sentBefore(19) });

    act(() => result.current.addFiles([text('a.txt'), text('b.txt'), text('c.txt')]));
    await waitFor(() =>
      expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['ready', 'CHAT_LIMIT', 'CHAT_LIMIT']),
    );
    act(() => result.current.remove(result.current.items[0]?.id ?? ''));
    await waitFor(() => expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['ready', 'CHAT_LIMIT']));
    expect(result.current.items.map(i => i.name)).toEqual(['b.txt', 'c.txt']);
    expect(uploader.createUpload).toHaveBeenCalledTimes(2);
  });

  it('lets a file held by the message limit in once a file of the message is removed', async () => {
    const { uploader } = answering();
    const profile = { ...OPENFRAME_MINGO_ATTACHMENT_PROFILE, maxFilesPerMessage: 2 };
    const { result } = setup(uploader, { profile });

    act(() => result.current.addFiles([text('a.txt'), text('b.txt'), text('c.txt')]));
    await waitFor(() =>
      expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['ready', 'ready', 'MESSAGE_LIMIT']),
    );
    act(() => result.current.remove(result.current.items[1]?.id ?? ''));
    await waitFor(() => expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['ready', 'ready']));
  });

  it('never uploads again a file the server refused with a limit code, though a slot is free', async () => {
    const { uploader } = answering();
    uploader.createUpload.mockRejectedValueOnce(new OpenFrameAttachmentUploadError('CHAT_LIMIT'));
    const { result } = setup(uploader);

    act(() => result.current.addFiles([text('a.txt')]));
    await waitFor(() => expect(result.current.items[0]).toMatchObject({ state: 'error', error: 'CHAT_LIMIT' }));
    await new Promise(resolve => setTimeout(resolve, 30));
    expect(uploader.createUpload).toHaveBeenCalledTimes(1);
    expect(result.current.items[0]).toMatchObject({ state: 'error', error: 'CHAT_LIMIT' });
  });

  it('keeps a held file held when the server refuses another file of the pick for the chat limit', async () => {
    const { uploader } = answering();
    uploader.createUpload.mockRejectedValueOnce(new OpenFrameAttachmentUploadError('CHAT_LIMIT'));
    const { result } = setup(uploader, { chatAttachmentIds: sentBefore(19) });

    act(() => result.current.addFiles([text('a.txt'), text('b.txt')]));
    await waitFor(() =>
      expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['CHAT_LIMIT', 'CHAT_LIMIT']),
    );
    await new Promise(resolve => setTimeout(resolve, 30));
    // The server counts more files than this client: its refusal frees no slot, so b.txt is not sent up to be refused.
    expect(uploader.createUpload).toHaveBeenCalledTimes(1);
    expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['CHAT_LIMIT', 'CHAT_LIMIT']);
  });

  it('keeps a held file held when the server status refuses another file for the chat limit', async () => {
    const { uploader } = answering();
    uploader.completeUpload.mockResolvedValueOnce({ attachmentId: 'att_1', state: 'failed', error: 'CHAT_LIMIT' });
    const { result } = setup(uploader, { chatAttachmentIds: sentBefore(19) });

    act(() => result.current.addFiles([text('a.txt'), text('b.txt')]));
    await waitFor(() =>
      expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['CHAT_LIMIT', 'CHAT_LIMIT']),
    );
    await new Promise(resolve => setTimeout(resolve, 30));
    expect(uploader.createUpload).toHaveBeenCalledTimes(1);
  });

  it('keeps a held file held when the freed slot is taken by a pick made before', async () => {
    const { uploader } = answering();
    const { result } = setup(uploader, { chatAttachmentIds: sentBefore(19) });

    act(() => result.current.addFiles([text('a.txt'), text('b.txt')]));
    await waitFor(() => expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['ready', 'CHAT_LIMIT']));
    act(() => {
      result.current.remove(result.current.items[0]?.id ?? '');
      result.current.addFiles([text('c.txt')]);
    });
    // The removal frees one slot; the pick made in the same breath is checked first and takes it.
    await waitFor(() => expect(result.current.items.map(i => i.error ?? i.state)).toEqual(['CHAT_LIMIT', 'ready']));
    expect(result.current.items.map(i => i.name)).toEqual(['b.txt', 'c.txt']);
  });
});
