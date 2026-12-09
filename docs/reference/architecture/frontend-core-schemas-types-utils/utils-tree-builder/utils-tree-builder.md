# Utils Tree Builder

The Utils Tree Builder module provides the shared, generic utilities used to turn flat document records into consistently ordered hierarchical trees. It is designed for document-source data access layers that need to expose folders and files through a common tree representation while allowing each caller to preserve domain-specific fields.

The module is part of the frontend utility layer of OpenFrame OSS Library. Its implementation is available in [`openframe-frontend-core/src/utils/tree-builder.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/tree-builder.ts).

## Purpose and Scope

Utils Tree Builder addresses three related concerns:

- Defining the minimum shape required for tree nodes.
- Converting document names into readable display labels.
- Building and recursively sorting a tree from flat records.

The tree builder does not load documents, normalize storage paths, fetch content, or impose a document persistence model. Callers provide the mapping and path-resolution functions required for their data source.

## Architecture Overview

The module is intentionally small and functional. `TreeNodeBase` defines the shared contract, `formatDocName` handles presentation naming, `sortTreeChildren` establishes deterministic ordering, and `buildDocumentTree` coordinates node creation, parent resolution, and sorting.

```mermaid
flowchart LR
    Records["Flat document records"] --> Mapper["mapFn: create tree nodes"]
    Records --> ParentResolver["getParentPath: resolve parent"]
    Records --> PathResolver["getPath: resolve unique path"]
    Mapper --> NodeMap["Path-to-node map"]
    PathResolver --> NodeMap
    NodeMap --> Hierarchy["Attach parent and child nodes"]
    ParentResolver --> Hierarchy
    Hierarchy --> Sorter["sortTreeChildren"]
    Sorter --> Tree["Ordered hierarchical tree"]
    Names["Document names"] --> Formatter["formatDocName"]
    Formatter --> Labels["Display labels"]
```

## Core Components

### TreeNodeBase

`TreeNodeBase` is the base interface that all tree nodes must satisfy. Consumers can extend it with metadata such as document identifiers, URLs, permissions, source information, or content status.

| Property | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable identifier for the node. |
| `name` | `string` | Node name used for display and sorting. |
| `path` | `string` | Path associated with the node. |
| `type` | `'file' \| 'folder'` | Determines hierarchy behavior and ordering. |
| `sortOrder` | `number` or undefined | Optional explicit ordering within the node's group. |
| `children` | `TreeNodeBase[]` or undefined | Optional child nodes, normally present on folders after tree construction. |

The interface is generic in practice: `buildDocumentTree` accepts a node type that extends `TreeNodeBase`, so additional fields survive mapping and sorting without being discarded.

### formatDocName

`formatDocName(name: string): string` converts a stored document name into a display-oriented label.

Its behavior is:

1. Remove a trailing `.md` extension.
2. Convert `readme` and `readme.md`, regardless of case, to `README`.
3. Capitalize the first character of all other names.
4. Replace hyphens with spaces.

Examples:

| Input | Output |
| --- | --- |
| `getting-started.md` | `Getting started` |
| `readme.md` | `README` |
| `README` | `README` |
| `api-reference` | `Api reference` |

The function only replaces hyphens and does not transform underscores, internal capitalization, or word casing beyond the first character. This keeps the utility predictable and leaves richer naming rules to the caller when needed.

### sortTreeChildren

`sortTreeChildren<TNode extends TreeNodeBase>(nodes: TNode[]): TNode[]` sorts a node array in place and recursively sorts the children of every folder.

The precedence rules are applied in this order:

1. A node named `README` or `README.md`, case-insensitively, comes first.
2. Folders come before files.
3. Nodes with lower `sortOrder` values come first. An absent value behaves like positive infinity.
4. Remaining ties are resolved alphabetically using `localeCompare` with base sensitivity.

Because sorting is recursive, the result is deterministic at every level of the returned tree. The function returns the same array reference it receives, and folder `children` arrays can also be reordered in place.

### buildDocumentTree

`buildDocumentTree<TNode extends TreeNodeBase, TDoc>(...)` is the main orchestration function. It accepts flat source records and four caller-supplied functions:

| Argument | Signature | Responsibility |
| --- | --- | --- |
| `docs` | `TDoc[]` | Flat records to convert. |
| `mapFn` | `(doc: TDoc) => TNode` | Maps a record to an extended tree node. |
| `getParentPath` | `(doc: TDoc) => string \| null` | Provides an explicit parent path, or no parent path. |
| `getPath` | `(doc: TDoc) => string` | Provides the exact key used to identify the record and its parent. |

The result is a sorted array of root nodes. The function does not require callers to pre-seed folder `children` arrays; those arrays are initialized lazily when a child is attached.

## Tree Construction Process

The implementation uses a three-stage construction process. The first stage creates all nodes and indexes them by path. The second stage resolves each record's parent and attaches the node or promotes it to the root. The final stage recursively sorts the roots and descendants.

```mermaid
flowchart TD
    Start["Start with flat records"] --> Create["Map each record to a node"]
    Create --> Index["Index node by getPath(record)"]
    Index --> Attach["Resolve parent for each record"]
    Attach --> Explicit{{"Explicit parent path available?"}}
    Explicit -->|"Yes"| UseExplicit["Use getParentPath(record)"]
    Explicit -->|"No"| Derive["Derive parent from the last path slash"]
    UseExplicit --> Lookup["Look up parent in node map"]
    Derive --> Lookup
    Lookup --> Found{{"Parent exists?"}}
    Found -->|"Yes"| Child["Initialize children and attach node"]
    Found -->|"No"| Root["Add node to root nodes"]
    Child --> More{{"More records?"}}
    Root --> More
    More -->|"Yes"| Attach
    More -->|"No"| Sort["Recursively sort roots and descendants"]
    Sort --> Finish["Return ordered tree"]
```

### Parent Resolution

Parent resolution follows a deliberate fallback strategy:

- If `getParentPath` returns a path, that path is used.
- If it returns `null`, the builder derives a parent by removing the final path segment when the node path contains a slash after its first character.
- If no parent path can be resolved, the node becomes a root.
- If a parent path is resolved but no matching node exists, the node also becomes a root rather than being discarded.

This behavior makes the builder tolerant of incomplete source data. An orphaned document remains visible at the top level instead of disappearing from the result.

### Missing-Node Guard

The node map is populated and read using `getPath`. Under normal deterministic behavior, every second-pass lookup succeeds. The implementation still guards against a missing node. If a non-deterministic `getPath` implementation produces a different key during the second pass, that record is skipped instead of causing an exception or corrupting the complete tree.

## Data Flow and Invariants

The following invariants describe the output expected by consumers:

- Every successfully mapped record has at most one node entry for its exact path.
- A duplicate path replaces the earlier node in the map because the map key is unique.
- Each attached node is placed under one resolved parent or in the root collection.
- Folder children are initialized only when needed.
- The final result is sorted recursively according to the same ordering rules.
- Node-specific fields supplied by `mapFn` are preserved.

```mermaid
sequenceDiagram
    participant Source as Flat Source
    participant Builder as Tree Builder
    participant Map as Node Map
    participant Parent as Parent Resolver
    participant Sort as Tree Sorter
    Source->>Builder: Provide records and callbacks
    Builder->>Map: Store mapped node by exact path
    loop For each record
        Builder->>Parent: Resolve explicit or derived parent
        Parent-->>Builder: Parent path or no parent
        Builder->>Map: Find parent node
        Map-->>Builder: Parent node or no match
        Builder->>Builder: Attach child or retain as root
    end
    Builder->>Sort: Sort roots recursively
    Sort-->>Builder: Ordered tree
    Builder-->>Source: Return root nodes
```

## Ordering Semantics

Ordering is intentionally presentation-friendly:

| Priority | Rule | Effect |
| --- | --- | --- |
| 1 | README detection | README is the first entry in its sibling group. |
| 2 | Node type | Folders precede files. |
| 3 | Explicit order | Lower `sortOrder` values precede higher values. |
| 4 | Name | Names are compared alphabetically without case sensitivity. |

README precedence is evaluated before folder precedence. Therefore, a README file is placed before a folder in the same sibling group. The comparison uses `name`, not `path`, and recognizes only the exact names `readme` and `readme.md` after case normalization.

## Generic Extension Pattern

A caller can add source-specific fields while still using the shared builder. The mapping function is responsible for selecting the node type and populating the base properties.

```typescript
interface DocumentRecord {
  id: string;
  path: string;
  title: string;
  kind: 'file' | 'folder';
  order?: number;
  source: string;
}

interface DocumentTreeNode extends TreeNodeBase {
  source: string;
}

const tree = buildDocumentTree<DocumentTreeNode, DocumentRecord>(
  records,
  (record) => ({
    id: record.id,
    name: formatDocName(record.title),
    path: record.path,
    type: record.kind,
    sortOrder: record.order,
    source: record.source,
  }),
  (record) => {
    const separator = record.path.lastIndexOf('/');
    return separator > 0 ? record.path.slice(0, separator) : null;
  },
  (record) => record.path,
);
```

In a real integration, the caller should ensure that the path returned by `getParentPath` uses the same normalization and key format as `getPath`. A mismatch makes an otherwise valid parent appear absent and promotes the child to the root.

## Complexity and Mutation Behavior

For `n` records, node creation and parent attachment are expected to be O(n) with a `Map` lookup for each record. Sorting contributes the usual cost of sorting each sibling group; across the complete tree, the total sorting cost is bounded by the sum of the costs of all sibling groups. Recursion adds one stack frame per folder depth.

The utilities mutate supplied arrays:

- `sortTreeChildren` sorts its `nodes` argument in place.
- `buildDocumentTree` creates and attaches child arrays on mapped folder nodes.
- The returned root array is the same root collection managed by the builder and is sorted before return.

Callers that require immutable input should map or clone their source structures before invoking sorting utilities. The source `docs` array is iterated but not reordered by the builder.

## Error Handling and Edge Cases

### Empty Input

An empty `docs` array produces an empty root array. No special initialization is required by the caller.

### Orphaned Records

A record whose parent path cannot be found is retained as a root node. This is useful for partial document collections and prevents silent data loss.

### Root Paths

Records with no explicit parent and no usable slash-derived parent become roots. A slash at index zero is not treated as a valid derived parent boundary.

### Duplicate Paths

When two records return the same key from `getPath`, the later mapped node overwrites the earlier node in the internal map. Consumers should provide unique paths when every record must be represented.

### Empty or Unusual Names

`formatDocName` assumes a string input. For an empty string, capitalization leaves the result empty. It does not trim whitespace or sanitize path separators, so validation belongs at the source boundary.

### Cyclic Source Relationships

The builder does not detect cycles explicitly. A source that represents a cyclic parent relationship can produce nodes attached in a way that is unsuitable for tree traversal. Parent-path validation should therefore occur before construction when cycles are possible.

## Integration Guidance

Use Utils Tree Builder when a data source has flat records and needs a navigable hierarchy. A typical integration should:

1. Define a node type extending `TreeNodeBase`.
2. Normalize paths before returning them from `getPath` and `getParentPath`.
3. Map source records without mutating the source collection.
4. Decide whether README naming should be applied during mapping with `formatDocName`.
5. Provide `sortOrder` only when the source has an intentional ordering field.
6. Treat root-level orphan nodes as an expected fallback, or validate them after construction if the source requires strict containment.

The builder is especially appropriate for multiple document-source DALs because source-specific record shapes remain outside the utility while hierarchy and ordering behavior remain shared.

## Maintenance Considerations

Changes to ordering rules affect every consumer that renders a tree. In particular, changing README detection, folder precedence, path fallback, or mutation behavior can alter navigation and document presentation across data sources. Keep the base interface backward-compatible when possible, and preserve generic node fields when extending the builder.

When adding a new source integration, test at least these cases:

- A root file and a root folder.
- A README alongside folders and files.
- Explicit and derived parent paths.
- A missing parent.
- Nested folders requiring recursive sorting.
- Duplicate paths and non-deterministic path callbacks.
- Nodes with and without `sortOrder`.

## Summary

Utils Tree Builder centralizes the mechanics of document-tree construction without coupling the library to a particular storage backend. `TreeNodeBase` provides the extensible node contract, `formatDocName` provides consistent labels, `sortTreeChildren` provides recursive presentation ordering, and `buildDocumentTree` turns flat records into a resilient hierarchy with predictable orphan handling.
