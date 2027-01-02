# Chat Utils

The Chat Utils module is the framework-independent utility layer for OpenFrame chat experiences. It turns chat protocol parts into display layouts, keeps persisted and realtime history coherent, centralizes record and source navigation, validates and uploads attachments, and supplies shared presentation helpers for commands, icons, demos, and ticket receipts.

The module is part of the `@flamingo-stack/openframe-frontend-core` frontend library. Its components are primarily pure TypeScript functions and data contracts; the few browser-facing helpers are isolated behind explicit client modules. This separation lets Mingo, Fae, embedded chat, ticket views, and host applications share the same behavior without duplicating transport or routing rules.

## Module Scope

Chat Utils sits between the chat protocol and chat UI. It consumes protocol messages, runtime navigation and endpoint contracts, attachment profiles, and host-provided URL composition. It produces layouts, normalized view models, navigation decisions, upload state transitions, and replay frames.

```mermaid
flowchart LR
    protocol["Chat Protocol"] --> utils["Chat Utils"]
    runtime["Chat Runtime"] --> utils
    host["Host Services and Endpoints"] --> utils
    utils --> display["Chat Display and Composer"]
    utils --> navigation["Host Navigation"]
    utils --> persistence["History and Local Persistence"]
    utils --> transport["SSE, NATS, and Upload Transports"]
```

## Architecture Overview

The module is organized around several cooperating concerns:

- **Activity and display:** groups reasoning and tool parts beneath playbook steps or compact folds, determines pending approvals, and removes duplicate approval or escalation blocks before rendering.
- **History reconciliation:** converts persisted rows into the same `ChatMessage` shape used by live streams and merges both sources without losing a turn during persistence lag, replay, or pagination.
- **Navigation and source actions:** resolves one destination for cards, chips, citations, search results, and markdown links, then applies host, embed, origin, target, and same-page hash rules consistently.
- **Attachment lifecycle:** validates file bytes and limits, queues uploads, applies server scan statuses, tracks chat counts, and computes accessible tray copy and send gates.
- **Chat contracts and prompts:** persists only the server-minted conversation identifier, implements conversation-list operations, parses slash-command arguments, and builds Discuss and post-approval continuation prompts.
- **Presentation infrastructure:** resolves named icons on demand, generates shared chip classes, creates compact-card skeletons, and provides deterministic demo and ticket-receipt messages.

```mermaid
flowchart TD
    input["Live Parts or Persisted Rows"] --> normalize["Normalize Messages and Parts"]
    normalize --> history["History Reconciliation"]
    normalize --> activity["Activity Layout and Display"]
    activity --> cards["Cards, Tool Rows, and Approvals"]
    history --> thread["Unified Thread"]
    thread --> sources["Sources and Record Cards"]
    sources --> links["Navigation Decision and Execution"]
    composer["Picked Files and Commands"] --> attachment["Attachment State Machine"]
    attachment --> send["Composer Send"]
    prompts["Record or Approval Actions"] --> prompt["Discuss or Continuation Prompt"]
    prompt --> send
```

## Sub-Modules

The detailed documentation is split by responsibility, with each child document generated under the corresponding snake_case directory:

- [Activity and Display](chat-utils/activity_and_display/activity_and_display.md) covers playbook activity placement, folding, approvals, tool-row interpretation, thread deduplication, authorship, ticket receipts, and compact loading states.
- [History and Persistence](chat-utils/history_and_persistence/history_and_persistence.md) covers historical message decoding, realtime/history merging, conversation-id storage, and conversation-list API operations.
- [Navigation and Sources](chat-utils/navigation_and_sources/navigation_and_sources.md) covers source-row CTAs, record destinations, embed navigation, new-tab policy, click execution, cited-source grouping, and shared chip styling.
- [Attachments](chat-utils/attachments/attachments.md) covers validation, upload queuing, server status transitions, limit refills, tallying, and tray presentation.
- [Commands and Prompts](chat-utils/commands_and_prompts/commands_and_prompts.md) covers slash-command wire validation, argument forms, Discuss prompts, and post-approval continuation directives.
- [Icons and Visual Primitives](chat-utils/icons_and_visuals/icons_and_visuals.md) covers on-demand icon loading, platform marks, icon selection, skeleton rows, and reusable visual contracts.
- [Demos and Receipts](chat-utils/demos_and_receipts/demos_and_receipts.md) covers scripted stream playback, demo conversation construction, and ticket-created conversation receipts.

## Core Data Flow

A live conversation begins as protocol parts arriving through a transport. Historical rows use the decoder and chunk reducer to produce equivalent parts. `threadForDisplay` then applies view-level deduplication and `activityLayoutOf` determines where work is shown. Source and record parts are resolved through the same CTA and navigation pipeline used by search results and citation rows.

```mermaid
sequenceDiagram
    participant Transport as "Stream or History"
    participant Normalize as "Message Normalizer"
    participant Merge as "History Merge"
    participant Display as "Thread Display"
    participant Source as "Source Resolver"
    participant Host as "Host Router"

    Transport->>Normalize: Deliver rows or chunks
    Normalize->>Merge: Produce ChatMessage values
    Merge->>Display: Provide deduplicated thread
    Display->>Source: Resolve cards, citations, and links
    Source->>Host: Navigate with href, path, and target
```

## Design Invariants

- **One source of truth for navigation.** `navLinkTarget`, `resolveSourceRowCTA`, and `executeNavigation` keep address resolution, tab selection, host routing, modifier-click behavior, and browser fallback aligned.
- **Persistence never invents conversation identity.** Conversation storage accepts only the server-minted identifier and namespaces it by chat source and, where applicable, proxy-auth identity.
- **Realtime messages are retained until coverage is proven.** History merging uses per-role stream sequence coverage where available, then identity, content, and freshness fallbacks. An empty history snapshot never erases the realtime side.
- **The server remains authoritative for record addresses and attachment acceptance.** Client checks improve feedback and avoid doomed uploads, but server URLs, scan states, limits, and final status remain authoritative.
- **Pure transformations stay testable.** Layout, history, attachment, prompt, source, and presentation helpers avoid React and DOM access unless browser behavior is intrinsic to the contract.
- **Protocol identifiers are preserved.** Tool call IDs, approval IDs, batch IDs, stream sequences, and record IDs are used to reconcile retries, approvals, replay, and partial persistence.

## Integration Notes

Consumers should pass the host's `ChatRuntime` rather than reconstructing navigation or endpoint rules locally. Hosts should also use the exported attachment transitions and history merge functions from their state layer instead of reproducing them in React hooks. The utility layer deliberately leaves scheduling, React state, network retries, and host-specific routing to its callers.

The published frontend artifact is `@flamingo-stack/openframe-frontend-core` version `0.0.108`. The repository also publishes the broader OpenFrame library artifacts documented by the repository's ecosystem metadata. Downstream frontend consumers include OpenFrame OSS Frontend; public utility contracts should therefore be treated as cross-repository API.

## Operational Considerations

- Embed mode requires `runtime.navigation.defaultContentOrigin` for relative external navigation to resolve against the hub rather than the embedder origin.
- Browser-only navigation and icon loading must remain behind client execution paths; pure helpers can be used during server rendering.
- Attachment send remains blocked while uploads or scans are pending, or when staged content exceeds message or context limits.
- Changes to exported interfaces, prefixes, wire shapes, or storage key conventions can affect hosts and should be coordinated with downstream consumers.
