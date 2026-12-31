/**
 * THE GraphQL document an OpenFrame chat reads a dialog's history with, and the read of its answer: the counterpart of
 * `createMingoDecoder` (which reads what each persisted part says). Every OpenFrame chat (Mingo and tickets in the web
 * app, the Fae client) posts it to its `/chat/graphql`; each keeps only its own HTTP client and auth.
 *
 * It selects `Message.parts`, every field the decoder reads, and nothing for a backend older than that schema: a
 * GraphQL error is an error.
 *
 * Five fields are ALIASED. GraphQL's SameResponseShape rule compares response keys across the whole selection,
 * non-overlapping types included, so `text` (`String!` on `TextData`) cannot share its key with the nullable
 * `EscalationOfferData.text`, `TicketEscalatedData.text` or `AskData.text`, nor `reason` with the enum
 * `TicketEscalatedData.reason`, nor `TicketEscalatedData.ticketId` (`String`) with `TicketFilesAddedData.ticketId`
 * (`ID!`). `historicalMessageOfNode` puts each back under the name the decoder reads.
 */

import type { ChatApprovalRuleScope, HistoricalMessage } from '../components/chat/types/message.types';
import { MINGO_APPLIED_RULES_SELECTION, MINGO_APPLIED_SESSION_NOTES_SELECTION } from './applied-rules';
import {
  isOpenFrameAttachmentErrorCode,
  type OpenFrameAttachmentErrorCode,
  type OpenFrameMessageAttachment,
} from './attachment-profiles';
import type { ChatApprovalToolCallInput } from './chat-message';
import { MINGO_MESSAGE_ATTACHMENTS_SELECTION } from './openframe-message-attachments';

/** Response key → the field it is selected for, per persisted part type. */
const ALIASED_FIELDS: Record<string, { alias: string; field: string }> = {
  ESCALATION_OFFER: { alias: 'offerText', field: 'text' },
  TICKET_ESCALATED: { alias: 'escalatedText', field: 'text' },
  TICKET_FILES_ADDED: { alias: 'filesTicketId', field: 'ticketId' },
  TICKET_EVENT: { alias: 'ticketEventReason', field: 'reason' },
  ASK: { alias: 'askIntro', field: 'text' },
};

/**
 * An email's sender and envelope (email-to-ticket). Only a backend with email-to-ticket on has the types, and a document
 * that names a type its schema lacks is refused whole, so they are asked for only on request.
 */
const EMAIL_OWNER_SELECTION = `
            ... on EmailOwner {
              address
              name
            }`;
const EMAIL_PART_SELECTION = `
            ... on EmailData {
              direction
              from {
                address
                name
              }
              to {
                address
                name
              }
              cc {
                address
                name
              }
              subject
              quotedText
              deliveryState
              deliveryFailureReason
              automatic
            }`;

/** The files a chat's ticket took (`TICKET_FILES_ADDED`): a type only a backend with chat attachments has. */
const TICKET_FILES_PART_SELECTION = `
            ... on TicketFilesAddedData {
              ${ALIASED_FIELDS.TICKET_FILES_ADDED.alias}: ticketId
              ticketNumber
              attachedFileCount
            }`;

export interface MingoMessagesQueryOptions {
  /** Email messages draw as emails: their sender and envelope. Only for a backend with email-to-ticket on. */
  email?: boolean;
  /**
   * Each message's files (`Message.attachments`) and the files a ticket took from the chat (`TicketFilesAddedData`).
   * Only for a backend with chat attachments.
   */
  attachments?: boolean;
  /** The saved rules each answer followed (`Message.appliedMingoRules`). Only for a backend with Mingo Memory. */
  appliedRules?: boolean;
  /** The session notes each answer used. Only for a backend with `Message.appliedMingoSessionNotes`. */
  appliedSessionNotes?: boolean;
  /**
   * Standing approvals: what each saved pending call allows (`allowedApprovalRuleScopes`) and what each answer gave
   * (`ApprovalResultData.ruleScope`). Only on the compatible Mingo backend.
   */
  approvalRuleScopes?: boolean;
  /**
   * The playbook the message started, typed or tapped (`TextData.playbookCommand`). Only for a backend with
   * playbooks; it answers operators alone, so an end user's app never asks.
   */
  playbookCommand?: boolean;
  /** Whether a question takes only its options (`AskData.listedOnly`). Only for a backend that says so. */
  askListedOnly?: boolean;
}

