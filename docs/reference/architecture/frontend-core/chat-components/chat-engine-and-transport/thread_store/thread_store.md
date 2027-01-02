# Thread Store

The Thread Store is the framework-independent state boundary for chat threads. It keeps one decoder and reducer sequence per key, batches deltas, hydrates history, publishes stable snapshots, supports optimistic sends, and bounds memory through active-key retention and safe eviction.

## State Model

`ChatThreadSnapshot` contains reference-stable messages, the streaming phase, the active assistant message ID, and the complete reducer state. `bind(key)` returns a memoized `BoundChatThread` for decoding, applying, hydration, reducer mutation, and approval merging. `evictionEpoch` tells consumers that a reducer instance was replaced.

## Ordering And Hydration

Delta entries are coalesced and flushed before non-delta entries or reads. `hydrate` restores messages and incomplete-tail state, then configures replay flags and optional one-time assistant adoption. History callers should use this operation instead of directly replacing reducer messages.

## Retention And Sides

`setActiveKeys` pins displayed keys. Evicted keys park messages, approval statuses, sequence cursors, pending echoes, and replay state before replacement. `createChatDialogSidesStore` keys threads by dialog and side and projects non-delta approval or tool updates to sibling sides.

The implementation is in [Thread Store source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-thread-store.ts) and [Dialog Sides source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-dialog-sides.ts).
