// ========== Message Type Definitions ==========

export const MESSAGE_TYPE = {
  TEXT: 'TEXT',
  THINKING: 'THINKING',
  ASK: 'ASK',
  /** The records an answer was given: `sources` on the entry, what becomes its source parts. */
  ATTACHMENTS: 'ATTACHMENTS',
  /** The records the answer shows as cards, chosen by the model's `show_records`
   *  tool call and checked by the server: a part of the message of its own, drawn
   *  where the call was made. A record named in the text is a chip, never a card. */
  RECORD_CARDS: 'RECORD_CARDS',
  EXECUTING_TOOL: 'EXECUTING_TOOL',
  EXECUTED_TOOL: 'EXECUTED_TOOL',
  APPROVAL_REQUEST: 'APPROVAL_REQUEST',
  APPROVAL_RESULT: 'APPROVAL_RESULT',
  ESCALATION_OFFER: 'ESCALATION_OFFER',
  TICKET_ESCALATED: 'TICKET_ESCALATED',
  TICKET_FILES_ADDED: 'TICKET_FILES_ADDED',
  TICKET_EVENT: 'TICKET_EVENT',
  ERROR: 'ERROR',
  MESSAGE_START: 'MESSAGE_START',
  MESSAGE_END: 'MESSAGE_END',
  MESSAGE_REQUEST: 'MESSAGE_REQUEST',
  AI_METADATA: 'AI_METADATA',
  TOKEN_USAGE: 'TOKEN_USAGE',
  CONTEXT_COMPACTION_START: 'CONTEXT_COMPACTION_START',
  CONTEXT_COMPACTION_END: 'CONTEXT_COMPACTION_END',
  DIRECT_MESSAGE: 'DIRECT_MESSAGE',
  SYSTEM: 'SYSTEM',
  DIALOG_CLOSED: 'DIALOG_CLOSED',
  /** The saved rules (Mingo Memory) an answer followed, by the answer's message id; read with `Message.appliedMingoRules`. */
  APPLIED_RULES: 'APPLIED_RULES',
  /** An email's envelope (email-to-ticket): the second part of an email message, after the TEXT part of its body. */
  EMAIL: 'EMAIL',
} as const;

export type MessageType = (typeof MESSAGE_TYPE)[keyof typeof MESSAGE_TYPE];