/** The document, with the optional selections in their places (empty strings without them). */
const messagesQuery = (
  emailOwner: string,
  emailPart: string,
  attachments: string,
  ticketFilesPart: string,
  appliedMemory: string,
  approvalRuleScopes: string,
  approvalResultRuleScope: string,
  playbookCommand: string,
  askListedOnly: string,
) => `
  query GetDialogMessages($dialogId: ID!, $chatType: ChatType, $cursor: String, $limit: Int, $sortField: String, $sortDirection: SortDirection) {
    messages(
      dialogId: $dialogId
      chatType: $chatType
      first: $limit
      after: $cursor
      sort: { field: $sortField, direction: $sortDirection }
    ) {
      edges {
        cursor
        node {
          id
          dialogId
          chatType
          dialogMode
          createdAt
          lastChunkStreamSeq${attachments}${appliedMemory}
          owner {
            type
            ... on AdminOwner {
              user {
                id
                firstName
                lastName
                image {
                  imageUrl
                  hash
                }
              }
            }
            ... on AssistantOwner {
              model
              modelName
              providerName
              contextWindow
            }${emailOwner}
          }
          parts {
            type
            ... on TextData {
              text
              contextItems {
                type
                id
              }${playbookCommand}
            }
            ... on ThinkingData {
              text
            }
            ... on SystemData {
              text
            }
            ... on AskData {
              ${ALIASED_FIELDS.ASK.alias}: text
              question
              options {
                label
                description
              }${askListedOnly}
            }
            ... on RecordData {
              sources {
                type
                sourceId
                url
                title
                mediaType
                filename
              }
            }
            ... on RecordCardsData {
              records
            }
            ... on ExecutingToolData {
              integratedToolType
              toolFunction
              title
              toolExplanation
              parameters
              requiresApproval
              approvalStatus
              toolExecutionRequestId
              policyReview {
                decision
                approvalLevel
                policyLevel
                operationCodes
                matchedRules {
                  code
                  label
                }
                reason
              }
            }
            ... on ExecutedToolData {
              integratedToolType
              toolFunction
              result
              resultIsAnswer
              success
              requiredApproval
              approvalStatus
              toolExecutionRequestId
            }
            ... on ApprovalRequestData {
              approvalRequestId
              approvalType
              command
              explanation
              toolCalls {
                toolExecutionRequestId
                toolName
                toolTitle
                toolExplanation
                toolType
                requiresApproval
                approvalType
                toolCallArguments${approvalRuleScopes}
                policyReview {
                  decision
                  approvalLevel
                  policyLevel
                  operationCodes
                  matchedRules {
                    code
                    label
                  }
                  reason
                }
              }
            }
            ... on ApprovalResultData {
              approvalRequestId
              approved
              approvalType
              resolvedByName${approvalResultRuleScope}
            }
            ... on EscalationOfferData {
              offerId
              state
              ${ALIASED_FIELDS.ESCALATION_OFFER.alias}: text
              origin
              resolvedByName
            }
            ... on TicketEscalatedData {
              ticketId
              ticketNumber
              reason
              ${ALIASED_FIELDS.TICKET_ESCALATED.alias}: text
            }
            ... on TicketEventData {
              kind
              actorId
              actorName
              actorType
              targetStatusKind
              ${ALIASED_FIELDS.TICKET_EVENT.alias}: reason
            }
            ... on ContextCompactionEndData {
              summary
            }
            ... on ErrorData {
              error
              details
            }${emailPart}${ticketFilesPart}
          }
        }
      }
      pageInfo {
        hasNextPage
        hasPreviousPage
        startCursor
        endCursor
      }
    }
  }
`;

