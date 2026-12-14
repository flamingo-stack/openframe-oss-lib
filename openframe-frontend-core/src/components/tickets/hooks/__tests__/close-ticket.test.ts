import { describe, expect, it, vi } from 'vitest';
import { type MappedTicketActionError, TOAST_COPY } from '../../types';
import { closeTicketWithNote, type CloseTicketRun } from '../close-ticket';
import {
  mapCloseWithNoteError,
  mapTicketActionError,
  REPLY_FAILURE_CODES,
  TicketActionFailure,
} from '../ticket-action-errors';

const failure = (code: MappedTicketActionError['code']): MappedTicketActionError => ({
  code,
  message: 'support text',
  supportSystemDown: false,
  removeRowFromCache: false,
});

// `errors` are what takeError hands back, in order: before the update, then after it.
function run(ok: boolean, errors: (MappedTicketActionError | null)[], resolution?: string) {
  const takes = [...errors];
  const onResolutionPosted = vi.fn();
  const r = {
    resolution,
    options: { onResolutionPosted },
    update: vi.fn<CloseTicketRun['update']>(() => Promise.resolve(ok)),
    takeError: vi.fn(() => takes.shift() ?? null),
    refreshConversation: vi.fn(() => Promise.resolve()),
  };
  return { r, onResolutionPosted };
}

describe('closeTicketWithNote', () => {
  it('closes without a note on the status copy, reading no error and refreshing nothing', async () => {
    const { r } = run(false, [failure('UNKNOWN')], '   ');
    await expect(closeTicketWithNote(r)).resolves.toBe(false);
    expect(r.update).toHaveBeenCalledWith({ status: 'CLOSED' }, TOAST_COPY.unconfirmed.status);
    expect(r.takeError).not.toHaveBeenCalled();
    expect(r.refreshConversation).not.toHaveBeenCalled();
  });

  it('sends the trimmed note on the reply copy and the close mapper', async () => {
    const { r, onResolutionPosted } = run(true, [], '  Fixed it  ');
    await expect(closeTicketWithNote(r)).resolves.toBe(true);
    expect(r.update).toHaveBeenCalledWith(
      { status: 'CLOSED', resolution: 'Fixed it' },
      TOAST_COPY.unconfirmed.reply,
      mapCloseWithNoteError,
    );
    expect(onResolutionPosted).not.toHaveBeenCalled();
    expect(r.refreshConversation).not.toHaveBeenCalled();
  });

  it('drops a stale error first, so an earlier failure does not count as this close', async () => {
    const { r, onResolutionPosted } = run(true, [failure('HUBSPOT_UPDATE_AFTER_REPLY_FAILED')], 'note');
    await closeTicketWithNote(r);
    expect(r.takeError).toHaveBeenCalledTimes(2);
    expect(onResolutionPosted).not.toHaveBeenCalled();
    expect(r.refreshConversation).not.toHaveBeenCalled();
  });

  it('tells the caller the note was posted when the status change failed after it', async () => {
    const { r, onResolutionPosted } = run(false, [null, failure('HUBSPOT_UPDATE_AFTER_REPLY_FAILED')], 'note');
    await expect(closeTicketWithNote(r)).resolves.toBe(false);
    expect(onResolutionPosted).toHaveBeenCalledTimes(1);
    expect(r.refreshConversation).toHaveBeenCalledTimes(1);
  });

  it('keeps the note on any other failure and still refreshes the conversation', async () => {
    const { r, onResolutionPosted } = run(false, [null, failure('HUBSPOT_5XX')], 'note');
    await closeTicketWithNote(r);
    expect(onResolutionPosted).not.toHaveBeenCalled();
    expect(r.refreshConversation).toHaveBeenCalledTimes(1);
  });

  it('refreshes nothing when the close never ran (the row was busy)', async () => {
    const { r } = run(false, [null, null], 'note');
    await closeTicketWithNote(r);
    expect(r.refreshConversation).not.toHaveBeenCalled();
  });
});

describe('mapCloseWithNoteError', () => {
  it.each([...REPLY_FAILURE_CODES])("shows support's own text for the reply code %s", code => {
    const mapped = mapCloseWithNoteError(new TicketActionFailure(code, 'support text'));
    expect(mapped).toEqual({ ...mapTicketActionError(new TicketActionFailure(code, 'x')), message: 'support text' });
  });

  it("keeps the lib's copy when a reply code comes with no text", () => {
    const err = new TicketActionFailure('HUBSPOT_5XX', '');
    expect(mapCloseWithNoteError(err)).toEqual(mapTicketActionError(err));
  });

  it('maps every other failure as mapTicketActionError does', () => {
    const err = new TicketActionFailure('TICKET_NOT_FOUND', 'support text');
    expect(mapCloseWithNoteError(err)).toEqual(mapTicketActionError(err));
    expect(mapCloseWithNoteError(new Error('boom'))).toEqual(mapTicketActionError(new Error('boom')));
  });
});
