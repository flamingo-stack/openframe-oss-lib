# Utils Source Grouping

The Utils Source Grouping module converts flat chat citation sources into ordered, presentation-ready groups. It is the single owner of the source-strip grouping behavior: sources that resolve to the same table become one chip, while sources without a recognized table remain independent. The module also defines the distinction between server-side search-result grouping and client-side citation presentation.

The implementation is server-safe. It contains no React dependencies and does not access browser APIs, so it can be imported by both rendering code and server-side composition code.

## Module Scope

The module is implemented in `openframe-frontend-core/src/utils/source-grouping.ts` and exposes:

- `DOC_TABLE_TYPES`, the document types treated as complete documents by server-side retrieval.
- `groupsByTable`, the server-side retrieval policy predicate.
- `recordCountLabel`, the singular and plural count formatter.
- `SourceRow`, a source part with an optional citation number.
- `SourceGroup`, the grouped source-strip contract.
- `groupSourcesByTable`, the ordered grouping and de-duplication operation.
- `formatCitationIndices`, the compact citation-number formatter.

## Architectural Role

Utils Source Grouping sits between the chat protocol and source-strip presentation. It does not fetch records, resolve links, render UI, or decide which records the model retrieves. Instead, it derives table identity from each source URI and produces a stable view model for the caller.

```mermaid
flowchart LR
    ChatParts["Flat Chat Source Parts"] --> Grouping["Utils Source Grouping"]
    RecordLink["Record Link Parser"] --> Grouping
    SourceIcons["Source Table Mapping and Labels"] --> Grouping
    Grouping --> SourceStrip["Source Strip Chips"]
    Grouping --> CitationText["Compact Citation Text"]
    Grouping --> ServerPolicy["Server Retrieval Policy"]
```

### Dependency Boundaries

The module depends on three contracts:

1. `ChatSourcePart` from the chat protocol, which supplies the source shape. The type is a union of URL and document source parts.
2. `parseRecordHref`, which recognizes record-link URIs and returns a document type and record identifier when the URI is valid.
3. `defaultTableIdForDocumentType` and `getSourceLabel`, which map document types to table identifiers and human-readable table labels.

The module owns the grouping policy after those dependencies provide the source and table facts. In particular, it does not duplicate document-type-to-table mappings or source labels.

## Core Data Model

### Source Row

`SourceRow` extends `ChatSourcePart` with an optional `number` field. The number is the citation index assigned when a source is referenced in an answer. Grouping preserves that number so a citation such as `[3]` can still resolve to the correct row after several rows are placed in one group.

### Source Group

Each `SourceGroup` contains:

| Field | Meaning |
| --- | --- |
| `key` | The first source URI in the group. For a table group, this is the first row that introduced the table. |
| `tableId` | The resolved table identifier, or `null` for a table-less source. |
| `label` | A table label with a record count, or the source's own title or identifier when no table exists. |
| `rows` | The de-duplicated source rows represented by the group. |

A table group therefore represents a presentation unit, not a replacement for the individual source rows. The rows remain available for citation resolution and per-row interactions.

## Document-Type Policy

`DOC_TABLE_TYPES` contains `markdown`, `data_room_doc`, and `policy_doc`. These types represent complete documents with their own viewers and in-app paths. They are not folded into one server-side citation search result.

`groupsByTable` returns the inverse of that document policy:

- It returns `false` for the three complete-document types.
- It returns `true` for every other type, including `null`, `undefined`, and unknown strings.

This policy belongs to server-side retrieval semantics. It is intentionally different from `groupSourcesByTable`, which still renders one chip per table for all sources, including complete documents.

```mermaid
flowchart TD
    InputType["Document Type"] --> DocumentCheck{"Complete Document Type?"}
    DocumentCheck -->|"markdown, data_room_doc, policy_doc"| FullDocument["Read as a Complete Document"]
    DocumentCheck -->|"Other, null, or undefined"| TableResult["Group Server Result by Table"]
    FullDocument --> Strip["Source Strip Still Uses One Chip per Table"]
    TableResult --> Strip
```

## Grouping Algorithm

`groupSourcesByTable` accepts a readonly sequence of source rows and returns an array of source groups. Its behavior is deterministic and follows the input order.

1. Maintain a set of source identifiers already seen.
2. Skip any later row whose `sourceId` has already appeared.
3. Parse the source identifier as a record link.
4. Map the parsed document type to a table identifier.
5. If the table has already appeared, append the row to that table's group.
6. Otherwise, create a group at the current position and remember the table.
7. After all rows are processed, assign table groups a source label and record-count suffix.

The first occurrence wins twice: it determines whether a source is retained, and it determines where its table group appears in the output. This preserves reading order for cited sources while still consolidating records from the same table.

```mermaid
flowchart TD
    Start["Read Next Source Row"] --> SeenCheck{"Source ID Already Seen?"}
    SeenCheck -->|"Yes"| Next["Skip Row"]
    SeenCheck -->|"No"| MarkSeen["Remember Source ID"]
    MarkSeen --> Parse["Parse Record URI"]
    Parse --> TableMap["Resolve Table ID"]
    TableMap --> ExistingCheck{"Existing Table Group?"}
    ExistingCheck -->|"Yes"| Append["Append Row to Group"]
    ExistingCheck -->|"No"| Create["Create Group at Current Position"]
    Append --> More{"More Rows?"}
    Create --> More
    Next --> More
    More -->|"Yes"| Start
    More -->|"No"| Relabel["Apply Table Label and Record Count"]
    Relabel --> Done["Return Ordered Groups"]
```