/** One page of a dialog's messages, newest first. */
export function mingoMessagesQuery({
  email = false,
  attachments = false,
  appliedRules = false,
  appliedSessionNotes = false,
  approvalRuleScopes = false,
  playbookCommand = false,
  askListedOnly = false,
}: MingoMessagesQueryOptions = {}): string {
  const ruleSelection = appliedRules ? MINGO_APPLIED_RULES_SELECTION : '';
  const sessionNoteSelection = appliedSessionNotes ? MINGO_APPLIED_SESSION_NOTES_SELECTION : '';
  return messagesQuery(
    email ? EMAIL_OWNER_SELECTION : '',
    email ? EMAIL_PART_SELECTION : '',
    attachments ? MINGO_MESSAGE_ATTACHMENTS_SELECTION : '',
    attachments ? TICKET_FILES_PART_SELECTION : '',
    `${ruleSelection}${sessionNoteSelection}`,
    approvalRuleScopes ? '\n                allowedApprovalRuleScopes' : '',
    approvalRuleScopes ? '\n              ruleScope' : '',
    playbookCommand ? '\n              playbookCommand' : '',
    askListedOnly ? '\n              listedOnly' : '',
  );
}

/** One page of a dialog's messages, newest first: what every chat without email reads. */
export const MINGO_MESSAGES_QUERY = mingoMessagesQuery();

/** The chat a message belongs to: an end user's (the Fae client, a ticket's client side) or the operator's Mingo. */
export type MingoChatType = 'CLIENT_CHAT' | 'ADMIN_AI_CHAT';

export interface MingoMessagesVariables {
  dialogId: string;
  /** Only the messages of one chat of the dialog; omitted, every chat's. */
  chatType?: MingoChatType | null;
  cursor?: string | null;
  limit: number;
}

/** A message node as the query answers it, before its aliases are read back. */
export interface MingoMessageNode extends Omit<HistoricalMessage, 'parts'> {
  dialogMode?: string;
  parts?: Array<Record<string, unknown>>;
}

export interface MingoMessagesConnection {
  edges: Array<{ cursor: string; node: MingoMessageNode }>;
  pageInfo: {
    hasNextPage: boolean;
    hasPreviousPage: boolean;
    startCursor: string | null;
    endCursor: string | null;
  };
}

/** The variables of one page: newest first, by creation time. */
export function mingoMessagesVariables({ dialogId, chatType, cursor, limit }: MingoMessagesVariables) {
  return {
    dialogId,
    chatType: chatType ?? null,
    cursor: cursor ?? null,
    limit,
    sortField: 'createdAt',
    sortDirection: 'DESC' as const,
  };
}

/** One persisted part with its aliased field back under the name the decoder reads. */
function partOf(part: Record<string, unknown>): Record<string, unknown> {
  const mapping = ALIASED_FIELDS[String(part.type)];
  if (!mapping || !(mapping.alias in part)) return part;
  const { [mapping.alias]: value, ...rest } = part;
  return typeof value === 'string' && value ? { ...rest, [mapping.field]: value } : rest;
}

/** A node as the history reader takes it. */
export function historicalMessageOfNode(node: MingoMessageNode): HistoricalMessage & { dialogMode?: string } {
  return { ...node, parts: (node.parts ?? []).map(partOf) as unknown as HistoricalMessage['parts'] };
}

/** One page, oldest first (the order a thread reads in), and the cursor of the page before it. */
export function mingoMessagesPage(connection: MingoMessagesConnection): {
  messages: Array<HistoricalMessage & { dialogMode?: string }>;
  nextCursor: string | null;
} {
  const messages = connection.edges.map(edge => historicalMessageOfNode(edge.node)).reverse();
  return { messages, nextCursor: connection.pageInfo.hasNextPage ? connection.pageInfo.endCursor : null };
}

