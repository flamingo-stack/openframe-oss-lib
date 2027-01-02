# Utils Source Grouping

The Utils Source Grouping module converts a flat list of chat source parts into the grouped citation chips rendered by the sources strip. It is a small, server-safe presentation utility: source records remain flat in the chat protocol, while grouping is derived only when the UI needs to display sources.

The module has one public model, `SourceGroup`, and four related operations:

- `groupsByTable` identifies whether a document type is normally returned to the model as a table-level search result.
- `recordCountLabel` creates the singular or plural count displayed on a grouped chip.
- `groupSourcesByTable` deduplicates and groups source rows while preserving first-seen order.
- `formatCitationIndices` turns cited row numbers into compact text such as `1-3, 7`.

[View the source implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/source-grouping.ts).

## Purpose and Scope

Chat answers receive source parts in reading order. Each part represents one record and can optionally carry the citation number assigned to it in the answer. The sources strip, however, presents a compact chip for each source table, such as `ClickUp Tasks (14 records)`.

Utils Source Grouping owns that transformation. It deliberately does not alter the underlying chat message, fetch records, render React components, or call browser APIs. Its output is a collection of `SourceGroup` values that a hub or other presentation layer can render.

The module also separates two related but different concepts:

1. **Model grouping**: whether the server gives the model a table search result or a whole document. This is exposed by `groupsByTable`.
2. **Strip grouping**: whether source rows appear together in one visual chip. `groupSourcesByTable` groups every source with a recognized table, including whole-document types.

That distinction prevents the strip from accidentally inheriting server-side retrieval semantics.

## Architecture Overview

```mermaid
flowchart LR
    ChatMessage["Chat message source parts"] --> SourceRows["SourceRow values"]
    SourceRows --> RecordHref["parseRecordHref"]
    RecordHref --> DocumentType["Document type"]
    DocumentType --> TableMap["defaultTableIdForDocumentType"]
    TableMap --> Grouping["groupSourcesByTable"]
    Grouping --> SourceGroups["SourceGroup values"]
    SourceGroups --> SourcesStrip["Sources strip"]
    TableMap --> Labels["getSourceLabel"]
    Labels --> SourceGroups
```

The implementation depends on three collaborators:

- `ChatSourcePart` supplies the source-part shape from the chat protocol.
- `parseRecordHref` extracts the record identity and document type from a source URI.
- `defaultTableIdForDocumentType` maps a document type to the table represented in the strip.
- `getSourceLabel` supplies the human-readable table name used in grouped labels.

Only the final grouping result is presentation-oriented. URI parsing and document-type mapping remain delegated to the chat protocol and source-icon utilities.

## Public Data Model

### SourceRow

`SourceRow` extends `ChatSourcePart` with an optional `number` field. The number is the citation index assigned to the source in the answer. Grouping preserves this value so a citation such as `[3]` continues to resolve against the correct row after several rows are displayed under one chip.

### SourceGroup

A `SourceGroup` represents one sources-strip chip:

| Field | Meaning |
| --- | --- |
| `key` | The `sourceId` of the first row in the group. It is unique within the strip input after deduplication. |
| `tableId` | The table inferred from the row URI, or `null` when the row has no recognized table. |
| `label` | The chip text. Table-backed groups receive a source label and record count; table-less rows use their title or identifier. |
| `rows` | The source rows represented by the chip, retaining their original order and citation numbers. |

A table-less row is represented as its own group. It is never merged with another table-less row, because there is no stable table identity by which to establish that they belong together.

## Document-Type Semantics

The module defines three document-table types:

- `markdown` for product documentation
- `data_room_doc` for data-room documents
- `policy_doc` for company policies

These types are whole documents with their own viewers and carry an in-application path. `groupsByTable` returns `false` for them because the server reads them as complete documents instead of folding them into one table search result.

For every other document type, including an unknown or newly introduced type, `groupsByTable` returns `true`. This default reflects the server-side rule that rows of a knowledge table are normally supplied to the model as one table result unless the type is explicitly designated as a whole document.

This function does not decide how the strip is drawn. `groupSourcesByTable` still creates one chip per recognized table for all source types, including the three whole-document types.

## Grouping Algorithm

`groupSourcesByTable` performs a single ordered pass over the input and then a label-normalization pass.

### Ordered Pass

For each source row, the function:

1. Skips the row if its `sourceId` has already been seen.
2. Parses the source URI with `parseRecordHref`.
3. Maps the parsed document type to a table ID.
4. Appends the row to an existing table group when that table has already appeared.
5. Otherwise creates a new group using the first row's source ID as the group key.
6. Adds the new group to the output in its first-occurrence position.

A row whose URI cannot be parsed, or whose type maps to no table, has no table group. Its label is selected from the first available value in this order:

1. `source.title`
2. The parsed record ID
3. The original `sourceId`

### Label Pass

After all rows have been collected, each table-backed group is relabeled as:

```text
<source label> (<count> record|records)
```

The source label comes from `getSourceLabel`, and `recordCountLabel` handles the singular and plural forms. Table-less groups keep the fallback label selected during creation.

### Ordering and Deduplication Guarantees

The algorithm provides the following guarantees:

- The first occurrence of each `sourceId` wins.
- Duplicate source IDs do not inflate record counts.
- Groups appear in the order their tables first appear in the input.
- Rows inside a group retain input order.
- Citation numbers remain attached to their original rows.
- A table with one row is still represented as a table chip with `(1 record)`.
- Rows without a table are standalone groups.

The implementation uses a `Map` for table groups and a `Set` for source IDs, so grouping is linear in the number of input rows, excluding the cost of URI parsing and table-label lookup.

## Citation Formatting

`formatCitationIndices` converts a list of citation numbers into compact, readable text:

