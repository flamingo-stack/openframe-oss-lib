# GraphQL and Participant Integration

## Purpose

The GraphQL and Participant Integration sub-module defines the backend documents and adapters used by OpenFrame hosts without owning their HTTP clients or authentication.

## GraphQL Documents

`mingoMessagesQuery` reads newest-first message pages, owner information, parts, optional email envelopes, and optional attachment fields. `mingoMessagesPage` reverses a page for thread order and returns the next cursor. `mingoDialogQuery` reads dialog state, ownership, unread counts, attachment counts, ratings, and token usage.

Mutations cover dialog creation, sending messages, sending messages with files, stopping generation, resolving approvals, changing dialog mode, renaming, archiving, unarchiving, and compaction. `throwOnUserErrors` converts GraphQL `userErrors` into `MingoUserError`; `isOpenFrameSendRefusal` identifies admission failures that mean no message row was created.

## NATS and GraphQL Event Adaptation

`createMingoDecoder` accepts a stateful stream of backend events. It maps text, thinking, source rows, record cards, ask cards, tool execution, approvals, escalations, ticket events, token usage, participant messages, and context compaction into the shared `UiChunk` union. Sequence numbers provide the replay gate; the decoder and reducer must be reset together.

## Participant Lines and Progress

`participantLineOf` and `participantLinesOfRow` expose direct human conversation as `user`, `technician`, or `system` lines, separate from assistant messages. `ChatProgressChunk` reports fixed stages such as understanding, searching, searching more broadly, and reading. Progress is transient and is settled on finish or abort rather than stored as a durable part.

## Hub-Owned Fixtures

`readChatWire` and `readRecordLinkVectors` fetch test contracts from the configured hub, verify manifest digests, and return null when contract access is intentionally unavailable. They are test support only and are not runtime exports of the package.
