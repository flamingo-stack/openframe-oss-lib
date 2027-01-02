# Chat Message And Body

The Chat Message And Body module provides the presentation model and React building blocks for rendering one chat message in OpenFrame's frontend library. It determines who authored a message, chooses the appropriate avatar or agent mark, renders message parts in their original order, groups tool activity into folds, reports interrupted streams, and materializes record cards for assistant responses.

The module is part of the `frontend-core` chat component family. It consumes the shared chat protocol's message parts and UI-chunk helpers, then exposes presentation-oriented interfaces and components that can be assembled by a message-row or chat-turn host.

## Responsibilities

The module has five closely related responsibilities:

- **Author classification:** `messageAuthorOf` converts role, author, assistant, and viewer identity fields into stable display flags.
- **Header identity:** `MessageFace` and `MessageHeader` render the speaker's face, name, and sent-at or playbook metadata.
- **Body composition:** `MessageBody` traverses message parts, delegates each part to a supplied renderer, groups placed parts into activity folds, and adds interruption notices when appropriate.
- **Body view contract:** `MessageBodyView` gathers the derived state needed by every part renderer, including markdown overrides, citations, files, tool batches, record cards, and typing state.
- **Record enrichment:** `useRecordCards` turns server-approved record-card parts into stable, host-extensible entity-card nodes without remounting them during streaming.

## Architecture Overview

The module separates message interpretation from message rendering. A host first derives an author and a `MessageBodyView`, then supplies the resulting view to the header and body components. Individual part renderers remain outside `MessageBody`; the body only controls placement, folding, and interruption behavior.

```mermaid
flowchart LR
    Protocol["Chat Protocol Parts"] --> Author["messageAuthorOf"]
    Protocol --> View["MessageBodyView"]
    View --> Body["MessageBody"]
    View --> Parts["Part Renderers"]
    Author --> Header["MessageHeader"]
    Header --> Face["MessageFace"]
    View --> Cards["useRecordCards"]
    Cards --> Host["Host Record Card Extension"]
    Cards --> Entity["Entity Card Renderer"]
    Body --> Activity["Activity Folds"]
    Body --> Notice["Interruption Notice"]
```

## Message Rendering Flow

A message is rendered in two visual regions: an optional header and a body. The header communicates identity without indenting the message text. The body preserves part order, except that parts already represented by a fold are omitted from the top-level traversal and rendered inside that fold.

```mermaid
sequenceDiagram
    participant Host as "Message Host"
    participant Author as "Author Classifier"
    participant Header as "Message Header"
    participant Body as "Message Body"
    participant Part as "Part Renderer"
    participant Cards as "Record Card Hook"

    Host->>Author: Provide role and author metadata
    Author-->>Host: Return display flags and name
    Host->>Header: Render author and timestamp
    Host->>Cards: Provide parts, sources, and card renderers
    Cards-->>Host: Return cards grouped by part index
    Host->>Body: Provide MessageBodyView and interruption state
    Body->>Part: Render unplaced part
    Body->>Part: Render folded part inside ActivityRow
    Body-->>Host: Render interruption notice when required
```

## Author Classification

`MessageAuthor` is the normalized identity model used by the header. It distinguishes human rows, the viewer's own rows, system rows, and assistant rows without requiring presentation components to repeat role logic.

### Role Semantics

`messageAuthorOf` applies these rules:

- A `system` role is always treated as human-authored for face and row purposes, but its `authorType` is `system` and its display name is the text extracted from its parts.
- A `user` role is human-authored. If `selfAuthorType` is available, a different author type is treated as another person's incoming turn; the matching type is the viewer's own turn.
- A non-human, non-system role is treated as an assistant. The assistant defaults to `Mingo` when `assistantType` is `mingo`, otherwise `Fae`.
- `showName` is enabled for system lines, another person's response, named admin responses that are not the viewer's own turn, and assistant turns when `nameEveryTurn` is enabled.
- `showSelfName` is enabled for the viewer's own human turn when every turn in the thread is named.

