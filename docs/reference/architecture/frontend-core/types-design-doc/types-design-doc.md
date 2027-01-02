# Types Design Doc

The Types Design Doc module is the TypeScript contract for product-hub design documents in OpenFrame Frontend Core. It defines the hydrated read models, vocabulary-driven labels, write payloads, filtering parameters, completion summaries, lifecycle state, phase relationships, and dashboard aggregates used by design-document experiences.

The module is intentionally a type boundary rather than a rules engine. It describes the data exchanged by clients and the hub data-access layer, while readiness calculations and capability semantics remain in the hub's `design-doc-gate.ts` implementation. Its types make that separation explicit: enumerable product values are strings resolved from a database vocabulary, whereas only the structural vocabulary kinds and renderer capabilities are represented as code-level unions.

## Module Scope

The Types Design Doc module is located at `openframe-frontend-core/src/types/design-doc.ts`. Its 25 exported declarations fall into five groups:

- **Vocabulary contracts** — `DesignDocVocabularyKind`, `DesignDocVocabularyOption`, `DesignDocVocabulary`, display projections, and string aliases for tier, mode, status, comment, link, media, lifecycle, and readiness values.
- **Hydrated entities** — the design document, participants, comments, ClickUp tasks, links, media, phase summaries, and completion projections returned by the DAL.
- **Write contracts** — create, update, participant, comment, link, task, and media payloads.
- **Query contracts** — lifecycle, readiness, mode, search, ownership, phase-parent, pagination, and dashboard filter shapes.
- **Aggregate responses** — list facets and active-document statistics.

The module imports shared domain projections rather than redefining them:

- `EmployeeDirectoryRow` supplies participant, assignee, and lifecycle actor identity data through `DesignDocPerson`.
- `DepartmentRef` identifies the department owning a participant section.
- `EntityAuthor` supplies the document DRI projection.
- `DeliveryItem` hydrates mirrored ClickUp tasks and viewer open work.
- `RoadmapItem` hydrates roadmap links from the roadmap mirror.

## Architectural Role

Types Design Doc sits between product-hub APIs and consuming frontend surfaces. The hub returns hydrated documents and vocabulary display values; frontend screens use the same contracts for forms, dashboards, detail pages, phase navigation, badges, and open-work indicators.

```mermaid
flowchart LR
    VocabularyTable["Design Doc Vocabulary Table"] --> VocabularyApi["Vocabulary API And DAL"]
    VocabularyApi --> TypesBoundary["Types Design Doc Boundary"]
    HubGate["Design Doc Gate Rules"] --> TypesBoundary
    SharedModels["Shared Employee Department Delivery And Roadmap Models"] --> TypesBoundary
    TypesBoundary --> AdminWizard["Admin Create And Edit Flows"]
    TypesBoundary --> DetailSurface["Document Detail Surface"]
    TypesBoundary --> DashboardSurface["Dashboard And Filters"]
    TypesBoundary --> PhaseSurface["Phase Navigation And Summaries"]
```

The module does not own persistence, authorization, or readiness computation. Instead, it documents the shapes required for those systems to interoperate. In particular:

- The database vocabulary is the source of truth for product-defined values.
- The hub gate is the source of truth for readiness roles and derived readiness.
- The DRI is the document-level owner with actual edit levers.
- Feature leads are display-only attribution and do not affect readiness.
- Participant sections are keyed by employee department, not by a function enum.

## Vocabulary-Driven Design

### Structural And Semantic Vocabulary

`DesignDocVocabularyKind` is the only enumerable value list that is intentionally encoded in TypeScript. It describes the columns or concepts that require separate vocabulary rows:

- `tier`
- `spec_mode`
- `participant_status`
- `comment_type`
- `comment_status`
- `link_type`
- `media_type`
- `lifecycle_status`
- `readiness`

The corresponding aliases, such as `DesignDocTier` and `DesignDocReadiness`, are all `string`. They document the expected vocabulary kind without freezing the database's members into a second literal union. Adding a product value is therefore a data change rather than a client deployment.

```mermaid
flowchart TD
    Kind["Vocabulary Kind"] --> Option["DesignDocVocabularyOption"]
    Option --> Value["String Value And Label"]
    Option --> Roles["Capability Roles"]
    Option --> Render["Optional Link Renderer"]
    Option --> Display["DesignDocVocabularyDisplay"]
    Display --> Badge["Resolved Badge On A Surface"]
    Roles --> Gate["Readiness Gate Interpretation"]
    Render --> LinkCard["Link Preview Renderer"]
```

### Vocabulary Options

`DesignDocVocabularyOption` is the full DAL and vocabulary API representation. It includes:

