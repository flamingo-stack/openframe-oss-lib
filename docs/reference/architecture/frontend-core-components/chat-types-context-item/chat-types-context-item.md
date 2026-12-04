# Chat Types Context Item

The Chat Types Context Item module defines the TypeScript contracts for the chat composer’s entity-context picker. It is a presentation-boundary module: the library owns the picker interaction model and selected-item presentation, while the embedding application supplies entity types, fetches records, renders each result list, and receives the selected context items when a message is sent.

The module is transport-independent. The same configuration can support Guide, Mingo, and other chat modes because it describes picker state and rendering callbacks rather than REST, GraphQL, NATS, or another data transport.

## Purpose and Scope

The module contains four public contracts from `openframe-frontend-core/src/components/chat/types/context-item.types.ts`:

- `ChatContextEntityType` describes a selectable entity category in the picker’s first level.
- `ChatContextItem` describes one concrete record that can be selected.
- `ContextItemsRenderArgs` describes the state and callbacks supplied to the host while rendering records for one active category.
- `ChatContextPickerConfig` enables and configures the picker in the chat composer.

The module deliberately does not fetch data, define entity-specific icons, or encode a transport protocol. This separation lets the library provide a consistent user experience without coupling it to the host application’s data sources.

## Architectural Position

`ChatContextPickerConfig` is passed to the host-facing chat entry point, described in the source comments as `EmbeddableChat`. When the configuration is present, the composer owns the picker shell and selection presentation. The host implements `renderItems` and supplies the data for the currently active entity type.

```mermaid
flowchart LR
    HostApp["Host Application"] -->|"Supplies configuration and data hooks"| PickerConfig["ChatContextPickerConfig"]
    PickerConfig --> Composer["Chat Composer"]
    Composer --> TypeList["Entity Type List"]
    Composer --> Search["Search Field"]
    Composer --> Items["Host Rendered Item List"]
    Composer --> Chips["Selected Item Chips"]
    Composer --> Send["sendMessage with contextItems"]
    Items -->|"Toggle callback"| Composer
```

### Ownership Boundaries

| Responsibility | Library | Host application |
|---|---|---|
| Picker trigger and dropdown shell | Owns | Configures by providing `contextPicker` |
| Entity-type navigation | Owns | Supplies ordered `entityTypes` |
| Search input and debouncing | Owns | Receives the resulting `query` |
| Record retrieval | Does not own | Implements with REST, GraphQL, or another hook/data source |
| Record list rendering | Hosts the render slot | Implements `renderItems` |
| Selection state and selected keys | Owns | Reads `selectedKeys` and calls `onToggle` |
| Entity icons | Renders supplied nodes | Supplies `icon` when needed |
| Message transport | Does not own | Receives or forwards the resulting message payload |
| Attachment upload entry | Invokes callback | Implements `onUploadFile` |

## Core Type Model

The contracts form a small pipeline. An entity type establishes the backend discriminator and display metadata. The host turns that discriminator and a search query into concrete `ChatContextItem` records. The picker tracks selected keys and exposes a toggle callback. On send, the selected records are forwarded as message context.

```mermaid
classDiagram
    class ChatContextEntityType {
        +string type
        +string label
        +ReactNode icon
        +string marker
    }
    class ChatContextItem {
        +string type
        +string id
        +string label
        +string description
    }
    class ContextItemsRenderArgs {
        +string type
        +string query
        +Set~string~ selectedKeys
        +onToggle(item)
        +boolean atLimit
    }
    class ChatContextPickerConfig {
        +ChatContextEntityType[] entityTypes
        +renderItems(args)
        +number maxItems
        +onUploadFile()
    }
    ChatContextPickerConfig --> ChatContextEntityType : orders
    ChatContextPickerConfig --> ContextItemsRenderArgs : supplies to renderItems
    ContextItemsRenderArgs --> ChatContextItem : toggles
    ChatContextEntityType --> ChatContextItem : type discriminator
```

## `ChatContextEntityType`

`ChatContextEntityType` defines one row in the picker’s first-level entity list. The `type` value is the backend discriminator and is copied to every `ChatContextItem` created for that entity category. It should therefore be stable and match the value expected by the host’s message-processing or backend layer.

| Property | Type | Required | Meaning |
|---|---|---:|---|
| `type` | `string` | Yes | Backend discriminator, such as `DEVICE` or `SCRIPT`. |
| `label` | `string` | Yes | Human-readable row title, such as `Device`. |
| `icon` | `ReactNode` | No | Host-supplied leading icon. |
| `marker` | `string` | No | Exact record-link vocabulary used for `record://` links. If omitted, the composer can fall back to a lowercased `type`. |

