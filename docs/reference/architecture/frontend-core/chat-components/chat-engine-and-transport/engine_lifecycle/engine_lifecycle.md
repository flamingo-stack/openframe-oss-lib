# Engine Lifecycle

The Engine Lifecycle module implements `useChatEngine`, producing one `UnifiedChatState` from a transport, optional history backend, and thread store. It coordinates managed, controlled, and internal dialog selection; history hydration; live-tail or stream processing; optimistic sends; approvals; refresh; and connection state.

## Selection And Lifetime

With `fetchDialogs`, the engine owns the list and active selection. With an explicit `dialogId` and no list, the host controls selection. Without either, the engine selects internally and may use `ChatRememberedDialog`. A supplied module-level store keeps threads across panel unmounts; an engine-local store lasts for the component.

## Dialog Creation

`useDialogCreate` tracks an in-flight creation in state and a ref so sends made before the next render wait for the same dialog. `useNewDialog` implements clear and start-new-dialog behavior. Stream mode uses a draft until the backend mints an ID; live-tail mode uses `createDialog` when available.

## Context Sharing And Refresh

`ChatEngineProvider` shares one engine with descendant surfaces. `active` gates network work without dropping thread state. `ChatEngineRefresh` controls list, title, expected-change, and busy-record polling. Capability callbacks determine which dialog actions and approval controls are exposed.

The implementation is in [Engine source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/use-chat-engine.ts).
