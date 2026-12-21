/**
 * GOLDEN CONTRACT TEST — how `useUnifiedChat` resolves THE conversation-list
 * signal, `dialogCapabilities`.
 *
 * `EmbeddableChat` gates its entire history surface (rail, stacked list,
 * archive page, rename/archive menus, header search) on the presence of this
 * ONE object, and never on a transport name. This file pins the resolution
 * rule so that gate can never silently change meaning:
 *
 *   - the hub's own chat reports whatever its engine reports: `undefined` without
 *     `chatConversationsUrl`, so a plain panel stays one thread;
 *   - an engine a host provides (`ChatEngineProvider`) IS the panel's chat: its
 *     capabilities are the panel's, and nothing is laid over them (what a host
 *     adds, the link to copy or Compact, is the engine's own configuration).
 */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { describe, it, expect, vi } from 'vitest';
import { ChatRuntimeContext, type ChatRuntime } from '../../../../contexts/chat-runtime-context';
import { ChatEngineProvider } from '../../engine/chat-engine-context';
import type { ChatDialogCapabilities, UnifiedChatState } from '../../types/unified-chat-state.types';
import { useUnifiedChat } from '../use-unified-chat';

const endpoints: ChatRuntime['endpoints'] = {
  chatStreamUrl: '/api/docs/chat',
  commandsUrl: '/api/docs/commands',
  buildListUrl: () => null,
  attachmentUploadUrl: '/api/storage/generate-upload-url',
  attachmentViewUrlPrefix: '/api/storage/view/chat-attachments/',
  identityUrl: '/api/chat/identity',
};

function wrapperFor(runtime: ChatRuntime, engine?: UnifiedChatState) {
  return function wrapper({ children }: { children: ReactNode }) {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const inner = engine ? createElement(ChatEngineProvider, { engine }, children) : children;
    return createElement(
      QueryClientProvider,
      { client: queryClient },
      createElement(ChatRuntimeContext.Provider, { value: runtime }, inner),
    );
  };
}

const plainRuntime: ChatRuntime = { endpoints, navigation: { mode: 'host' }, source: 'unifiedsrc' };
const managedRuntime: ChatRuntime = {
  endpoints: { ...endpoints, chatConversationsUrl: '/api/docs/chat/conversations' },
  navigation: { mode: 'host' },
  source: 'unifiedsrc',
};

/** Minimal provided engine — only the fields this contract reads. */
function hostEngine(overrides: Partial<UnifiedChatState> = {}): UnifiedChatState {
  return { dialogs: [], activeDialogId: null, ...overrides } as unknown as UnifiedChatState;
}

function capsOf(runtime = plainRuntime, engine?: UnifiedChatState) {
  const { result } = renderHook(() => useUnifiedChat(), { wrapper: wrapperFor(runtime, engine) });
  return result.current.dialogCapabilities;
}

describe('useUnifiedChat — dialogCapabilities resolution', () => {
  it('the hub chat without a conversations endpoint has NO list', () => {
    expect(capsOf()).toBeUndefined();
  });

  it('the hub chat WITH the endpoint reports its capabilities', () => {
    const caps = capsOf(managedRuntime);
    expect(caps).toMatchObject({ canRename: true, canArchive: true, emptyListSkipsToCompose: true });
  });

  it("a provided engine is the panel's chat, its capabilities the panel's as they are", () => {
    const own: ChatDialogCapabilities = { canRename: true, onCopyLink: vi.fn() };
    const caps = capsOf(managedRuntime, hostEngine({ dialogCapabilities: own }));
    expect(caps).toBe(own);
  });

  it('a provided engine with no list is one thread', () => {
    expect(capsOf(managedRuntime, hostEngine())).toBeUndefined();
  });
});
