# Utils Tree Builder

The Utils Tree Builder module provides shared, generic utilities for converting flat document records into consistently ordered hierarchical trees. It is implemented in TypeScript and is intended for document-source data-access layers that need to expose folders and files through a common tree model.

The module is small but foundational: it separates record mapping, parent-path resolution, hierarchy construction, display-name formatting, and recursive ordering. Consumers can extend the base node shape with domain-specific metadata without changing the tree-building algorithm.

Source: [tree-builder.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/tree-builder.ts)

## Module Responsibilities

The Utils Tree Builder module is responsible for:

- Defining the minimum node contract through `TreeNodeBase`.
- Converting document filenames into readable display names with `formatDocName`.
- Ordering siblings consistently with `sortTreeChildren`.
- Building a hierarchy from flat records with `buildDocumentTree`.
- Preserving consumer-specific fields through generic type parameters.
- Handling missing parents as root-level nodes instead of silently discarding records.

It does not fetch documents, persist trees, read a filesystem, or render a user interface. Those concerns remain with the document-source DALs and frontend components that consume the resulting tree.

## Architectural Position

The module sits between flat document data and tree-oriented consumers. A caller supplies the source records and three callbacks: one to map a record to a node, one to identify its parent path, and one to identify its own path.

```mermaid
flowchart LR
    SourceRecords["Flat Document Records"] --> Mapping["Consumer mapFn"]
    Mapping --> TreeBuilder["Utils Tree Builder"]
    ParentResolver["Consumer getParentPath"] --> TreeBuilder
    PathResolver["Consumer getPath"] --> TreeBuilder
    TreeBuilder --> OrderedTree["Ordered Document Tree"]
    OrderedTree --> Consumers["Document Navigation and Rendering"]
```

The module is reusable across the document-source DALs described by the source comments, including OpenFrame documentation and data-room documentation. The callbacks keep source-specific record formats outside the utility.

## Core Data Model

### TreeNodeBase

`TreeNodeBase` is the minimum interface required by the tree algorithms:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable identifier for the node. |
| `name` | `string` | Display or source name used for ordering and display-name detection. |
| `path` | `string` | Node path, normally corresponding to the key returned by `getPath`. |
| `type` | `'file' \| 'folder'` | Determines hierarchy behavior and folder-before-file ordering. |
| `sortOrder` | `number \| undefined` | Optional explicit order within an otherwise equivalent group. |
| `children` | `TreeNodeBase[] \| undefined` | Optional child nodes, normally populated for folders. |

Consumers can extend this interface with fields such as document metadata, permissions, source identifiers, or URLs. The generic constraints in `sortTreeChildren` and `buildDocumentTree` ensure the additional fields remain attached to each node.

```typescript
interface CustomDocumentNode extends TreeNodeBase {
  sourceId: string;
  documentUrl?: string;
}
```

## Display Name Formatting

### `formatDocName`

`formatDocName(name: string): string` converts a source filename into a lightweight display label.

Its behavior is:

1. Remove a trailing `.md` extension, using a case-sensitive suffix check.
2. Render any case variation of `readme` as `README`.
3. Capitalize the first character of every other value.
4. Replace hyphens with spaces in the remainder of the name.

Examples:

| Input | Output |
| --- | --- |
| `getting-started.md` | `Getting started` |
| `readme.md` | `README` |
| `README` | `README` |
| `api-reference` | `Api reference` |
| `guide.part-one.md` | `Guide.part one` |

The transformation is intentionally limited. It does not convert underscores, split dotted names, or capitalize every word. Consumers requiring title casing or localization should apply a separate presentation rule.

## Tree Ordering

### `sortTreeChildren`

`sortTreeChildren<TNode extends TreeNodeBase>(nodes: TNode[]): TNode[]` sorts a node array in place and returns the same array reference. It applies the following precedence to every sibling list:

1. README nodes first.
2. Folders before files.
3. Lower `sortOrder` values before higher values. An omitted `sortOrder` is treated as infinity.
4. Alphabetical comparison by `name`, using locale comparison with base sensitivity.

The function then recursively sorts the `children` array of every folder that has children. Because the input arrays are mutated, callers that need to preserve the original ordering should pass a copied array and copy nested arrays before calling the function.

