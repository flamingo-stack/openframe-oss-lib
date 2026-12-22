---
name: realtime-chat-review
description: Extra review angles for the NATS/JetStream realtime chat pipeline (chunk processors, reducers, adapters, consumer stores). Use IN ADDITION to /code-review whenever a diff touches src/components/chat/**, src/chat-protocol/**, src/nats/**, or a host's use of the chat engine.
---

# Realtime chat pipeline review

Line-level review misses the dominant bug class in this code: **event-sequence
bugs** — every line is individually correct, but a specific ordering of events
over time corrupts state. Run the standard /code-review angles, PLUS the two
angles below as additional finders, and give their candidates equal rank with
correctness findings.

## Domain invariants (presume these; do not treat them as "speculative")

- **JetStream is at-least-once.** Any chunk can be redelivered after later
  chunks were already applied. Every message/part updater must be
  idempotent and must never downgrade state (EXECUTED → EXECUTING, resolved
  approval → pending, completed compaction → started).
- **CHAT_CHUNKS retention is 10 minutes.** A reconnect after a gap cannot be
  healed from the stream alone — history refetch is mandatory; missing it is
  a bug, not an edge case.
- **Sequence spaces are per (dialogId, chatType).** CLIENT_CHAT and
  ADMIN_AI_CHAT counters are independent; a single scalar checkpoint or
  seen-set shared across types is a bug.
- **Post-MESSAGE_END chunks are normal**, not exceptional: approved-command
  executions, retries after errors, and catchup replay all deliver tool and
  approval chunks outside the START…END window. "Update-existing-only"
  updaters silently drop the first such chunk.
- **SYSTEM / DIRECT_MESSAGE are chunks like any other**: published to
  CHAT_CHUNKS with a `sequenceId` and saved to Mongo, so catchup can replay a
  row that history already holds. It must not appear twice.

## Angle I — event-sequence adversary

For EVERY handler, updater, and effect the diff touches, enumerate these
adversarial timelines and check each one produces correct state:

1. **Duplicate delivery** — the same chunk applied twice, including after a
   later chunk already advanced the state (no-downgrade, no duplicate cards).
2. **Reorder** — chunk N+1 before chunk N across a resubscribe boundary.
3. **Stale context** — the async operation (fetch, catchup, history load)
   resolves AFTER the user switched dialogs: does its completion/finally
   block touch the NEW dialog's state (flags, buffers, checkpoints, queues)?
   Is every queued continuation scoped to its originating dialogId?
4. **Double trigger** — the same lifecycle event fires twice in a row
   (reconnect during reconnect handling, two rapid MESSAGE_ENDs, effect
   re-run under StrictMode): are buffer-arming and reset paths idempotent?
5. **Replay after completion** — catchup re-emits chunks for an already
   rendered message: do upserts key on stable ids (approvalRequestId,
   toolExecutionRequestId, streamSeq) rather than blind append?
6. **Cross-type interleaving** — CLIENT_CHAT and ADMIN_AI_CHAT streams
   interleave on one dialog: are checkpoints, START/END windows, and
   seen-sets keyed per messageType?

A candidate from this angle is reportable when you can write the concrete
timeline (event 1 → event 2 → event 3 → wrong state). Do not discard it as
"depends on runtime timing" — for this transport, that timing is guaranteed
to occur.

## Angle J — host and path consistency

Every chat runs on one engine, `useChatEngine` (`src/components/chat/engine/`), over one decoder and
one set of reducers (`src/chat-protocol/`). A host keeps only its transport, its history backend and
its options. So a change in the engine reaches every host at once, and a change in one host can leave
the others behind. For every behavior the diff changes, check it in each host:

| Host | Location |
|------|----------|
| Plain NATS WebSocket adapter | `src/components/chat/hooks/use-nats-chat-adapter.ts` |
| SSE adapter (the hubs) | `src/components/chat/hooks/use-sse-chat-adapter.ts` |
| OpenFrame Mingo | `openframe-oss-frontend/apps/web/src/app/(app)/mingo/hooks/use-mingo-unified-chat-state.ts` |
| OpenFrame ticket chat | `openframe-oss-frontend/apps/web/src/app/(app)/tickets/hooks/use-ticket-client-chat.ts` |
| OpenFrame remote-session chat | `openframe-oss-frontend/apps/web/src/app/(app)/devices/hooks/use-remote-session-chat.ts` |
| Fae desktop client (Tauri) | `openframe-saas-tenant/clients/openframe-chat/src/hooks/useChat.ts` (live tail: `src/services/natsTauri.ts`) |

And the paired paths inside the engine:

- realtime processing vs `process-historical-messages` (both go through
  `createMingoDecoder` and `applyChunkToMessages`; which approval cards show is decided
  once, at render, by `approvalDisplaysInline`: neither path may filter them itself);
- live subscription vs catchup replay (`use-chunk-catchup`, called by the engine: same
  dedup keys, same boundaries).

Report any host or path where a guard, default, dedup key, scan direction, or
fallback added by the diff is absent or differs — that asymmetry IS the
finding, even if the lagging one "works today". A host that re-implements what the
engine already does is a finding too.

## Verification guidance

When verifying candidates from these angles, redelivery/reorder/stale-context
timelines are PLAUSIBLE by default (the transport guarantees them). REFUTED
requires citing an existing guard in the code that covers the exact timeline.