The optional `marker` is useful when the UI discriminator and backend record vocabulary differ. For example, a UI type of `KNOWLEDGE_BASE` can map to a backend marker of `kb` without requiring the library to know domain-specific naming.

## `ChatContextItem`

`ChatContextItem` is the normalized shape for one selectable record. It is used both by the host-rendered result list and by the message-send path.

| Property | Type | Required | Meaning |
|---|---|---:|---|
| `type` | `string` | Yes | Must match the selected entity type’s `type`. |
| `id` | `string` | Yes | Stable backend record identifier. |
| `label` | `string` | Yes | Primary text shown in the result row and selected chip. |
| `description` | `string` | No | Secondary text such as an email, path, or status. |

A record’s identity is represented by the pair of `type` and `id`, not by its display label. This allows duplicate labels and renamed records without changing selection semantics.

## `ContextItemsRenderArgs`

The picker calls `ChatContextPickerConfig.renderItems` with `ContextItemsRenderArgs` for the active entity type. The host uses these arguments to bind its query hook and item-list component to the library’s selection state.

| Property | Type | Meaning |
|---|---|---|
| `type` | `string` | Active entity discriminator, such as `DEVICE`. |
| `query` | `string` | Debounced search text. An empty string means unfiltered results. |
| `selectedKeys` | `Set<string>` | Currently selected keys, encoded as `${type}:${id}`. |
| `onToggle` | `(item: ChatContextItem) => void` | Adds or removes an item from the selection. |
| `atLimit` | `boolean` | Indicates that the configured selection cap has been reached. Non-selected rows should be disabled when true. |

The host should use `selectedKeys` for checkmark state and pass the complete `ChatContextItem` to `onToggle`. It should not reconstruct selection identity from labels or descriptions.

## `ChatContextPickerConfig`

`ChatContextPickerConfig` is the opt-in configuration boundary. The picker remains inert when `contextPicker` is not supplied to the embedding chat component.

| Property | Type | Default | Meaning |
|---|---|---:|---|
| `entityTypes` | `ChatContextEntityType[]` | None | Entity categories, in the order shown to the user. |
| `renderItems` | `(args: ContextItemsRenderArgs) => ReactNode` | None | Host render function for the active category’s records. |
| `maxItems` | `number` | `10` | Maximum number of selectable context records. |
| `onUploadFile` | `() => void` | None | Optional callback for an `Upload File` entry in the plus menu. |

The library owns the surrounding interaction chrome: the root menu, entity-type list, search field, back navigation, loading skeleton, and error boundary. The host owns the data-rendering slot. Because `renderItems` is invoked inside `Suspense` and an error boundary, host components can suspend while their initial query loads and can surface failures through the library’s boundary.

## Runtime Flow

The following sequence shows how a user selects context and sends a message.

```mermaid
sequenceDiagram
    participant User
    participant Composer
    participant Host as Host Data Renderer
    participant Source as REST or GraphQL Source
    participant Send as Message Send Path
    User->>Composer: Opens the context picker
    Composer->>Composer: Shows entity types and search field
    User->>Composer: Selects an entity type
    Composer->>Host: Calls renderItems with type and query
    Host->>Source: Fetches matching records
    Source-->>Host: Returns ChatContextItem records
    Host-->>Composer: Renders result list
    User->>Composer: Toggles one or more records
    Composer->>Host: Updates selectedKeys and atLimit
    User->>Composer: Submits message
    Composer->>Send: Sends text and contextItems
    Send-->>Composer: Renders selected context chips on the user bubble
```

### Selection and Limit Behavior

1. The host declares the available entity categories in `entityTypes`.
2. The user chooses a category, causing `renderItems` to receive its `type`.
3. The picker supplies a debounced `query`; the host uses it to fetch or filter records.
4. The host renders each record with selection state derived from `selectedKeys`.
5. The host calls `onToggle(item)` when the user selects or clears a record.
6. Once the number of selected records reaches `maxItems`, `atLimit` becomes true.
7. The result list disables non-selected records while allowing already-selected records to be removed.
8. The composer forwards the selected items through `sendMessage(text, { contextItems })`.

## Data Flow and Identity

The selection key format is `${type}:${id}`. This gives the picker a compact, stable identity across entity categories and prevents an item with the same identifier in another category from being treated as the same record.