// =============================================================================
// Dialogs: the list, the open dialog's record, and what a person does to one
// =============================================================================

/** The owner a dialog row and record name: an admin (with their face), or the machine of an end user's chat. */
const DIALOG_OWNER_SELECTION = `
    owner {
      type
      ... on AdminDialogOwner {
        userId
        user {
          id
          firstName
          lastName
          image {
            imageUrl
            hash
          }
        }
      }
      ... on ClientDialogOwner {
        machineId
        machine {
          id
          machineId
          hostname
        }
      }
    }`;

/**
 * One page of the dialog list. `pendingApproval` and `unread` (each row's `unreadMessageCount`: the replies its viewer
 * has not read) ride along when the list draws each row's status (the chat's own list); the other lists (the archive,
 * an incident's chats) need neither and do not ask for them.
 */
export function mingoDialogsQuery({
  pendingApproval,
  unread = false,
}: {
  pendingApproval: boolean;
  unread?: boolean;
}): string {
  return `
  query GetDialogs($filter: DialogFilterInput, $first: Int, $after: String, $search: String, $sort: SortInput) {
    dialogs(filter: $filter, first: $first, after: $after, search: $search, sort: $sort) {
      edges {
        cursor
        node {
          id
          dialogId
          title
          status
          streamState${pendingApproval ? '\n          pendingApproval {\n            id\n            approvalType\n          }' : ''}${unread ? '\n          unreadMessageCount' : ''}
          createdAt
          statusUpdatedAt
          lastActivityAt${DIALOG_OWNER_SELECTION}
        }
      }
      pageInfo {
        hasNextPage
        hasPreviousPage
        startCursor
        endCursor
      }
    }
  }
`;
}

export interface MingoDialogQueryOptions {
  /** The files the dialog holds (`attachmentCount`). Only for a backend with chat attachments. */
  attachments?: boolean;
}

/**
 * The open dialog's own record: what the list may not hold (an archived dialog, one reached by link). Its
 * `unreadMessageCount` is the viewer's unread replies as of this read: a host that shows them reads the record again
 * when a reply ended out of sight. `attachmentCount`, on request: the files sent in the whole dialog, however little of
 * its history is loaded.
 */
export function mingoDialogQuery({ attachments = false }: MingoDialogQueryOptions = {}): string {
  return `
  query GetDialog($id: ID!) {
    dialog(id: $id) {
      id
      dialogId
      title
      status
      streamState
      unreadMessageCount${attachments ? '\n      attachmentCount' : ''}${DIALOG_OWNER_SELECTION}
      createdAt
      statusUpdatedAt
      lastActivityAt
      resolvedAt
      aiResolutionSuggestedAt
      ticketId
      rating {
        id
        dialogId
        createdAt
      }
      tokenUsage {
        chatType
        inputTokensSize
        outputTokensSize
        totalTokensSize
        contextSize
      }
    }
  }
`;
}

/** The open dialog's record, as every chat without chat attachments reads it. */
export const MINGO_DIALOG_QUERY = mingoDialogQuery();

/**
 * The open dialog's token usage split (the cache read and written, the input read fresh) and its compaction ratio. Its
 * own query, not fields of `MINGO_DIALOG_QUERY`: a backend that does not have them yet refuses the whole document, and
 * the dialog itself must still open. A host reads it beside the record and drops it when the backend refuses it.
 */
export const MINGO_DIALOG_TOKEN_USAGE_SPLIT_QUERY = `
  query GetDialogTokenUsageSplit($id: ID!) {
    dialog(id: $id) {
      id
      tokenUsage {
        chatType
        uncachedInputTokensSize
        cacheReadTokensSize
        cacheWriteTokensSize
        compactionThreshold
      }
    }
  }
`;

