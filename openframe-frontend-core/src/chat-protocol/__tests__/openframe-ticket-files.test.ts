/** The ticket receipt: its words, and what a `TICKET_FILES_ADDED` entry carries. */

import { describe, expect, it } from 'vitest';
import { openFrameTicketFilesReceiptOf, openFrameTicketFilesText } from '../openframe-ticket-files';

describe('openFrameTicketFilesText', () => {
  it('counts the files and names the ticket by its number', () => {
    expect(openFrameTicketFilesText({ attachedFileCount: 2, ticketNumber: 1003 })).toBe(
      '2 files added to ticket #1003',
    );
    expect(openFrameTicketFilesText({ attachedFileCount: 1, ticketNumber: 1002 })).toBe('1 file added to ticket #1002');
  });

  it('says "the ticket" when the number is unknown', () => {
    expect(openFrameTicketFilesText({ attachedFileCount: 3 })).toBe('3 files added to the ticket');
    expect(openFrameTicketFilesText({ attachedFileCount: 3, ticketNumber: null })).toBe('3 files added to the ticket');
  });
});

describe('openFrameTicketFilesReceiptOf', () => {
  it('reads the ticket, its number and the count', () => {
    expect(
      openFrameTicketFilesReceiptOf({ ticketId: 'VGlja2V0OnQtOQ', ticketNumber: 1003, attachedFileCount: 2 }),
    ).toEqual({ ticketId: 'VGlja2V0OnQtOQ', ticketNumber: 1003, attachedFileCount: 2 });
  });

  it('leaves the number out when the ticket has none', () => {
    expect(openFrameTicketFilesReceiptOf({ ticketId: 't-9', ticketNumber: null, attachedFileCount: 1 })).toEqual({
      ticketId: 't-9',
      attachedFileCount: 1,
    });
  });

  it('is nothing without a ticket or a file: an entry whose fields were not asked for', () => {
    expect(openFrameTicketFilesReceiptOf({})).toBeNull();
    expect(openFrameTicketFilesReceiptOf({ ticketId: '  ', attachedFileCount: 2 })).toBeNull();
    expect(openFrameTicketFilesReceiptOf({ ticketId: 't-9', attachedFileCount: 0 })).toBeNull();
    expect(openFrameTicketFilesReceiptOf({ ticketId: 't-9', attachedFileCount: -1 })).toBeNull();
    expect(openFrameTicketFilesReceiptOf({ ticketId: 't-9', attachedFileCount: 1.5 })).toBeNull();
    expect(openFrameTicketFilesReceiptOf({ ticketId: 't-9', attachedFileCount: '2' })).toBeNull();
  });
});