```mermaid
flowchart TD
    Type["Entity Type: type"] --> Key["Selection Key: type plus id"]
    Record["ChatContextItem"] --> Key
    Query["Debounced query"] --> Render["renderItems"]
    Type --> Render
    Key --> Selected["selectedKeys"]
    Selected --> Check["Checked row state"]
    Toggle["onToggle(item)"] --> Selected
    Limit["maxItems"] --> Cap["atLimit"]
    Cap --> Disabled["Disable non-selected rows"]
    Selected --> Payload["Message contextItems"]
```

The optional `marker` participates in record-link construction rather than selection identity. It lets the composer produce an exact backend record-link marker while keeping selection keys based on the UI/backend discriminator pair.

## Host Integration Pattern

A host normally builds the configuration once from its supported entity types and provides a renderer that delegates to a domain-specific query component. The following example illustrates the contract without prescribing a particular query library.

```typescript
const contextPicker: ChatContextPickerConfig = {
  entityTypes: [
    { type: 'DEVICE', label: 'Device', marker: 'device' },
    { type: 'SCRIPT', label: 'Script', marker: 'script' },
  ],
  maxItems: 10,
  renderItems: ({ type, query, selectedKeys, onToggle, atLimit }) => (
    <ContextItemsList
      entityType={type}
      search={query}
      selectedKeys={selectedKeys}
      onToggle={onToggle}
      disableUnselected={atLimit}
    />
  ),
  onUploadFile: () => {
    openAttachmentDialog();
  },
};
```

The example assumes that `ContextItemsList` and `openAttachmentDialog` are host-owned integrations. They are not definitions supplied by the Chat Types Context Item module.

## Integration Rules

- Keep `ChatContextEntityType.type` stable across rendering, selection, and message processing.
- Use stable backend IDs in `ChatContextItem.id`; do not use array indexes.
- Keep `ChatContextItem.type` equal to the active entity type discriminator.
- Use `label` for concise primary display text and `description` for supporting context.
- Treat `query` as debounced input and avoid issuing duplicate requests for the same query.
- Render checked state from `selectedKeys`, using the exact `${type}:${id}` format.
- Honor `atLimit` by disabling only non-selected records so users can still remove selections.
- Keep `renderItems` free of transport assumptions; the callback can delegate to REST, GraphQL, or another host data source.
- Provide `marker` when the backend record-link vocabulary is not simply the lowercase entity discriminator.
- Omit `contextPicker` when the host does not want context selection; the picker is opt-in.

## Error, Loading, and Empty States

The library supplies the loading and error chrome around the host’s `renderItems` result. The host remains responsible for the contents of the rendered list, including the empty state and any domain-specific result messaging. A suspended initial query is expected and is handled by the picker’s `Suspense` boundary.

Because the module exposes types rather than fetching logic, it does not define retry policy, pagination, authorization handling, or cache invalidation. Those policies belong to the host’s data layer.

## Security and Data Considerations

Context items become part of a user message payload. Hosts should therefore:

- return only records the current user is authorized to discover and attach;
- use opaque, stable identifiers rather than embedding sensitive data in `id`;
- avoid placing secrets or confidential content in `label` or `description`;
- validate the discriminator and identifier again at the message-processing boundary;
- enforce authorization server-side instead of relying on picker visibility;
- apply the same tenant and organization scoping used by the underlying record query.

The type contracts improve consistency but do not provide authorization or input validation by themselves.

## Testing Guidance

Tests for an integration should cover:

- the picker being absent or inert when no configuration is supplied;
- entity types appearing in the configured order;
- the active `type` and debounced `query` reaching `renderItems`;
- selected rows being derived from `${type}:${id}` keys;
- `onToggle` adding and removing complete item objects;
- `maxItems` defaulting to `10` and enforcing the non-selected-row disabled state;
- selected items remaining removable after the limit is reached;
- `marker` being used when it differs from the lowercased discriminator;
- `onUploadFile` being invoked only when the upload action is selected;
- the final send operation containing the selected `contextItems`.

## Summary

Chat Types Context Item is the type-level contract between the reusable chat composer and the application that owns entity data. `ChatContextPickerConfig` enables the feature, `ChatContextEntityType` defines categories, `ChatContextItem` normalizes records, and `ContextItemsRenderArgs` connects host-side searching and rendering to library-owned selection behavior. The result is a transport-neutral picker with explicit ownership boundaries and a stable message payload shape.