// ─── The chat's commands ─────────────────────────────────────────────────────
// What every OpenFrame chat sends to the ai-agent's `/chat/graphql` (OpenFrame's Mingo and tickets, the Fae client). A
// refused command answers HTTP 200 with `userErrors`, whose `code` is the one the REST endpoints these replace answered.

/** Create a dialog: `dialog.dialogId` is the raw id NATS subjects (`chat.<dialogId>.*`) are keyed by. */
export const MINGO_CREATE_DIALOG_MUTATION = `
  mutation CreateDialog($input: CreateDialogInput!) {
    createDialog(input: $input) {
      dialog { dialogId }
      userErrors { field message code }
    }
  }
`;

/** Send a message into a dialog: the answer arrives on the dialog's live tail. */
export const MINGO_SEND_MESSAGE_MUTATION = `
  mutation SendMessage($input: SendMessageInput!) {
    sendMessage(input: $input) {
      userErrors { field message code }
    }
  }
`;

/**
 * `sendMessage` for a message with files: a refusal names the file it is about (`userErrors.attachmentId`). A backend
 * without the field refuses the whole mutation, so a message without files keeps {@link MINGO_SEND_MESSAGE_MUTATION}.
 * How many of the files a client chat's ticket took is the thread's own row (`TICKET_FILES_ADDED`), live and in the
 * history, not this answer.
 */
export const MINGO_SEND_MESSAGE_WITH_FILES_MUTATION = `
  mutation SendMessageWithFiles($input: SendMessageInput!) {
    sendMessage(input: $input) {
      userErrors { field message code attachmentId }
    }
  }
`;

/** Stop the running answer. Without one: `ILLEGAL_STATE`. */
export const MINGO_STOP_DIALOG_GENERATION_MUTATION = `
  mutation StopDialogGeneration($input: StopDialogGenerationInput!) {
    stopDialogGeneration(input: $input) {
      userErrors { field message code }
    }
  }
`;

/** Approve or reject a pending tool approval, by its raw request id. */
export const MINGO_RESOLVE_APPROVAL_REQUEST_MUTATION = `
  mutation ResolveApprovalRequest($input: ResolveApprovalRequestInput!) {
    resolveApprovalRequest(input: $input) {
      userErrors { field message code }
    }
  }
`;

/** Switch a dialog between the AI answering and a person answering (admin tokens only). */
export const MINGO_UPDATE_DIALOG_MODE_MUTATION = `
  mutation UpdateDialogMode($input: UpdateDialogModeInput!) {
    updateDialogMode(input: $input) {
      userErrors { field message code }
    }
  }
`;

/** Who the ai-agent answers for, and the chat a message goes into. */
export type MingoAgentType = 'ADMIN' | 'CLIENT';
export type MingoDialogMode = 'AI' | 'DIRECT';

/** An entity a message carries as context: a device, a ticket, an incident. */
export interface MingoContextItemInput {
  type: string;
  id: string;
}

export interface MingoCreateDialogInput {
  agentType?: MingoAgentType;
  ticketId?: string;
  insightId?: string;
  mode?: MingoDialogMode;
  /** ADMIN dialogs in AI mode only: Mingo opens the dialog with a canned greeting for this intent. */
  intent?: string;
}

export interface MingoSendMessageInput {
  dialogId: string;
  content: string;
  chatType: MingoChatType;
  contextItems?: MingoContextItemInput[];
  currentView?: MingoContextItemInput;
  recentViews?: MingoContextItemInput[];
  /** The list page open when the message was sent, so "these" means the rows matching its filters. */
  currentList?: object;
  /** The page open when the message was sent: its kind and the name the user sees. */
  currentPage?: object;
  /**
   * The ready chat files the message carries, by their server ids (at most 10). With files `content` may be empty.
   * Only for a backend with chat attachments: leave it out otherwise, so a send without files is the same request.
   */
  attachmentIds?: string[];
  /** The playbook this message starts. Only for a backend that knows playbooks: an older one refuses the message. */
  playbook?: MingoPlaybookInput;
}