- Identity and classification: `id`, `kind`, and `value`.
- Presentation: `label`, `color_scheme`, `description`, and `display_order`.
- Availability: `is_active`.
- Gate semantics: `roles`, whose names are interpreted by the hub gate.
- Link behavior: `render`, `embed_shortcode`, `embed_with_title`, `source`, and `placeholder`.

`DesignDocLinkRender` is a deliberate code-level capability union: `task`, `figma`, `claude`, or `link`. Unlike product vocabulary values, these names identify renderer implementations and therefore belong in code. `DesignDocVocabularyDisplay` is the compact resolved form used when a card or list row needs a label and badge color without receiving the complete vocabulary record.

## Entity Model

A `DesignDoc` is an aggregate root. It contains document metadata, ownership, participants, links, comments, completion, optional viewer-specific work, lifecycle state, readiness, and phase navigation data.

```mermaid
classDiagram
    class DesignDoc {
        +number id
        +string title
        +string slug
        +string tier
        +string spec_mode
        +string summary
        +string content
        +string lifecycle_status
        +DesignDocCompletion completion
    }
    class DesignDocParticipant {
        +number id
        +string department_id
        +string status
        +string content
        +number display_order
        +DesignDocClickUpTask[] tasks
        +DesignDocMedia[] media
        +DesignDocComment[] comments
    }
    class DesignDocComment {
        +number id
        +number parent_comment_id
        +string comment_type
        +string status
        +string body
        +DesignDocComment[] replies
    }
    class DesignDocClickUpTask {
        +string clickup_task_id
        +DeliveryItem task
    }
    class DesignDocLink {
        +string link_type
        +string url
        +string clickup_task_id
        +RoadmapItem roadmap
    }
    class DesignDocMedia {
        +string media_type
        +string media_url
        +string title
    }
    class DesignDocCompletion {
        +number total
        +number completed
        +number blocked
        +number openBlocking
        +boolean isComplete
    }
    DesignDoc "1" --> "many" DesignDocParticipant
    DesignDoc "1" --> "many" DesignDocLink
    DesignDoc "1" --> "many" DesignDocComment
    DesignDoc "1" --> "1" DesignDocCompletion
    DesignDocParticipant "1" --> "many" DesignDocClickUpTask
    DesignDocParticipant "1" --> "many" DesignDocMedia
    DesignDocParticipant "1" --> "many" DesignDocComment
    DesignDocComment "1" --> "many" DesignDocComment : replies
```

### Document Identity And Ownership

The document's stable identity is represented by `id` and `slug`. `title`, `tier`, `spec_mode`, `summary`, and `content` describe the design artifact. `author_id` identifies the DRI, and the optional `author` projection is hydrated as an `EntityAuthor`.

`feature_leads` contains hydrated `DesignDocPerson` values. These people are shown as engineering feature leads, but their presence grants no rights and is not an input to readiness. This distinction prevents display attribution from being mistaken for ownership or approval authority.

### Participant Sections

Each `DesignDocParticipant` is a department-scoped section. `department_id` and `department` identify the owning employee department; `assignee_id` and the optional `assignee` identify the current person. The section carries editable `content`, a vocabulary-backed `status`, timestamps, ordering, tasks, media, and section-scoped root comments.

The participant model supports multiple sections assigned to one person. This is reflected in `DesignDocMyOpenWork.participants`, which reports every section the signed-in viewer still owns rather than collapsing ownership to a single record.

### Comments And Threads

`DesignDocComment` supports both document-level and participant-level comments. Root comments have `parent_comment_id` set to `null` and carry `comment_type` and `status`. Replies carry neither of those root-only fields. The DAL returns replies in the root's `replies` array and returns an empty array for replies.

Threads are intentionally single-level. If a reply targets another reply, the DAL re-parents it to the root. Root comments with a blocking type and an open status contribute to the readiness gate; replies themselves do not independently define readiness.

### Tasks, Links, And Media

Participant tasks use `DesignDocClickUpTask` and are hydrated from the local ClickUp mirror as `DeliveryItem` values when available. The optional `task` property is `undefined` when the mirror has not seen the task ID; the model does not imply a live ClickUp API request.

Document links use `DesignDocLink`. A link may contain a URL, a ClickUp task identifier, or both according to its vocabulary-backed link type. Roadmap links may be hydrated as `RoadmapItem` values from the roadmap mirror. This is distinct from participant section tasks, which use `DeliveryItem`.

Participant media uses `DesignDocMedia`, with a vocabulary-backed media type, URL, optional title and description, ordering, creator, and timestamps. The write-side `DesignDocMediaInput` omits server-generated identity and audit fields.