The classifier also supplies a fallback display name. System rows use their extracted text, named rows use `name`, human rows otherwise use `User`, and assistant rows use the selected assistant name.

## Header and Face Rendering

`MessageHeader` keeps speaker identity above the message rather than placing a face beside the body. This prevents the avatar width from indenting every line of a multi-line response.

The header is omitted when there is no face and no name to show. For a visible header, it can render:

- The viewer's name on the right side of the row.
- A face for non-system turns when avatar display is enabled.
- The speaker's name for incoming, system, or explicitly named turns.
- A sent-at or playbook line beside the name, truncating it only when `sentAtMayCut` is true.

`MessageFace` chooses identity imagery in this order:

1. An explicit `assistantIcon` for an assistant without an avatar.
2. The packaged `AgentMark` for an assistant with no avatar or custom icon.
3. `SquareAvatar` for people, configured avatars, or the final fallback case. The display name is used as accessible text and as the initials fallback.

System rows do not receive a face in the header, even though the author classifier marks them as human for other layout decisions.

## Body View Contract

`MessageBodyView` is the module's central rendering contract. It is deliberately precomputed so each part renderer reads consistent state rather than independently re-deriving message-level information.

| Field | Purpose |
| --- | --- |
| `parts` | Ordered message parts to draw, excluding source parts that are handled separately. |
| `layout` | Placement and fold information for activity or tool parts. |
| `askRuns` | Ask/approval run data keyed by part index. |
| `batches` | Tool parts grouped into activity batches. |
| `recordCards` | Entity cards grouped by the index of their record-card part. |
| `citationNumbers` | Citation numbering used by message content. |
| `markdown` | Markdown component overrides supplied to text renderers. |
| `files` | File parts associated with the message. |
| `firstTextIndex`, `lastTextIndex` | Boundaries for text-aware renderers and email presentation. |
| `email` | Optional email envelope rendered across an email-to-ticket body. |
| `isUser` | Whether the message is displayed as the viewer's bubble. |
| `isTyping` | Whether the message is still receiving content. |
| `renderPart` | Callback that renders the part at a given index. |

`PartViewProps` gives each typed renderer its extracted part, its index, and the complete view. This keeps the renderer API uniform while retaining type-specific access to `ChatPart` variants.

## Body Traversal and Activity Folds

`MessageBody` iterates through the ordered parts. If an index is marked as `placed`, it is skipped because another layout container owns it. If a fold begins at the current index, the body creates an `ActivityRow` with a terminal icon, a label from `foldLabelOf`, and a failure note when the fold contains failed steps. All indexes belonging to that fold are then rendered inside the activity row.

Parts that are neither placed nor folded are rendered directly through `view.renderPart`. This design lets the layout derivation decide how activity is grouped without coupling the body component to every tool or activity-part type.

## Interrupted Stream Handling

The body may append an interruption notice after all message parts. `interruptedNoticeOf` intentionally avoids misleading retry guidance:

- No notice is shown when the interruption state is absent or `unknown`.
- No notice is shown when the message already contains a stream-ended notice.
- No notice is shown when a tool approval has an unknown outcome, because retrying could duplicate an uncertain action.
- A post-run notice is used when the stream was interrupted after a run or when the parts contain an approval that already ran.
- Otherwise, the normal interruption notice is used.

The notice is rendered as secondary text after the part traversal, so it remains visible even when a stream ended before producing ordinary text.

## Record Card Enrichment

`useRecordCards` maps server-approved `data-record-cards` parts to cards displayed at the part position where the model requested them. It does not infer cards merely because a record is mentioned in prose. A prose mention remains a text chip, while a card requires a corresponding record-card part.

### Resolution Rules

For each record URI, the hook:

1. Parses and normalizes the record reference.
2. Prefers a host extension when `ChatHostExtensions.recordCard` reports that it handles the record type.
3. Otherwise uses the supplied entity-card renderer for supported built-in types, including videos and types recognized by `chatCardLabel`.
4. Uses the matching source part for the title and external URL when available.
5. Falls back to the record label extracted from links in the message parts.
6. Shows a record only at its first occurrence in the message.
7. Skips all cards for human-authored messages or when no renderer is available.

