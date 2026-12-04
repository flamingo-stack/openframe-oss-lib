/**
 * Core chat types and enums
 */

// ========== Chat Type Definitions ==========

export const CHAT_TYPE = {
  CLIENT: 'CLIENT_CHAT',
  ADMIN: 'ADMIN_AI_CHAT',
} as const;

export type ChatType = (typeof CHAT_TYPE)[keyof typeof CHAT_TYPE];

// ========== Owner Type Definitions ==========

export const OWNER_TYPE = {
  CLIENT: 'CLIENT',
  ADMIN: 'ADMIN',
  ASSISTANT: 'ASSISTANT',
  /** The sender of an inbound email (email-to-ticket): a person, by their address. */
  EMAIL: 'EMAIL',
  /** A notice of the system (`SystemOwner`): a ticket's event, the files a ticket took. */
  SYSTEM: 'SYSTEM',
} as const;

export type OwnerType = (typeof OWNER_TYPE)[keyof typeof OWNER_TYPE];

// ========== Role Definitions ==========

export const MESSAGE_ROLE = {
  USER: 'user',
  ASSISTANT: 'assistant',
  SYSTEM: 'system',
} as const;

export type MessageRole = (typeof MESSAGE_ROLE)[keyof typeof MESSAGE_ROLE];

// ========== Assistant Type Definitions ==========

export const ASSISTANT_TYPE = {
  FAE: 'fae',
  MINGO: 'mingo',
} as const;

export type AssistantType = (typeof ASSISTANT_TYPE)[keyof typeof ASSISTANT_TYPE];

// ========== Author Type Definitions ==========

export const AUTHOR_TYPE = {
  USER: 'user',
  ADMIN: 'admin',
  FAE: 'fae',
  MINGO: 'mingo',
  SYSTEM: 'system',
} as const;

export type AuthorType = (typeof AUTHOR_TYPE)[keyof typeof AUTHOR_TYPE];

// ========== Approval Status Definitions ==========

export const APPROVAL_STATUS = {
  PENDING: 'pending',
  APPROVED: 'approved',
  REJECTED: 'rejected',
  CANCELLED: 'cancelled',
} as const;

export type ChatApprovalStatus = (typeof APPROVAL_STATUS)[keyof typeof APPROVAL_STATUS];

/**
 * Where an approval's tool part stands: the answer it got, `approving`, approved here and the server has said nothing yet,
 * `failed`, approved and then refused or failed (an expired proposal, a tool that errored), so that nothing can read as
 * approved, or `unknown`, approved and then cut off before anything said how it ended. Each is a fact about a part and
 * nobody answers it, so no status map holds it.
 */
export type ChatApprovalPartStatus = ChatApprovalStatus | 'approving' | 'failed' | 'unknown';

// ========== Approval Block Variant Definitions ==========

/**
 * Who is LOOKING at an approval block — not which assistant produced it.
 * `admin` (default) shows the full block: command/script preview, expandable
 * args/result, tool icon. `client` (end-user Fae desktop app) shows only the
 * BE-generated title plus Approve/Reject or the resolved-status pill — raw
 * commands and scripts must never reach the end client. Admin surfaces that
 * render a Fae dialog (tickets dialog client tab) keep the admin variant.
 */
export const APPROVAL_BLOCK_VARIANT = {
  ADMIN: 'admin',
  CLIENT: 'client',
} as const;

export type ApprovalBlockVariant = (typeof APPROVAL_BLOCK_VARIANT)[keyof typeof APPROVAL_BLOCK_VARIANT];

/**
 * Visual generation of a chat thread. `v2` is the fae chat v2 design: author
 * names without the trailing colon, a 24px assistant avatar, 16px between
 * messages, and in-thread info/error blocks on the page surface. `classic`
 * (default) is everything that predates it. The Fae client opts in first;
 * Mingo and the admin views stay classic until their own redesign lands, then
 * `classic` goes away.
 */
export const CHAT_APPEARANCE = {
  CLASSIC: 'classic',
  V2: 'v2',
} as const;

export type ChatAppearance = (typeof CHAT_APPEARANCE)[keyof typeof CHAT_APPEARANCE];

// ========== Connection Status Definitions ==========

export const CONNECTION_STATUS = {
  CONNECTING: 'connecting',
  CONNECTED: 'connected',
  DISCONNECTED: 'disconnected',
  RECONNECTING: 'reconnecting',
  CLOSED: 'closed',
  ERROR: 'error',
} as const;

export type ConnectionStatus = (typeof CONNECTION_STATUS)[keyof typeof CONNECTION_STATUS];

// ========== Message Owner Interface ==========

export interface MessageOwner {
  type: OwnerType;
  machineId?: string;
  userId?: string;
  /** An assistant row's model id, its label and its provider. */
  model?: string;
  modelName?: string;
  providerName?: string;
  /** An email sender's address and the name their email gave. */
  address?: string;
  name?: string | null;
  user?: {
    id: string;
    firstName?: string;
    lastName?: string;
    /** Optional author avatar. Host queries it on the message owner (e.g.
     *  GraphQL `User.image`); `imageUrl` may be relative — the host is
     *  responsible for resolving it to an absolute/proxied URL. */
    image?: { imageUrl?: string | null } | null;
  };
}

// ========== Quick-action chip shape ==========

export interface QuickAction {
  id: string;
  text: string;
}