## Readiness, Lifecycle, And Completion

### Derived Readiness

Readiness is not a person-selected status. It is derived from participant sign-offs and open blocking comments. `DesignDocCompletion` exposes the inputs and the resulting summary:

- `total` — number of participant sections.
- `completed` — number of completed sections.
- `blocked` — number of blocked sections.
- `openBlocking` — number of open blocking comments.
- `isComplete` — whether the aggregate is complete under the hub's gate rules.
- `waitingOn` — sections still requiring work, with department, assignee name, and status.

The optional `readiness` projection on `DesignDoc` is a resolved vocabulary display value. `DesignDocPhaseSummary` carries the same resolved readiness shape for phase lists.

### Lifecycle Status

`lifecycle_status` is a separate, person-set status. It can represent values such as postponed, shipped, or archived, but the actual members come from the live `lifecycle_status` vocabulary. A `null` lifecycle status means the document is active and its derived readiness is shown.

When present, `lifecycle` supplies the resolved label and color. `lifecycle_status_changed_at` and the optional `lifecycle_status_changed_by` provide the audit projection. Lifecycle status is a presentation and workflow override; it does not replace the underlying sign-off calculation.

```mermaid
flowchart TD
    Sections["Participant Sign Offs"] --> Gate["Hub Design Doc Gate"]
    Comments["Open Blocking Root Comments"] --> Gate
    Gate --> Readiness["Derived Readiness Display"]
    Person["Person Sets Lifecycle Status"] --> Lifecycle["Lifecycle Display"]
    Active["Lifecycle Status Is Null"] --> Readiness
    Lifecycle --> Surface["Document Surface Uses Lifecycle"]
    Readiness --> Surface
```

### Viewer Open Work

`my_open_work` is optional and viewer-specific. When returned, it contains participant sections and `DeliveryItem` tasks that the signed-in viewer still owes on the document. The stats contract separately counts active documents and active open work, excluding postponed, shipped, and archived documents.

## Phase Relationships

A document may be a parent or a one-level phase. `parent_id` and `phase_order` describe the relationship. A phase cannot itself have phases, which keeps navigation and list behavior bounded.

Parent documents may expose:

- `phase_count` — number of phases.
- `phases` — ordered `DesignDocPhaseSummary` values.
- `current_phase` — the first phase that is not shipped, used by list-row status and progress presentation.

A phase may expose `parent`, a `DesignDocPhaseParent` projection containing the parent identity and ordered phase summaries. `DesignDocPhaseSummary` is intentionally smaller than a full `DesignDoc`, carrying identity, order, lifecycle, readiness, completion, and optional author data.

```mermaid
flowchart LR
    Parent["Parent Design Doc"] --> PhaseOne["Phase 1"]
    Parent --> PhaseTwo["Phase 2"]
    Parent --> PhaseThree["Phase 3"]
    PhaseOne --> Ordered["Ordered Phase Summaries"]
    PhaseTwo --> Ordered
    PhaseThree --> Ordered
    Ordered --> Current["Current Phase: First Not Shipped"]
```

## Write Contracts

### Creating A Document

`CreateDesignDocData` is the wizard payload for `POST /api/admin/design-docs`. Required fields are `title`, `slug`, `tier`, `participants`, and `links`. Optional fields control `spec_mode`, content, summary, DRI, feature leads, and phase placement.

Defaults are explicit in the type documentation:

- `spec_mode` defaults to the vocabulary row claiming the `default` role.
- `author_id` defaults to the caller when omitted.
- A participant's `department_id` defaults to the assignee's profile department.
- `phase_order` defaults to the next phase number when a `parent_id` is supplied.

`CreateDesignDocParticipantInput` requires an assignee and optionally accepts a department. Links are represented by `DesignDocLinkInput`; they carry no server identity or hydration fields.

### Updating A Document

`UpdateDesignDocData` is a partial document-level allowlist for `PUT` operations. It includes metadata, content, DRI, feature leads, links, lifecycle status, and phase placement. Participants are deliberately excluded and move through their own update route.

`feature_lead_ids` has replacement semantics: omitting it leaves the set unchanged, while passing an empty array clears it. `lifecycle_status` accepts a vocabulary value or `null` to return the document to active mode.

`expected_updated_at` provides optimistic concurrency control. The editor seeds it from the document it read; a mismatch is expected to produce a conflict response rather than silently overwrite a newer edit.

### Updating A Participant

`UpdateDesignDocParticipantData` supports section content, status, assignee, department, ClickUp tasks, media, and optimistic concurrency. Task and media collections are supplied through their input shapes, allowing the server to replace or validate the section-owned child data as one participant update.

