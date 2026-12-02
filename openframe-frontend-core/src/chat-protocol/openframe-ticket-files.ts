/**
 * The receipt a thread shows after an OpenFrame chat's files were added to a ticket (`TICKET_FILES_ADDED`: a Fae send on
 * its ticket, an escalation, Mingo's new ticket): one system row, drawn as a centred chip ("2 FILES ADDED TO TICKET
 * #1003"). The row's text part says the same, so a renderer that does not know the receipt still shows something
 * meaningful.
 *
 * Server-safe: no React, no browser APIs.
 */

import type { OpenFrameTicketFilesReceipt } from './chat-message';

/** "2 files added to ticket #1003", "1 file added to ticket #1002", "3 files added to the ticket" (no number). */
export function openFrameTicketFilesText({
  attachedFileCount,
  ticketNumber,
}: Pick<OpenFrameTicketFilesReceipt, 'attachedFileCount' | 'ticketNumber'>): string {
  const files = `${attachedFileCount} ${attachedFileCount === 1 ? 'file' : 'files'}`;
  const ticket = ticketNumber != null ? `ticket #${ticketNumber}` : 'the ticket';
  return `${files} added to ${ticket}`;
}

/**
 * The receipt a `TICKET_FILES_ADDED` entry carries (the live chunk, or the persisted part with its aliased id read back),
 * or null when it names no ticket or no file: what a history read that selects none of its fields gets.
 */
export function openFrameTicketFilesReceiptOf(raw: {
  ticketId?: unknown;
  ticketNumber?: unknown;
  attachedFileCount?: unknown;
}): OpenFrameTicketFilesReceipt | null {
  const ticketId = typeof raw.ticketId === 'string' ? raw.ticketId.trim() : '';
  const count = raw.attachedFileCount;
  if (!ticketId || typeof count !== 'number' || !Number.isInteger(count) || count <= 0) return null;
  return {
    ticketId,
    attachedFileCount: count,
    ...(typeof raw.ticketNumber === 'number' ? { ticketNumber: raw.ticketNumber } : {}),
  };
}
