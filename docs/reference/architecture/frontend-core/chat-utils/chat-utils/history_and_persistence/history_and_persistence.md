# History And Persistence

The History And Persistence sub-module reconciles persisted chat rows with realtime synthetic messages and owns the conversation-id and conversation-list contracts.

## Responsibilities

- `processHistoricalMessages` decodes historical rows through the same chunk application path as live messages.
- `mergeHistoryWithRealtime` protects active and partially persisted turns using stream sequences, per-role coverage, request IDs, content twins, and window boundaries.
- Pagination helpers flatten pages, prepend older rows, preserve boundary updates, and retain rows drawn during a refetch.
- Conversation storage persists only a server-minted ID under a source and identity-aware namespace.
- `ChatConversationsApi` implements list, rename, archive, and restore operations with normalized dates and server errors.

```mermaid
flowchart LR
    history["Historical Rows"] --> process["Process Historical Messages"]
    live["Realtime Messages"] --> merge["Merge History With Realtime"]
    process --> merge
    merge --> thread["Chronological Thread"]
    host["Chat Host"] --> storage["Conversation Storage"]
    host --> api["Conversations API"]
```

## Correctness Rules

An empty history snapshot never erases realtime messages. A synthetic row is dropped only when its own turn is proven covered; same-role sequence stamps are preferred over a global watermark, with timestamp and twin-content fallbacks for legacy data. Approval batches, tool request IDs, user content, and assistant answer prefixes identify twins when Mongo IDs differ.

Historical processing preserves authors, email envelopes, attachments, context items, model metadata, ticket receipts, system rows, and persisted stream sequences. Hosts own fetch timing and store writes; this sub-module owns interpretation and reconciliation.

## Related Generated Reference

See [History And Persistence Reference](../../history_and_persistence.md).
