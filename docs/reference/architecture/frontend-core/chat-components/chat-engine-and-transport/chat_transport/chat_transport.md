# Chat Transport

The Chat Transport module defines the backend ports used by Chat Engine And Transport. It supports two fixed transport modes: a live tail that publishes user turns and receives subscribed events, and a stream that returns an asynchronous `UiChunk` response for each turn.

## Live-Tail Transport

`ChatLiveTailTransport` supplies `useLiveTail`, `publish`, and optional stop, approval, rejection, escalation, and catch-up capabilities. `ChatLiveTailOptions` reports subscription, replay, reconnect, and resynchronization boundaries. A non-replaying tail relies on history and chunk catch-up; a replaying tail starts after `fromSeq`.

`natsWsLiveTail` adapts a NATS WebSocket dialog subscription. `jetStreamLiveTail` adapts JetStream and starts at the history sequence. Replaying tails use `redeliveryGate`, which keeps a per-dialog high-water mark for numeric `streamSeq` values and drops duplicate or older deliveries.

## Stream Transport

`ChatStreamTransport.openTurn` accepts a message or approval `ChatStreamTurn` and returns an abortable asynchronous iterable. `dialogIdOf` identifies a server-minted dialog, and `filePartsOf` converts attachments into protocol file parts. `ChatTurnRefused` distinguishes an explicit server refusal from an uncertain transport failure.

## History Port

`ChatHistoryBackend` is capability-based. Optional operations fetch dialog lists and pages, create and fetch dialogs, rename, archive, unarchive, compact, and delete dialogs. `FetchDialogMessagesResult` supports decoded historical rows or standard chat messages, cursors, token usage, and an explicit `missing` result.

The implementation is in [Chat Transport source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-transport.ts).