export interface MingoPlaybookInput {
  /** Its address: `/name`, or `/name <record>`. */
  ref: string;
  /** The form card's answers, by input name. */
  inputs?: { name: string; value: string }[];
}

export interface MingoStopDialogGenerationInput {
  id: string;
  chatType: MingoChatType;
}

export interface MingoResolveApprovalRequestInput {
  id: string;
  approve: boolean;
  /** The calls' own inputs (which facts to forget, a rule's wording). Only for a backend with Mingo Memory. */
  toolCallInputs?: ChatApprovalToolCallInput[];
  /** Approve the same call from now on: for this chat, or always. Only for a backend with Mingo Memory. */
  ruleScope?: ChatApprovalRuleScope;
  /** The name the technician typed, on an approval that asks for one (`confirmationNames`: a wipe). Ignored on a rejection. */
  confirmation?: string;
}

export interface MingoUpdateDialogModeInput {
  id: string;
  mode: MingoDialogMode;
}

export const MINGO_RENAME_DIALOG_MUTATION = `
  mutation RenameDialog($input: RenameDialogInput!) {
    renameDialog(input: $input) {
      dialog { id title }
      userErrors { field message }
    }
  }
`;

export const MINGO_ARCHIVE_DIALOG_MUTATION = `
  mutation ArchiveDialog($input: DialogIdInput!) {
    archiveDialog(input: $input) {
      dialog { id status }
      userErrors { field message }
    }
  }
`;

export const MINGO_UNARCHIVE_DIALOG_MUTATION = `
  mutation UnarchiveDialog($input: DialogIdInput!) {
    unarchiveDialog(input: $input) {
      dialog { id status }
      userErrors { field message }
    }
  }
`;

export const MINGO_COMPACT_DIALOG_MUTATION = `
  mutation CompactDialog($input: DialogIdInput!) {
    compactDialog(input: $input) {
      userErrors { field message code }
    }
  }
`;

/** A person's face as the API answers it: the stored image and its cache hash. */
export interface MingoImage {
  imageUrl?: string | null;
  hash?: string | null;
}

/** A dialog row or record as the queries answer it. */
export interface MingoDialogNode {
  /** The Relay global id. */
  id: string;
  /** The raw id: what the NATS subject, the list rows and every chat key on. */
  dialogId: string;
  title?: string | null;
  status?: string | null;
  streamState?: string | null;
  pendingApproval?: { id: string; approvalType?: string | null } | null;
  /**
   * Replies the viewer has not read. For a Mingo chat the backend counts them for its owner only (0 for everyone
   * else). Absent when the document did not select it.
   */
  unreadMessageCount?: number | null;
  /** The files sent in the whole dialog. Absent when the document did not select it ({@link mingoDialogQuery}). */
  attachmentCount?: number | null;
  createdAt: string;
  statusUpdatedAt?: string | null;
  lastActivityAt?: string | null;
  resolvedAt?: string | null;
  aiResolutionSuggestedAt?: string | null;
  ticketId?: string | null;
  owner?: {
    type?: string;
    userId?: string;
    user?: { id?: string; firstName?: string | null; lastName?: string | null; image?: MingoImage | null } | null;
    machineId?: string;
    machine?: { id?: string; machineId?: string; hostname?: string | null } | null;
  } | null;
  rating?: { id: string; dialogId: string; createdAt: string } | null;
  tokenUsage?: Array<{
    chatType?: string | null;
    inputTokensSize?: number | null;
    outputTokensSize?: number | null;
    totalTokensSize?: number | null;
    contextSize?: number | null;
    uncachedInputTokensSize?: number | null;
    cacheReadTokensSize?: number | null;
    cacheWriteTokensSize?: number | null;
    compactionThreshold?: number | null;
  }> | null;
}

export interface MingoDialogsConnection {
  edges: Array<{ cursor: string; node: MingoDialogNode }>;
  pageInfo: MingoMessagesConnection['pageInfo'];
}