```mermaid
flowchart TD
    Start["Sibling Nodes"] --> ReadmeCheck{"README Node?"}
    ReadmeCheck -->|"Yes"| First["Place Before Other Nodes"]
    ReadmeCheck -->|"No"| FolderCheck{"Folder Versus File?"}
    FolderCheck -->|"Folder"| FolderFirst["Place Folder First"]
    FolderCheck -->|"Same Type"| OrderCheck["Compare sortOrder"]
    FolderFirst --> OrderCheck
    First --> Recursive["Sort Folder Children Recursively"]
    OrderCheck --> NameCheck["Compare Names"]
    NameCheck --> Recursive
    Recursive --> End["Ordered Tree"]
```

The README test checks both `readme` and `readme.md`, case-insensitively. This accommodates nodes whose `name` is retained from source data as well as nodes whose extension has already been removed for display.

## Tree Construction

### `buildDocumentTree`

`buildDocumentTree<TNode extends TreeNodeBase, TDoc>` accepts a flat document list and returns root nodes ordered by `sortTreeChildren`.

```typescript
function buildDocumentTree<TNode extends TreeNodeBase, TDoc>(
  docs: TDoc[],
  mapFn: (doc: TDoc) => TNode,
  getParentPath: (doc: TDoc) => string | null,
  getPath: (doc: TDoc) => string,
): TNode[]
```

The algorithm has three logical stages:

### Stage One: Create The Node Map

Each source record is passed to `mapFn`. The returned node is stored in a `Map` keyed by `getPath(doc)`. This gives the builder constant-time parent lookup and keeps mapping policy in the caller.

If multiple records produce the same path, the later record replaces the earlier map entry. The second traversal still iterates over every source record, so callers should provide unique paths to avoid ambiguous trees.

### Stage Two: Resolve Parent Relationships

The records are traversed again. For each record, the builder retrieves its mapped node and resolves a parent path:

1. Call `getParentPath(doc)`.
2. If that callback returns no parent, derive a fallback parent from the path by removing the final path segment when the final slash is not the first character.
3. Look up the resolved parent in the node map.
4. If the parent exists, lazily initialize `parent.children` and append the node.
5. If no parent exists, add the node to `rootNodes`.

The fallback allows a path such as `guides/setup.md` to nest under `guides` even when the source-specific parent callback does not provide a value. A missing parent does not cause the child to be dropped; the child becomes a root node so the returned tree remains usable.

The node lookup also has a defensive miss check. A node is skipped if `getPath` behaves non-deterministically between the first and second passes. Under normal deterministic callbacks, this branch is unreachable.

### Stage Three: Sort Recursively

The root array is passed to `sortTreeChildren`. That call applies the same ordering rules to roots and all folder descendants before returning the completed tree.

```mermaid
sequenceDiagram
    participant Caller
    participant Builder as Utils Tree Builder
    participant Mapper as mapFn
    participant Parent as getParentPath
    participant Path as getPath
    participant Sorter as sortTreeChildren

    Caller->>Builder: buildDocumentTree(docs, callbacks)
    loop Each document
        Builder->>Mapper: Map document to node
        Mapper-->>Builder: TNode
        Builder->>Path: Get node path
        Path-->>Builder: Path key
        Builder->>Builder: Store node in nodeMap
    end
    loop Each document
        Builder->>Path: Get node path
        Path-->>Builder: Path key
        Builder->>Parent: Resolve parent path
        Parent-->>Builder: Parent path or null
        Builder->>Builder: Attach to parent or rootNodes
    end
    Builder->>Sorter: Sort roots and descendants
    Sorter-->>Builder: Ordered tree
    Builder-->>Caller: TNode[]
```

## Parent Resolution And Edge Cases

### Explicit Parent Paths

When `getParentPath` returns a path, that value is authoritative. The builder uses it to find the parent in `nodeMap`.

### Derived Parent Paths

When the callback returns `null`, the builder derives a parent from the current node path. For example:

| Node Path | Derived Parent |
| --- | --- |
| `docs/README.md` | `docs` |
| `docs/guides/setup.md` | `docs/guides` |
| `README.md` | No derived parent |
| `/README.md` | No derived parent under the `lastSlash > 0` guard |

The path convention should therefore be consistent between `getPath` and the parent records stored in the input list.

### Missing Parent Records

If the resolved parent path is not present in the map, the node is promoted to the root list. This preserves visibility and prevents a malformed or incomplete flat dataset from producing an inaccessible record.

### Empty Inputs

An empty `docs` array produces an empty array. No callbacks are invoked and no sorting work is required.

### Existing Children

If `mapFn` supplies `children`, the builder appends descendants to that array. If it does not, the builder creates the array lazily when the first child is attached. Existing child arrays are subsequently sorted when their node is a folder.

### Duplicate Paths

