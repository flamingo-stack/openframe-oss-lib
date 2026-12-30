'use client';

import { createContext, useContext, type ReactNode } from 'react';
import type { ChatAppliedRule, ChatAppliedSessionNote } from '../../chat-protocol/applied-rules';
import type { ChatApprovalInputValues } from '../../chat-protocol/chat-message';
import type { ChatRef } from './chat-ref.types';
import type { ChatApprovalRuleScope, PendingToolCallData } from './types/message.types';

/** What one call's editor in an approval card reports: whether Approve may go, and the input it sends for the call. */
export interface ApprovalInputState {
  /** `false` holds Approve (nothing picked yet, a field empty). */
  ready: boolean;
  /** Sent as the call's `toolCallInputs` entry. `undefined`: nothing for this call, the backend keeps what it proposed. */
  input?: ChatApprovalInputValues;
}

/** One tool call as the host reads it: a row of an approval card, or a run of its own. */
export interface ChatToolCallView {
  toolName: string;
  /** The call's arguments as the model sent them. */
  arguments?: Record<string, unknown>;
  /** The run's output, as text (JSON for most tools). Only once it ended. */
  result?: string;
  /** `false`: the run failed, and `result` is its error. */
  success?: boolean;
}

export interface ApprovalInputEditorProps {
  approvalRequestId: string;
  call: PendingToolCallData;
  /** The answer is on its way, or the card cannot be answered: the editor is read-only. */
  disabled: boolean;
  onChange: (state: ApprovalInputState) => void;
}

/**
 * What the host adds to the chat it embeds, for things only it knows about. Every field is optional: without the
 * provider the chat is what it was.
 */
export interface ChatHostExtensions {
  /**
   * An editor inside an approval card for the calls the host knows (which saved facts to forget, a rule's wording before
   * it is kept). The card draws it under its rows while the approval waits, holds Approve until it is ready, and sends
   * its input with Approve.
   */
  approvalInput?: {
    /** Does the host draw an editor for this call? Asked on every render, so it must be cheap. */
    handles: (call: PendingToolCallData) => boolean;
    render: (props: ApprovalInputEditorProps) => ReactNode;
  };
  /**
   * What the host shows of a call it knows, in place of its raw arguments and result (ids and machine fields a person
   * cannot read): the opened row of an approval card, and a tool run's row.
   */
  toolCall?: {
    /** Does the host describe this tool? Asked on every render, so it must be cheap. */
    handles: (toolName: string) => boolean;
    /** The row's one line, in place of the tool's title; the title when it returns nothing. */
    summary?: (call: ChatToolCallView) => string | undefined;
    /** The opened row's body. Nothing: the row does not open. */
    details?: (call: ChatToolCallView) => ReactNode;
  };
  /**
   * A card for a record type only the host knows (an audit event), where an answer's `data-record-cards` part names
   * one. The chat draws the lib's own card for the types it has and none for the rest; a type this answers for gets
   * the host's card instead, drawn where the part sits. The card loads its record and opens its page itself.
   */
  recordCard?: {
    /** Does the host draw a card for this record type? Asked on every render, so it must be cheap. */
    handles: (type: string) => boolean;
    /**
     * The card. `ref.title` is the name the answer gave the record, empty when it gave none. Keep the function the same
     * across renders (a module constant, or memoized): the chat keeps a card only while its render function is the same,
     * so a new one on every render rebuilds the card, and re-fetches its record, on every streamed token.
     */
    render: (ref: ChatRef) => ReactNode;
  };
  /** The words of a standing approval in the card's Approve menu; the card's own when absent. */
  approvalRuleScopeLabel?: (scope: ChatApprovalRuleScope, call: PendingToolCallData) => string;
  /** The memory an answer used (`data-applied-rules`). */
  appliedRules?: {
    /** The rules of a live answer, whose stream names its message only. */
    load?: (messageId: string) => Promise<ChatAppliedRule[]>;
    /**
     * A rule's layer as the host names it ("Workspace", "Northwind"); the backend's kind when absent. A node, so the host
     * can draw a customer's name it has to look up.
     */
    scopeLabel?: (rule: ChatAppliedRule) => ReactNode;
    /** Open the rule where it is kept (a memory page). Without it a rule is text. */
    onOpen?: (rule: ChatAppliedRule) => void;
    renderRuleActions?: (rule: ChatAppliedRule) => ReactNode;
    renderSessionNoteActions?: (note: ChatAppliedSessionNote) => ReactNode;
  };
}

const ChatHostExtensionsContext = createContext<ChatHostExtensions>({});

/** Gives the chat below the host's extensions. Context crosses portals, so it wraps the chat wherever its thread draws. */
export const ChatHostExtensionsProvider = ChatHostExtensionsContext.Provider;

export function useChatHostExtensions(): ChatHostExtensions {
  return useContext(ChatHostExtensionsContext);
}
