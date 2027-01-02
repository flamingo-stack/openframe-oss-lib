# Stream Turns

The Stream Turns module is the engine-internal controller for `ChatStreamTransport`. It sends messages or approval responses, routes each `UiChunk` into the thread reducer, and owns stream-open, stop, abort, naming, and settlement state.

## Message Turns

`send` rejects concurrent streams, creates optimistic state with `beginSseSend`, converts attachments, opens an abortable request, and applies chunks in order. A null dialog ID is valid: `dialogIdOf` may identify a server-minted dialog and trigger `onMinted`. Deltas are flushed before `endSseTurn` and `onSettled`.

## Stop And Abort

`stop` preserves received text, applies a user abort marker, and permits limited completion of an unnamed dialog's server naming. `abort` ends visible ownership immediately and prevents a departed dialog from being reopened by a delayed name. Controller identity prevents an old reader from closing a newer stream.

## Approval Turns

`answer` finds the newest pending card, answers all still-pending parts in its batch, continues the card message, and opens an approval turn. Explicit `ChatTurnRefused` errors use the server message or refusal text. Other unresolved outcomes use the explicit unknown-outcome message because the request may have run.

The implementation is in [Stream Turns source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/use-stream-turns.ts).