The node map uses exact path strings as keys. Duplicate paths are therefore not a supported identity model: the last mapped node wins in the map, while the second pass can reference that same mapped node more than once. Callers should validate or deduplicate source paths before building the tree.

## Data Flow Summary

```mermaid
flowchart TD
    FlatDocs["Flat TDoc Records"] --> MapPass["Map Each Record"]
    MapPass --> NodeMap["Path To TNode Map"]
    FlatDocs --> RelationPass["Resolve Parent Relationships"]
    NodeMap --> RelationPass
    RelationPass --> RootNodes["Root Nodes"]
    RelationPass --> ChildLists["Folder Child Lists"]
    RootNodes --> RecursiveSort["Recursive Sorting"]
    ChildLists --> RecursiveSort
    RecursiveSort --> TreeResult["TNode Tree"]
```

## Consumer Integration

A document-source consumer typically performs the following work outside this module:

1. Load or receive flat records.
2. Define a domain node type extending `TreeNodeBase`.
3. Implement `mapFn` to populate identifiers, names, paths, types, and optional metadata.
4. Implement `getPath` using the same path format used by the records.
5. Implement `getParentPath` when the source has explicit hierarchy metadata.
6. Call `buildDocumentTree` and expose the result to navigation or rendering code.

A minimal integration looks like this:

```typescript
type DocumentRecord = {
  id: string;
  path: string;
  parentPath?: string | null;
  kind: 'file' | 'folder';
};

type DocumentNode = TreeNodeBase & {
  sourceId: string;
};

const tree = buildDocumentTree<DocumentNode, DocumentRecord>(
  records,
  (record) => ({
    id: record.id,
    name: formatDocName(record.path.split('/').at(-1) ?? record.path),
    path: record.path,
    type: record.kind,
    sourceId: record.id,
  }),
  (record) => record.parentPath ?? null,
  (record) => record.path,
);
```

The example demonstrates the contract rather than prescribing a particular document-source schema. In production, `mapFn` should use the source's canonical display name when one exists and should preserve any metadata required by downstream consumers.

## Complexity And Mutation

For `n` records, the construction passes perform expected linear work, while sorting contributes the normal comparison cost of sorting each sibling group. Overall behavior is approximately:

- Node-map creation: `O(n)` expected time.
- Relationship construction: `O(n)` expected time.
- Recursive sibling sorting: `O(sum(k log k))` across sibling groups.
- Auxiliary map and root storage: `O(n)` space, excluding consumer-owned node metadata.

`sortTreeChildren` mutates the supplied arrays and may initialize `children` on parent nodes. `buildDocumentTree` also mutates mapped parent nodes by attaching children. Treat the returned tree as builder-owned unless the caller intentionally shares those node objects.

## Design Rationale

The module uses callbacks instead of prescribing a document record shape because document sources can encode hierarchy differently. Some sources can provide an explicit parent path, while others only provide a slash-delimited path. The fallback logic supports both models.

The stable ordering policy is presentation-oriented:

- README files act as entry points and appear first.
- Folders remain navigable before leaf documents.
- Optional source-defined order is honored before alphabetical comparison.
- Recursive sorting ensures the same behavior at every depth.

The missing-parent promotion rule favors recoverability. A record with incomplete hierarchy metadata remains visible at the root rather than disappearing from the tree.

## Verification Checklist For Changes

When modifying the Utils Tree Builder module, verify at least the following cases:

- A `.md` filename loses only its trailing extension.
- Any case variation of `readme` displays as `README`.
- Hyphens are converted to spaces without unintended changes to other punctuation.
- README nodes sort before folders and files.
- Folders sort before files.
- Explicit `sortOrder` values take precedence within equivalent groups.
- Names are compared case-insensitively for ordering.
- Nested folders are sorted recursively.
- A missing explicit parent promotes the node to the root.
- A null parent falls back to the path-derived parent when possible.
- A parent without an initial `children` array receives one when a child is attached.
- Empty input returns an empty tree.
- Consumer-specific fields survive mapping and sorting.

## Relationship To The Wider Library

The Utils Tree Builder module is part of the `frontend-core` package within the OpenFrame OSS Library. It is a low-level utility used by document-oriented consumers rather than a standalone service. Its output can be consumed by navigation, document browsing, or help-center features, but those features own rendering and interaction behavior.

For package and release context, consult the repository's published `@flamingo-stack/openframe-frontend-core` artifact metadata. This document intentionally does not link to other module documentation because no sibling documentation files were verified in the documentation workspace during generation.