### Comments And Child Inputs

`AddDesignDocCommentData` accepts an optional participant, optional parent comment, root-only comment type, title, and required body. The server owns root-versus-reply normalization and re-parenting behavior.

`DesignDocClickUpTaskInput`, `DesignDocMediaInput`, and `DesignDocLinkInput` are intentionally smaller than their hydrated counterparts. They describe caller intent while leaving IDs, timestamps, audit fields, and mirror projections to the server.

## Filtering And Dashboard Aggregates

`DesignDocFilters` describes the dashboard query model:

- `lifecycle` defaults to `active`, meaning no lifecycle status is set.
- `ready` filters by one readiness vocabulary value.
- `spec_mode` accepts one or more comma-separated values on the wire.
- `search` filters by the dashboard's search behavior.
- `mine: 'open'` limits results to documents with open work for the viewer.
- `parent` lists a parent's phases in phase order.
- `limit` and `offset` provide pagination.

`DesignDocListResponse` returns `data`, `count`, and server-computed facets. Facets are calculated over the current scope while excluding the facet's own active filter. This means a filtered view can still show the counts for alternative spec modes, readiness values, and lifecycle values.

`DesignDocStats` is narrower than list facets. It counts only active documents, so lifecycle values such as postponed, shipped, and archived do not inflate open work. The response includes total active documents, readiness counts including zero-valued options, documents waiting on the viewer, and tasks waiting on the viewer.

```mermaid
sequenceDiagram
    participant Viewer as "Dashboard Viewer"
    participant Client as "Frontend Client"
    participant Hub as "Product Hub"
    participant Gate as "Readiness Gate"
    Viewer->>Client: "Choose lifecycle, mode, readiness, search, or mine filters"
    Client->>Hub: "Request DesignDocFilters"
    Hub->>Gate: "Resolve readiness from sections and comments"
    Gate-->>Hub: "Readiness values and completion summaries"
    Hub-->>Client: "DesignDocListResponse with data, count, and facets"
    Client-->>Viewer: "Render rows, badges, counts, and open work"
```

## Data Flow Through A Document Surface

```mermaid
flowchart TD
    CreateInput["Create Or Update Input"] --> Validate["Validate Vocabulary Membership And Ownership"]
    Validate --> Persist["Persist Document And Child Rows"]
    Persist --> Hydrate["Hydrate Shared People And Mirror Entities"]
    Hydrate --> Complete["Compute Completion And Readiness"]
    Complete --> Resolve["Resolve Lifecycle And Readiness Vocabulary Display"]
    Resolve --> Document["Return DesignDoc"]
    Document --> Detail["Detail Page"]
    Document --> Dashboard["Dashboard Row"]
    Document --> Work["Viewer Open Work"]
```

The important boundary is validation: a TypeScript string alias does not itself validate a value. The DAL checks that the value exists in the active vocabulary, and the database enforces the corresponding composite foreign-key relationship. The type layer communicates the intended kind without pretending to be the runtime authority.

## Invariants And Maintenance Notes

- Do not replace vocabulary-backed string aliases with literal unions unless the product deliberately moves that vocabulary into source code.
- Keep renderer capabilities such as `DesignDocLinkRender` in code because they bind persisted data to frontend components.
- Preserve the distinction between derived readiness and person-set lifecycle status.
- Treat feature leads as display-only attribution; do not use them as an authorization or readiness input.
- Keep participant comments separate from document-level comments. A participant's `comments` collection contains section-scoped roots, while `DesignDoc.comments` contains only document-level comments.
- Preserve one-level phase relationships. A phase must not become a parent of another phase.
- Use hydrated mirror fields only as optional projections. Missing mirror data is represented by `undefined`, not by a fabricated external object.
- Include `expected_updated_at` in editors that rely on optimistic concurrency.
- Keep list facets server-computed so counts remain consistent with the active scope and filter-exclusion rules.
- Remember that this module is public library surface area. The published frontend core artifact is consumed by OpenFrame applications, so removing or renaming an exported declaration requires coordination with its consumers.

## Summary

Types Design Doc provides a vocabulary-aware, aggregate-oriented contract for the complete design-document lifecycle. It combines document metadata with department-based sign-off sections, threaded comments, mirrored delivery and roadmap artifacts, media, lifecycle overrides, phase navigation, viewer work, filtering, and dashboard statistics. Its central design choice is to keep product values data-driven while retaining only structural kinds and renderer capabilities in code, allowing the hub to evolve vocabulary and readiness presentation without duplicating stale literal lists across clients.