/** One refusal of a mutation. `attachmentId`: the chat file it is about, where the mutation selects it. */
export interface MingoUserErrorEntry {
  field?: string[] | null;
  message: string;
  code?: string | null;
  attachmentId?: string | null;
}

/** A mutation's own refusals. */
export interface MingoUserErrors {
  userErrors?: MingoUserErrorEntry[] | null;
}

/** A mutation's user errors: at least one, the first the one a refusal is read by. */
export type MingoUserErrorList = readonly [MingoUserErrorEntry, ...MingoUserErrorEntry[]];

/**
 * A mutation's refusal, thrown with its first user error's message, plus that error's machine-readable code and file
 * when the server gave them. `errors`: every user error (a send can refuse several files at once).
 */
export class MingoUserError extends Error {
  readonly code?: string;
  readonly attachmentId?: string;
  readonly errors: MingoUserErrorList;

  constructor(errors: MingoUserErrorList) {
    super(errors[0].message);
    const [{ code, attachmentId }] = errors;
    this.name = 'MingoUserError';
    if (code) this.code = code;
    if (attachmentId) this.attachmentId = attachmentId;
    this.errors = errors;
  }
}

/** A mutation that refused says why: its user errors, as a {@link MingoUserError}. */
export function throwOnUserErrors(payload: MingoUserErrors | null | undefined): void {
  const [first, ...rest] = payload?.userErrors ?? [];
  if (first) throw new MingoUserError([first, ...rest]);
}

/**
 * The codes of the checks `sendMessage` runs on a message's files before it stores the message. A refusal with another
 * code can come after the message was stored (the answer that failed to start), so it does not say the message is gone.
 */
const SEND_ADMISSION_CODES: ReadonlySet<string> = new Set([
  'CONTEXT_LIMIT',
  'CHAT_LIMIT',
  'MESSAGE_LIMIT',
  'NOT_READY',
  'NOT_FOUND',
  'INVALID_ATTACHMENT',
  'TYPE_NOT_ALLOWED',
  'TOO_LARGE',
  'UNREADABLE',
  'TEXT_TOO_LONG',
  'UPLOAD_FAILED',
]);

/**
 * The server refused the message before storing it: every refusal is one of its checks of the message's files. The
 * message does not exist, so a chat draws no row for it (`UseChatEngineConfig.sendRefused`).
 */
export function isOpenFrameSendRefusal(error: unknown): boolean {
  return error instanceof MingoUserError && error.errors.every(({ code }) => !!code && SEND_ADMISSION_CODES.has(code));
}

/**
 * The files of the failed send (`sent`, by server id) its refusals name (`userErrors.attachmentId`), each under the
 * code its tile shows (a code the tile does not name, `INVALID_ATTACHMENT` and `NOT_READY` among them, reads as
 * `UPLOAD_FAILED`), for the tray to put them back refused (`useOpenFrameAttachmentUploads().restore`). Left out: a
 * refusal naming a file this send did not carry, which no tile could show, and `UPLOAD_FAILED`, the server's passing
 * failure to read a file it holds, which comes back ready so the next send tries it again. Empty for any other failure;
 * a host that finds it empty for a send refusal (`isOpenFrameSendRefusal`) says the server's reason under the tray.
 */
export function openFrameSendRefusalsOf(
  error: unknown,
  sent: readonly Pick<OpenFrameMessageAttachment, 'id'>[],
): ReadonlyMap<string, OpenFrameAttachmentErrorCode> {
  if (!(error instanceof MingoUserError)) return new Map();
  const ids = new Set(sent.map(({ id }) => id));
  return new Map(
    error.errors.flatMap(({ attachmentId, code }) =>
      attachmentId && ids.has(attachmentId) && code !== 'UPLOAD_FAILED'
        ? [[attachmentId, isOpenFrameAttachmentErrorCode(code) ? code : 'UPLOAD_FAILED'] as const]
        : [],
    ),
  );
}