The hook returns a `ReadonlyMap` keyed by part index. Each value contains `MessageRecordCard` entries with a stable key and React node.

### Streaming Stability

A per-hook cache keeps the rendered node for a record while its URI, renderer, source part, and label remain unchanged. This prevents streamed tokens from remounting cards, refetching their content, or closing an open card menu. An effect removes cache entries that are no longer present in the current result.

The hook also unwraps `BlockCard` children when a renderer returns a block card, allowing the message layout to place the card content directly in the body's record-card position.

## Component Relationships

```mermaid
classDiagram
    class MessageAuthor {
        +boolean isHuman
        +boolean isUser
        +boolean isSystem
        +string systemLine
        +string displayName
        +boolean showName
        +boolean showSelfName
    }
    class MessageBodyView {
        +ChatPart[] parts
        +ActivityLayout layout
        +Map askRuns
        +Map batches
        +Map recordCards
        +boolean isUser
        +boolean isTyping
        +renderPart(index)
    }
    class MessageHeader {
        +render(author, timestamp)
    }
    class MessageFace {
        +render(avatar, assistantIcon, assistantType)
    }
    class MessageBody {
        +render(view, interrupted)
    }
    class RecordCards {
        +Map recordCards(parts, sources)
    }

    MessageHeader --> MessageAuthor
    MessageHeader --> MessageFace
    MessageBody --> MessageBodyView
    MessageBodyView --> RecordCards
```

## Integration Boundaries

The module is intentionally presentation-focused. Its main boundaries are:

- **Chat protocol:** supplies `ChatPart`, source parts, role-derived message metadata, text extraction, tool status, and stream-ending detection.
- **Chat layout utilities:** supply activity placement, fold labels, and tool approval state.
- **Markdown rendering:** receives component overrides through `MessageBodyView.markdown`.
- **Entity-card system:** supplies built-in card labels and the default entity-card renderer.
- **Host extensions:** may replace card rendering for record types known only by the embedding application.
- **Avatar and agent identity UI:** supplies `SquareAvatar`, `AgentMark`, and generated icons used by the face renderer.

These boundaries allow the same message presentation logic to work in different chat hosts while keeping host-specific record cards and message-part renderers injectable.

## State and Rendering Invariants

Maintainers should preserve the following invariants when extending the module:

- Keep part indexes stable. `layout`, `recordCards`, and `renderPart` all coordinate by index.
- Do not render a placed part again at the top level; it belongs to its activity fold or other owning layout.
- Keep interruption notices conservative when an approval has an unknown or completed outcome.
- Do not create record cards from text alone; cards must originate from a `data-record-cards` part.
- Preserve cached record-card nodes while their identity and rendering inputs are unchanged.
- Keep system rows distinguishable from ordinary people even though both contribute to human-oriented layout flags.
- Use accessible names for faces and agent marks through the computed `displayName`.

## Core Components

The module's documented core components are:

- `MessageAuthor` and `messageAuthorOf` — normalize speaker identity and naming behavior.
- `MessageBodyView` — aggregate body-level rendering state.
- `PartViewProps` — provide a typed part renderer with shared message context.
- `MessageBodyProps` and `MessageBody` — render ordered parts, folds, and interruption notices.
- `MessageFaceProps` and `MessageFace` — select and render human or assistant identity imagery.
- `MessageHeaderProps` and `MessageHeader` — render the identity line above a message.
- `CachedCard`, `MessageRecordCard`, and `RecordCardsOptions` — define record-card caching and hook inputs.
- `useRecordCards` — resolve, cache, and group record cards by message-part index.

## Package and Consumers

The module is shipped as part of the `@flamingo-stack/openframe-frontend-core` npm artifact at version `0.0.108`. It is a frontend library module rather than a standalone route or service. The OpenFrame OSS Frontend consumes the published frontend-core artifact, while the OpenFrame OSS Tenant consumes the repository's Maven and Rust artifacts rather than this TypeScript module.

For repository-wide artifact relationships, refer to the generated ecosystem metadata supplied with the project.