### Table-Backed Sources

A source becomes table-backed only when both conditions hold:

- `parseRecordHref(source.sourceId)` recognizes the source identifier as a valid record link.
- `defaultTableIdForDocumentType` returns a non-null table identifier for the parsed document type.

Multiple records with the same table identifier share one group. A single record still becomes a group of that table, so the output contract does not change between one and many records.

Table labels use the source-icons mapping and the shared count formatter. For example, a table label is shaped like `Blog posts (37 records)` or `Blog posts (1 record)`.

### Table-Less Sources

If the source URI cannot be parsed or its document type does not map to a table, the source is placed in its own group. Its label is selected in this order:

1. `source.title`, when present.
2. The parsed record identifier, when the URI is valid but table-less.
3. The raw `source.sourceId` as a final fallback.

Table-less groups are never merged with one another, even if their labels happen to match.

## Citation Formatting

`formatCitationIndices` converts citation numbers into compact text:

- It removes duplicates.
- It sorts numbers in ascending order.
- It folds consecutive runs into ranges.
- It separates independent values with commas.

For example, the numbers `7`, `3`, `2`, `3`, `1`, and `9` become `1-3, 7, 9`.

The function formats indices only; it does not validate whether an index corresponds to a row. Citation ownership is established by the caller from the rows in each `SourceGroup`.

```mermaid
flowchart LR
    Indices["Citation Indices"] --> Unique["Remove Duplicates"]
    Unique --> Sort["Sort Ascending"]
    Sort --> Runs["Collapse Consecutive Runs"]
    Runs --> Text["1-3, 7, 9"]
```

## Component Interaction

The normal interaction sequence starts with flat source parts attached to a chat message. The grouping utility derives table identity from each source's record URI and uses source-icons metadata for the final label. The source strip can then render one chip per group while retaining individual rows for menus, links, and citation navigation.

```mermaid
sequenceDiagram
    participant Msg as Chat Message
    participant Grouping as Utils Source Grouping
    participant LinkParser as Record Link Parser
    participant IconMap as Source Icons
    participant Strip as Source Strip
    Msg->>Grouping: Provide flat source rows
    Grouping->>LinkParser: Parse each source identifier
    LinkParser-->>Grouping: Document type and record ID, or no match
    Grouping->>IconMap: Resolve table ID and display label
    IconMap-->>Grouping: Table metadata
    Grouping-->>Strip: Return ordered source groups
    Strip->>Grouping: Format grouped citation indices when needed
    Grouping-->>Strip: Return compact citation text
```

## Invariants

The implementation maintains several invariants that callers can rely on:

- Every retained `sourceId` appears exactly once across the returned rows.
- The first retained occurrence determines group order and group `key`.
- Rows from one recognized table share one group.
- A source without a recognized table has a group containing only itself.
- Row citation numbers are not changed during grouping.
- Table labels always include the current number of rows and use correct singular or plural grammar.
- The input array is treated as readonly and is not mutated.
- The output order is stable for a stable input order.

## Usage Pattern

A caller should pass source rows directly to `groupSourcesByTable`, then use each group's `rows` for row-level actions and the group's `label` for chip-level presentation.

```typescript
const groups = groupSourcesByTable(sourceRows);

for (const group of groups) {
  const citedIndices = group.rows
    .map((row) => row.number)
    .filter((number): number is number => number !== undefined);

  const citationText = formatCitationIndices(citedIndices);
  renderChip(group.label, citationText, group.rows);
}
```

The utility does not prescribe a rendering framework. A server-side caller can use the same functions because the module has no browser or React runtime requirements.

## Operational Considerations

### Unknown Document Types

Unknown document types do not throw. If the source is a valid record link but the type has no table mapping, the source becomes a table-less, standalone group. This makes the utility forward-compatible with source types that have not yet been added to the source-icons mapping.

### Malformed Source Identifiers

Malformed or non-record source identifiers are also handled without exceptions. The source remains visible using its title or raw identifier. This preserves source-strip observability even when a producer sends a URI outside the record-link scheme.

### Duplicate Sources

Deduplication is based on the complete `sourceId`, not on table, title, or record identifier extracted from the URI. Two distinct source identifiers can therefore remain separate rows even when they resolve to the same record-like identity through different representations.

### Document-Table Consistency

The `DOC_TABLE_TYPES` list is a protocol-sensitive contract. Producers and tests should keep it aligned with the document-table configuration, because changing it affects `groupsByTable` retrieval semantics while `groupSourcesByTable` continues to apply its presentation rule independently.

## Testing Guidance

Tests for this module should cover:

- One source producing one table group.
- Multiple records from one table producing one ordered group.
- Records from multiple tables preserving first-seen table order.
- Duplicate `sourceId` values retaining only the first row.
- A malformed URI using title and then raw URI fallback labels.
- A valid but unmapped document type remaining standalone.
- Singular and plural record-count labels.
- Complete-document types returning `false` from `groupsByTable`.
- Other, missing, and unknown document types returning `true` from `groupsByTable`.
- Citation indices being de-duplicated, sorted, and range-compressed.
- Rows retaining their original citation numbers after grouping.

## Summary

Utils Source Grouping establishes the boundary between source data and source presentation. It preserves flat citation rows, derives table identity from canonical record links, groups recognized tables in first-seen order, isolates table-less sources, and formats citation references compactly. Its separate server-side document policy ensures complete documents are retrieved correctly without changing the source-strip's consistent one-chip-per-table presentation model.
