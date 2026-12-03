# Types Design Doc

The Types Design Doc module defines the shared TypeScript contracts for product-hub design documents. It models the document lifecycle, department-based sign-off sections, comments, supporting artifacts, phases, vocabulary-driven display values, dashboard filters, and create/update payloads.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. Its source is [`openframe-frontend-core/src/types/design-doc.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/design-doc.ts).

## Purpose And Scope

Types Design Doc is a contract layer rather than a workflow engine. It describes the data exchanged by the product-hub server, data-access layer, dashboard, detail pages, editors, and participant work surfaces.

The module has four major responsibilities:

- Represent hydrated design-document rows and their related entities.
- Keep configurable business values data-driven through vocabulary rows.
- Separate read models from write payloads for documents, participants, links, media, and comments.
- Describe list filtering, readiness summaries, phase navigation, and dashboard statistics.

Readiness is derived from department sign-offs and open blocking comments. A lifecycle status is a separate person-selected state that can replace readiness on product surfaces while it is set. The type definitions expose both concepts without embedding the gate algorithm.

## Architectural Position

The module sits at the boundary between shared frontend types and product-hub behavior. It imports shared identity and content contracts, while the hub supplies vocabulary validation, readiness calculation, hydration, and persistence.

```mermaid
flowchart LR
    Hub["Product Hub"] --> Gate["Readiness Gate"]
    Hub --> Dal["Design Doc DAL"]
    Dal --> Types["Types Design Doc"]
    Types --> Employee["Employee Directory Types"]
    Types --> Department["Department Types"]
    Types --> Delivery["Delivery Item Types"]
    Types --> Roadmap["Roadmap Item Types"]
    Types --> Author["Entity Author Types"]
    Types --> Api["Dashboard And Editor Contracts"]
    Gate --> Dal
```

The module does not define HTTP handlers, database queries, authorization rules, or the readiness algorithm. Those behaviors consume these contracts. In particular, a participant's presence as a feature lead or assignee is not itself an authorization grant, and feature leads do not affect readiness.

## Domain Model

A `DesignDoc` is the aggregate root. It contains participant sections, document-level links and comments, completion information, optional viewer-specific open work, lifecycle state, readiness display data, and optional phase relationships.

```mermaid
flowchart TD
    Doc["Design Doc"] --> AuthorRef["DRI And Feature Leads"]
    Doc --> Participants["Department Participants"]
    Doc --> Links["Links"]
    Doc --> DocComments["Document Comments"]
    Doc --> Completion["Completion Summary"]
    Doc --> Lifecycle["Lifecycle Status"]
    Doc --> Readiness["Derived Readiness"]
    Doc --> Phase["Parent Or Phase Metadata"]
    Participants --> Assignee["Assignee"]
    Participants --> Tasks["ClickUp Tasks"]
    Participants --> Media["Media"]
    Participants --> SectionComments["Section Comments"]
    SectionComments --> Replies["Single-Level Replies"]
```

### Aggregate Root

`DesignDoc` contains the following identity and content fields:

- `id`, `title`, and `slug` identify the document.
- `tier` and `spec_mode` classify the document. `spec_mode` is descriptive and does not drive readiness.
- `summary` and `content` hold the overview and specification markdown.
- `author_id` and hydrated `author` identify the DRI.
- `created_at` and `updated_at` provide timestamps and the optimistic-concurrency token.
- `feature_leads` provides display-only engineering attribution.

Its related collections are hydrated for the consuming surface. `participants` carry department sign-off sections; `links` and `comments` provide document-level artifacts; `completion` summarizes gate inputs; and `my_open_work` is an optional viewer-specific projection.

### Department Participants

A `DesignDocParticipant` represents one department's section on a document. The section is keyed by `department_id`, references a hydrated `DepartmentRef`, and may have an `assignee` represented by the shared `EmployeeDirectoryRow` projection.

A participant contains:

- A vocabulary-backed `status`.
- Editable `content` and completion timestamp.
- Ordering and audit timestamps.
- Section-scoped ClickUp tasks, media, and threaded comments.

The model allows one person to own several department sections. It does not introduce a function enum: department identity is the foreign-key-backed organizational dimension.

### Comments And Threads

`DesignDocComment` supports both document-level and participant-scoped comments. Root comments have a `comment_type` and `status`; replies do not. A reply-to-reply is normalized by the DAL to the root, so the `replies` collection represents a single-level thread.

A root comment with a blocking type and an open status contributes to the readiness gate. `resolved_at` records resolution when applicable, while `author` is an optional hydrated person projection.

### Links, Tasks, And Media

The module distinguishes several artifact types:

- `DesignDocLink` stores document-level links, optional ClickUp task references, titles, ordering, and an optional hydrated `RoadmapItem`.
- `DesignDocClickUpTask` stores participant-scoped task references and may include a hydrated `DeliveryItem` from the mirror.
- `DesignDocMedia` stores participant-scoped media metadata and the media URL.

Hydration is intentionally optional. An absent `task` or `roadmap` property means the mirror has not supplied the referenced entity; it does not mean that the stored reference is invalid.

## Vocabulary-Driven Values

Enumerable design-document values are rows in `design_doc_vocabulary`, not literal unions in this package. `DesignDocVocabularyKind` is the structural vocabulary of value columns:

- `tier`
- `spec_mode`
- `participant_status`
- `comment_type`
- `comment_status`
- `link_type`
- `media_type`
- `lifecycle_status`
- `readiness`

The aliases such as `DesignDocTier`, `DesignDocReadiness`, and `DesignDocLifecycleStatus` are string types that document the intended vocabulary kind. They deliberately do not enumerate current values, allowing a vocabulary row to be added without rebuilding this package.

`DesignDocVocabularyOption` is the complete DAL and vocabulary API representation. It includes labels, badge color, description, ordering, activation state, claimed engine roles, and link-rendering metadata. `DesignDocLinkRender` is the intentionally code-owned capability vocabulary: `task`, `figma`, `claude`, and `link` identify renderer components to which a data row can bind.

`DesignDocVocabularyDisplay` is a compact resolved value for cards, lists, and detail surfaces that need a label and color without loading the complete vocabulary.

```mermaid
flowchart TD
    VocabularyTable["Vocabulary Table"] --> Option["Vocabulary Option"]
    Option --> Alias["Typed String Alias"]
    Option --> Display["Resolved Vocabulary Display"]
    Option --> Roles["Gate Capabilities"]
    Option --> Renderer["Link Renderer Capability"]
    Alias --> Domain["Design Doc And Child Rows"]
    Display --> Surface["Cards, Lists, And Detail Pages"]
```

The gate understands capability names such as completion and blocking behavior, while vocabulary rows claim those capabilities through `roles`. Engine rules therefore do not need to name individual status values.

## Readiness And Lifecycle

The model exposes two related but independent state systems:

1. **Readiness** is derived. Department sections and blocking comments determine the current readiness stage. `DesignDocCompletion` reports totals, completed sections, blocked sections, open blocking comments, a completion boolean, and the sections still waiting for action.
2. **Lifecycle status** is selected by a person. `lifecycle_status` can be null for an active document or contain a vocabulary-backed state such as postponed, shipped, or archived. `lifecycle_status_changed_at` and `lifecycle_status_changed_by` provide audit context.

When a lifecycle status is set, surfaces use it in place of readiness. Clearing it returns the document to its active, derived-readiness presentation. `DesignDocStats` counts only active documents, so lifecycle-managed documents do not inflate open-work metrics.

```mermaid
flowchart TD
    Sections["Participant Sign-Offs"] --> Gate["Derived Gate"]
    Comments["Open Blocking Comments"] --> Gate
    Gate --> Ready["Readiness Display"]
    Person["Person Sets Lifecycle"] --> Lifecycle["Lifecycle Display"]
    Lifecycle --> Surface["Surface Status"]
    Ready --> ActiveSurface["Active Surface Status"]
    ActiveSurface --> Surface
    Surface --> Stats["Active-Only Statistics"]
```

`DesignDocMyOpenWork` is a separate viewer projection. It identifies the participant sections and open delivery tasks still owed by the signed-in person; it is not part of the readiness calculation.

## Phase Relationships

A document may be a phase of another document through `parent_id` and `phase_order`. The relationship is one level deep: a phase cannot itself contain phases. The parent may expose ordered `phases`, a `phase_count`, and the `current_phase`, defined as the first phase that has not shipped.

`DesignDocPhaseParent` gives a phase enough parent context to render navigation. `DesignDocPhaseSummary` is the compact row used by parent pages, phase navigation, and list surfaces. Phase summaries preserve lifecycle and readiness displays, completion, ordering, and optional author identity.

```mermaid
flowchart LR
    Parent["Parent Design Doc"] --> PhaseOne["Phase 1"]
    Parent --> PhaseTwo["Phase 2"]
    Parent --> PhaseN["Phase N"]
    Parent --> Current["Current Phase"]
    PhaseOne --> Summary["Phase Summary"]
    PhaseTwo --> Summary
    PhaseN --> Summary
```

## Write Contracts

Write shapes intentionally differ from hydrated read models. They contain only fields accepted by the corresponding editor or route and use optional properties to distinguish omitted fields from explicit clearing.

### Document Creation

`CreateDesignDocData` is the wizard payload. It requires a title, slug, tier, participant assignments, and links. It optionally accepts specification mode, summary, content, DRI, feature leads, and phase placement.

Defaults are applied outside the type layer:

- `spec_mode` defaults to the vocabulary row claiming the default capability.
- `author_id` defaults to the caller.
- A participant's department may default from the assignee profile.
- A phase order may default to the next available order under the selected parent.

### Document Updates

`UpdateDesignDocData` is a partial document-level allowlist. Participants are deliberately excluded and move through their own route and payload. The payload can replace links and the complete feature-lead set, set or clear lifecycle status, change phase placement, and carry `expected_updated_at` for optimistic concurrency.

An omitted property leaves its current value unchanged. An explicit `null` clears nullable values such as content, author, lifecycle status, or parent placement. A stale `expected_updated_at` is expected to produce a conflict response in the consuming service.

### Participant Updates

`UpdateDesignDocParticipantData` updates section content, status, assignee, department, ClickUp tasks, and media. It also carries its own optimistic-concurrency token. `AddDesignDocParticipantData` and `CreateDesignDocParticipantInput` share the assignee-plus-optional-department shape used when adding sections.

### Comments And Artifacts

- `AddDesignDocCommentData` creates a root comment or reply. `comment_type` is required for roots and ignored for replies.
- `DesignDocLinkInput` supports URL links, ClickUp references, titles, and ordering.
- `DesignDocClickUpTaskInput` records a task ID and optional ordering.
- `DesignDocMediaInput` records media type, URL, optional descriptive fields, and ordering.

## List, Filter, And Statistics Contracts

`DesignDocFilters` describes dashboard query state:

- `lifecycle` selects active documents or one lifecycle vocabulary value.
- `ready` selects one derived readiness value.
- `spec_mode` accepts one or more comma-separated values on the wire.
- `search` performs text filtering.
- `mine: 'open'` limits results to the current viewer's open work.
- `parent` lists a parent's phases in phase order.
- `limit` and `offset` provide pagination.

`DesignDocReadyFilter` aliases a readiness vocabulary value. `DesignDocLifecycleFilter` deliberately permits the special `active` value in addition to lifecycle vocabulary values.

`DesignDocListResponse` returns documents, a total count, and server-computed facets. Each facet is calculated over the current scope while excluding its own filter, allowing filter controls to display meaningful counts for alternative selections. The response includes facets for specification mode, readiness, and lifecycle.

`DesignDocStats` is an active-document dashboard projection. It reports total active documents, counts by every readiness value including zeroes, documents waiting on the viewer, and open tasks waiting on the viewer.

```mermaid
flowchart TD
    Filters["Design Doc Filters"] --> Query["Dashboard Query"]
    Query --> Rows["Design Doc List"]
    Query --> Facets["Filter Facets"]
    Query --> Stats["Active-Only Statistics"]
    Rows --> Cards["List Cards"]
    Facets --> Controls["Filter Controls"]
    Stats --> Dashboard["Dashboard Summary"]
```

## Component Relationships

The module reuses shared contracts instead of redefining common entities:

| Relationship | Shared Type | Use In Types Design Doc |
|---|---|---|
| Person identity | `EmployeeDirectoryRow` | Participant assignees, authors, lifecycle actors, and comment authors |
| Department identity | `DepartmentRef` | Participant ownership and waiting-on-me summaries |
| Delivery task | `DeliveryItem` | Hydrated participant ClickUp tasks and viewer open work |
| Roadmap entity | `RoadmapItem` | Hydrated roadmap links |
| Author identity | `EntityAuthor` | Document and phase-summary authors |

This composition keeps identity, department, delivery, roadmap, and author projections consistent across frontend-core modules.

## Typical Data Flow

A normal detail-page flow is:

1. The hub reads the document and related rows through its DAL.
2. Vocabulary values are validated against the live vocabulary table.
3. Related people, departments, delivery tasks, and roadmap items are hydrated where mirrors contain them.
4. The gate derives completion and readiness from participant and comment data.
5. The hub resolves lifecycle and readiness into `DesignDocVocabularyDisplay` values.
6. The client renders the document, sections, artifacts, comments, phase controls, and viewer-specific open work.

```mermaid
sequenceDiagram
    participant Client as Client
    participant Hub as Product Hub
    participant Dal as Design Doc DAL
    participant Gate as Readiness Gate
    participant Mirrors as Entity Mirrors
    Client->>Hub: Request design doc
    Hub->>Dal: Load document and related rows
    Dal->>Mirrors: Hydrate people, tasks, and roadmap items
    Mirrors-->>Dal: Optional hydrated projections
    Dal-->>Hub: DesignDoc aggregate inputs
    Hub->>Gate: Derive completion and readiness
    Gate-->>Hub: Completion and readiness result
    Hub-->>Client: Hydrated DesignDoc response
```

## Invariants And Integration Notes

The type contracts imply several invariants that consuming code should preserve:

- Vocabulary-backed values must be validated at the edge and persisted with the database's vocabulary constraints.
- Root comments and replies have different semantic fields; replies should not be treated as independent blocking comments.
- Participant comments belong to their participant; document comments belong to the document.
- Feature leads are attribution only and do not grant rights or affect readiness.
- A document can have at most one phase parent and phases cannot nest.
- Optional hydrated properties indicate mirror availability, not necessarily missing source data.
- Update payloads must preserve omitted-versus-null semantics.
- `expected_updated_at` should be forwarded to the concurrency check whenever an editor seeds it.
- Active-only statistics must exclude documents with a lifecycle status.
- The list response's facet counts must exclude the facet's own filter, as documented by `DesignDocListResponse`.

## Maintenance Guidance

When extending the module:

1. Add new enumerable values to the vocabulary data source rather than adding literal members to an alias.
2. Add a new alias only when a new vocabulary kind needs a distinct semantic name.
3. Keep capability names and renderer bindings aligned with the hub's gate and rendering implementations.
4. Reuse shared person, department, delivery, roadmap, and author projections.
5. Keep hydrated read models separate from write payloads.
6. Update phase, lifecycle, readiness, and facet documentation when changing their semantics.
7. Treat changes to exported types as package API changes because the published frontend-core artifact is consumed by downstream applications.

## Summary

Types Design Doc provides the stable frontend contract for a vocabulary-driven product-hub design-document system. Its aggregate model connects department sign-offs, comments, tasks, media, roadmap links, lifecycle state, derived readiness, and one-level phase relationships. Its write and dashboard contracts preserve clear boundaries between editor operations, hydrated reads, filtering, and statistics while leaving validation and workflow decisions to the hub services that consume it.
