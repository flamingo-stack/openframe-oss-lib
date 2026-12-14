/**
 * A ticket close, with or without a resolution note: which copy a failure
 * gets, and what a failed close with a note does next. Pure (no React), so
 * `use-ticket-actions.ts` only binds the ticket and runs it.
 */

import { type CloseTicketOptions, type MappedTicketActionError, TOAST_COPY } from '../types';
import { mapCloseWithNoteError } from './ticket-action-errors';

export interface CloseTicketRun {
  /** The note the person typed; blank means a close without a note. */
  resolution?: string;
  options?: CloseTicketOptions;
  /** `updateTicket` with the ticket, the success toast and the action bound. */
  update: (
    serverArgs: { status: 'CLOSED'; resolution?: string },
    unconfirmedMessage: string,
    mapError?: (err: unknown) => MappedTicketActionError,
  ) => Promise<boolean>;
  /** Returns the mapped error the last failed `update` left, and clears it. */
  takeError: () => MappedTicketActionError | null;
  refreshConversation: () => Promise<void>;
}

export async function closeTicketWithNote(run: CloseTicketRun): Promise<boolean> {
  const note = run.resolution?.trim();
  if (!note) return run.update({ status: 'CLOSED' }, TOAST_COPY.unconfirmed.status);

  // The backend posts the note as a message first and changes the status
  // second, so a failed close may have posted it: an unconfirmed answer gets
  // the reply's copy, a reply code the backend's own text, and the
  // conversation is refetched so a note that landed shows before the person
  // retries.
  run.takeError(); // drop a stale failure, so the read below is this close's
  const ok = await run.update(
    { status: 'CLOSED', resolution: note },
    TOAST_COPY.unconfirmed.reply,
    mapCloseWithNoteError,
  );
  const mapped = run.takeError();
  if (!ok && mapped) {
    if (mapped.code === 'HUBSPOT_UPDATE_AFTER_REPLY_FAILED') run.options?.onResolutionPosted?.();
    await run.refreshConversation();
  }
  return ok;
}
