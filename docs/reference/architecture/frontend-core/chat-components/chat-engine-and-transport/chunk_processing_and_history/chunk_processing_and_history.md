# Chunk Processing And History

This module connects raw live chunks to a bound thread and adapts Mingo GraphQL documents to `ChatHistoryBackend`.

## Chunk Processing

`useChatChunkProcessor` decodes each raw payload through the key's stateful decoder, drops empty entries, identifies own direct-message echoes, applies the transformed entry, and notifies optional observers. `ChatChunkObservers` covers token usage, ticket events, dialog closure, approvals, escalation offers, errors, and direct-message activity. `ChatDirectMessageRules` supplies owner type, lazy viewer identity, and a fallback name for other participants.

Own echoes are removed from the rendered entry because the optimistic row already represents the send. Nameless direct messages are retained unless a matching armed send proves they are the viewer's own message.

## GraphQL History

`createMingoGraphqlHistory` maps paginated Mingo message connections to historical pages and enables optional email, attachment, memory-rule, session-note, approval-scope, and playbook fields. `createMingoGraphqlDialogs` maps active and archived dialog connections, owner scope, unread and approval indicators, avatars, stream state, mutations, and token usage.

Optional token split data is read separately with bounded timeout and refusal pauses, so a slow or incompatible resolver does not block the main dialog record.

The implementation is in [Chunk Processor source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/use-chat-chunk-processor.ts) and [GraphQL History source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/mingo-graphql-history.ts).