1. Duplicate indices are removed.
2. The remaining indices are sorted numerically.
3. Consecutive runs are collapsed into a range.
4. Separate runs are joined with `, `.

Examples:

| Input | Output |
| --- | --- |
| `[3]` | `3` |
| `[3, 1, 2]` | `1-3` |
| `[1, 2, 4, 7, 8]` | `1-2, 4, 7-8` |
| `[4, 4, 5]` | `4-5` |
| `[]` | an empty string |

The function does not validate whether indices are positive or correspond to an existing source row. That responsibility belongs to the caller that collects citation references.

## End-to-End Data Flow

```mermaid
flowchart TD
    Input["Flat source rows"] --> Deduplicate{{"Source ID already seen?"}}
    Deduplicate -->|"Yes"| Skip["Skip duplicate row"]
    Deduplicate -->|"No"| Parse["Parse source URI"]
    Parse --> MapTable["Resolve document type to table"]
    MapTable --> Existing{{"Table group exists?"}}
    Existing -->|"Yes"| Append["Append row to group"]
    Existing -->|"No"| Create["Create group at first occurrence"]
    Append --> More{{"More rows?"}}
    Create --> More
    Skip --> More
    More -->|"Yes"| Deduplicate
    More -->|"No"| Relabel["Apply source labels and record counts"]
    Relabel --> Output["Ordered SourceGroup list"]
```

## Component Interaction

```mermaid
sequenceDiagram
    participant Hub as Sources hub
    participant Grouping as Utils Source Grouping
    participant Parser as Record link parser
    participant Icons as Source table utilities
    Hub->>Grouping: groupSourcesByTable(sourceRows)
    loop Each unique source row
        Grouping->>Parser: parseRecordHref(sourceId)
        Parser-->>Grouping: record type and ID
        Grouping->>Icons: defaultTableIdForDocumentType(type)
        Icons-->>Grouping: table ID or null
    end
    loop Each table-backed group
        Grouping->>Icons: getSourceLabel(tableId)
        Icons-->>Grouping: display label
    end
    Grouping-->>Hub: ordered SourceGroup list
    Hub->>Grouping: formatCitationIndices(indices)
    Grouping-->>Hub: compact citation text
```

## Representative Behavior

Consider source rows with the following logical values:

```typescript
const rows = [
  { sourceId: "clickup-task-1", title: "Task One", number: 1 },
  { sourceId: "clickup-task-2", title: "Task Two", number: 2 },
  { sourceId: "clickup-task-1", title: "Task One", number: 1 },
  { sourceId: "policy-document-9", title: "Security Policy", number: 4 },
];
```

After URI parsing and table mapping, the first two rows belong to one table group, the repeated task is discarded, and the policy document remains a group for its own table. The result conceptually resembles:

```text
ClickUp Tasks (2 records): [Task One, Task Two]
Company Policies (1 record): [Security Policy]
```

The exact labels depend on the table IDs returned by `defaultTableIdForDocumentType` and the text returned by `getSourceLabel`.

## Runtime and Integration Characteristics

### Server Safety

The module imports types and pure utilities only. It does not depend on React, browser storage, DOM APIs, or network access. It can therefore be used by server-rendered hubs and other non-browser consumers without an environment shim.

### Presentation Boundary

The module owns source grouping, but not source rendering. A consumer is responsible for:

- Rendering each `SourceGroup`.
- Deciding how each row opens or previews its record.
- Collecting the citation indices associated with a group.
- Calling `formatCitationIndices` when compact citation text is needed.
- Passing document paths to the host composer or document viewer where applicable.

### Source Identity

The deduplication key is `sourceId`, not title, table, or record ID extracted separately. Two distinct source IDs are therefore retained even if they happen to share a title, while the same source ID is retained only once.

## Edge Cases and Maintenance Notes

- **Missing URI**: `parseRecordHref` produces no record, so the row becomes a standalone group labeled by title or raw source ID.
- **Unmapped document type**: the row has no table ID and is not merged with other rows.
- **Missing title**: the fallback record ID is preferred when the URI is parseable.
- **Duplicate citation indices**: `formatCitationIndices` removes duplicates before building ranges.
- **Unordered citation indices**: numeric sorting makes output deterministic.
- **Empty citation list**: the formatter returns an empty string.
- **Unknown document types**: `groupsByTable` treats them as table-grouped unless they are added to `DOC_TABLE_TYPES`.
- **Changing document-table policy**: update `DOC_TABLE_TYPES` and its producer-side contract together. The list is intentionally centralized so server behavior and strip expectations can be tested against one source of truth.
- **Changing source labels**: table labels are delegated to `getSourceLabel`; grouping logic should not duplicate that mapping.

## Testing Focus

Tests for this module should emphasize observable contracts rather than implementation details:

1. Whole-document types return `false` from `groupsByTable`.
2. Non-document types return `true` from `groupsByTable`.
3. Duplicate source IDs are removed while the first row is retained.
4. Rows sharing a table are grouped, including a group containing only one row.
5. Table-less rows remain separate and use the documented label fallback.
6. Group and row order follow first appearance in the input.
7. Citation numbers survive grouping.
8. Singular and plural record labels are correct.
9. Citation indices are deduplicated, sorted, and compressed into ranges.
10. Empty citation input produces an empty string.

## Relationship to the Frontend Core Package

Utils Source Grouping is part of the `@flamingo-stack/openframe-frontend-core` package. It supports chat source presentation alongside the chat protocol and source-icon utilities, while remaining independent from the React components that render the final strip. Consumers should treat `SourceGroup`, `SourceRow`, `groupSourcesByTable`, and `formatCitationIndices` as the stable integration surface and avoid reproducing grouping rules inside individual UI components.
