'use client';

/**
 * useUnifiedChat: the chat a panel shows. The engine a host runs for its session (`ChatEngineProvider`: OpenFrame's
 * agent), else the hub's own chat (`useSseChatAdapter`), which this hook then runs. Both are the one chat engine, so the
 * panel never asks which it has; it reads `dialogCapabilities` for what the conversation list can do.
 */

import { useCallback, useEffect, useMemo, useRef } from 'react';
import { useChatEngineContext } from '../engine/chat-engine-context';
import type { UnifiedChatState } from '../types/unified-chat-state.types';
import { useSseChatAdapter, type UseSseChatAdapterOptions } from './use-sse-chat-adapter';

/** `hubOptions`: the hub chat's, unused under a host's engine. */
export function useUnifiedChat(hubOptions?: UseSseChatAdapterOptions): UnifiedChatState {
  const hostEngine = useChatEngineContext();
  // Always called (the rules of hooks); under a host's engine it stays idle.
  const hubChat = useSseChatAdapter(hubOptions, { active: hostEngine === null });
  const activeState = hostEngine ?? hubChat;
  const { dialogCapabilities } = activeState;

  // Live ref to the active state. The engines hand back a NEW state object on EVERY streaming chunk
  // (`messages`/`streamingPhase`/`tokenUsage` change), so binding the forwards
  // below to `[activeState]` would recreate them each chunk. That churn
  // cascades into consumers' memo deps — most visibly `renderEntityCard` in
  // `embeddable-chat`, whose new identity defeats `ChatMessageEnhanced`'s memo
  // and re-renders (re-mounts inline cards on) every message each chunk.
  // Reading through the ref keeps the forwards referentially STABLE while
  // still calling the latest active state. Republished in an unconditional
  // effect rather than in the render body: every reader below is a forwarded
  // command invoked from a user gesture, which can only run after a commit, so
  // a render attempt React discards must not be able to point the forwards at
  // an adapter state that was never committed.
  const activeStateRef = useRef(activeState);
  useEffect(() => {
    activeStateRef.current = activeState;
  });

  // Re-wrap so the returned identity is stable for the active state.
  // Consumers shouldn't see the inactive adapter's state at all.
  const stopMessage = useCallback(() => activeStateRef.current.stopMessage(), []);
  const clearMessages = useCallback(() => activeStateRef.current.clearMessages(), []);
  const sendMessage = useCallback(
    (text: string, opts?: Parameters<UnifiedChatState['sendMessage']>[1]) =>
      activeStateRef.current.sendMessage(text, opts),
    [],
  );
  const discussRef = useCallback(
    (ref: Parameters<UnifiedChatState['discussRef']>[0]) => activeStateRef.current.discussRef(ref),
    [],
  );
  // `displayRef` is OPTIONAL on the state and consumers gate the "Display"
  // affordance on its presence, so the forward has to be able to be absent
  // too: an always-truthy wrapper around a missing method advertises a
  // display path that isn't there and throws when the menu row is clicked.
  // Only the flag flips identity — the wrapper itself stays stable.
  const displayRefForward = useCallback(
    (ref: Parameters<NonNullable<UnifiedChatState['displayRef']>>[0]) => activeStateRef.current.displayRef?.(ref),
    [],
  );
  const displayRef = activeState.displayRef ? displayRefForward : undefined;

  // Dialog-management forwards — one thin wrapper per action so the
  // returned identity stays stable as long as the active adapter's
  // identity does. We don't recreate per-call to avoid spurious child
  // re-renders downstream.
  const selectDialog = useCallback((id: string | null) => activeStateRef.current.selectDialog(id), []);
  const startNewDialog = useCallback<UnifiedChatState['startNewDialog']>(
    start => activeStateRef.current.startNewDialog(start),
    [],
  );
  const deleteDialog = useCallback((id: string) => activeStateRef.current.deleteDialog(id), []);
  const renameDialog = useCallback((id: string, title: string) => activeStateRef.current.renameDialog(id, title), []);
  const archiveDialog = useCallback((id: string) => activeStateRef.current.archiveDialog(id), []);
  const loadMoreDialogs = useCallback(() => activeStateRef.current.loadMoreDialogs(), []);
  const setDialogScope = useCallback((scope: 'my' | 'all') => activeStateRef.current.setDialogScope?.(scope), []);
  const reloadDialogs = useCallback(() => activeStateRef.current.reloadDialogs(), []);
  const loadMoreMessages = useCallback(() => activeStateRef.current.loadMoreMessages(), []);

  return useMemo<UnifiedChatState>(
    () => ({
      messages: activeState.messages,
      actions: activeState.actions,
      displayApprovalTypes: activeState.displayApprovalTypes,
      isLoading: activeState.isLoading,
      streamingPhase: activeState.streamingPhase,
      writingMessageId: activeState.writingMessageId,
      sendMessage,
      stopMessage,
      clearMessages,
      discussRef,
      displayRef,
      currentProvider: activeState.currentProvider,
      currentModelLabel: activeState.currentModelLabel,
      currentContextWindowMaxTokens: activeState.currentContextWindowMaxTokens,
      currentInputTokens: activeState.currentInputTokens,
      currentOutputTokens: activeState.currentOutputTokens,
      currentContextTokens: activeState.currentContextTokens,
      currentCacheHitRatePct: activeState.currentCacheHitRatePct,
      currentUsageBreakdown: activeState.currentUsageBreakdown,
      // Dialog management (forwarded from active adapter)
      dialogs: activeState.dialogs,
      activeDialogId: activeState.activeDialogId,
      activeDialog: activeState.activeDialog,
      selectDialog,
      startNewDialog,
      deleteDialog,
      renameDialog,
      archiveDialog,
      isDialogsLoading: activeState.isDialogsLoading,
      isCreatingDialog: activeState.isCreatingDialog,
      isFirstTurnPending: activeState.isFirstTurnPending,
      dialogsError: activeState.dialogsError,
      reloadDialogs,
      isMessagesLoading: activeState.isMessagesLoading,
      hasMoreDialogs: activeState.hasMoreDialogs,
      loadMoreDialogs,
      // Scope only surfaces when the active adapter exposes it — the forward
      // is unconditionally stable, gating happens on `dialogScope` itself.
      dialogScope: activeState.dialogScope,
      setDialogScope,
      hasMoreMessages: activeState.hasMoreMessages,
      loadMoreMessages,
      // THE conversation-list signal — resolved once, above.
      dialogCapabilities,
      // Token usage + connection
      dialogTokenUsage: activeState.dialogTokenUsage,
      // The composer counter's Usage panel, when the host builds one (Mingo).
      usagePanel: activeState.usagePanel,
      connectionState: activeState.connectionState,
    }),
    [
      activeState,
      dialogCapabilities,
      sendMessage,
      stopMessage,
      clearMessages,
      discussRef,
      displayRef,
      selectDialog,
      startNewDialog,
      deleteDialog,
      renameDialog,
      archiveDialog,
      loadMoreDialogs,
      setDialogScope,
      reloadDialogs,
      loadMoreMessages,
    ],
  );
}
