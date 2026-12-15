'use client';

import { createContext, useContext, type ReactNode } from 'react';
import type { ChatAppliedRule, ChatApprovalInputValues } from '../../chat-protocol/chat-message';
import type { ChatApprovalRuleScope, PendingToolCallData } from './types/message.types';

/** What one call's editor in an approval card reports: whether Approve may go, and the input it sends for the call. */
export interface ApprovalInputState {
  /** `false` holds Approve (nothing picked yet, a field empty). */
  ready: boolean;
  /** Sent as the call's `toolCallInputs` entry. `undefined`: nothing for this call, the backend keeps what it proposed. */
  input?: ChatApprovalInputValues;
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
  /** The words of a standing approval in the card's Approve menu; the card's own when absent. */
  approvalRuleScopeLabel?: (scope: ChatApprovalRuleScope, call: PendingToolCallData) => string;
  /** The saved rules an answer followed (`data-applied-rules`). */
  appliedRules?: {
    /** The rules of a live answer, whose stream names its message only. Without it a live answer draws nothing. */
    load?: (messageId: string) => Promise<ChatAppliedRule[]>;
    /**
     * A rule's layer as the host names it ("Workspace", "Northwind"); the backend's kind when absent. A node, so the host
     * can draw a customer's name it has to look up.
     */
    scopeLabel?: (rule: ChatAppliedRule) => ReactNode;
    /** Open the rule where it is kept (a memory page). Without it a rule is text. */
    onOpen?: (rule: ChatAppliedRule) => void;
  };
}

const ChatHostExtensionsContext = createContext<ChatHostExtensions>({});

/** Gives the chat below the host's extensions. Context crosses portals, so it wraps the chat wherever its thread draws. */
export const ChatHostExtensionsProvider = ChatHostExtensionsContext.Provider;

export function useChatHostExtensions(): ChatHostExtensions {
  return useContext(ChatHostExtensionsContext);
}
