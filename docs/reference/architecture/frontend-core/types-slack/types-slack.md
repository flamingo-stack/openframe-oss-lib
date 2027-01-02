# Types Slack

The Types Slack module defines the TypeScript contracts used by OpenFrame frontend features that display and interact with a Slack-style community. It models users, channels, messages, community statistics, API responses, message composition, typing indicators, reactions, attachments, and the return value of the community data hook.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. It is a type-only boundary: the source file does not implement network requests, persistence, rendering, or Slack API authentication. Instead, it gives those layers a shared vocabulary for exchanging community data and UI state.

Source: [Slack TypeScript Definitions](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/slack.ts)

## Module Scope

Types Slack is organized around four contract groups:

| Contract Group | Interfaces | Responsibility |
| --- | --- | --- |
| Community entities | `SlackUser`, `SlackChannel`, `SlackMessage` | Describe the people, channels, and messages rendered by the community experience. |
| Community aggregates | `SlackCommunityStats`, `SlackCommunityData` | Package summary metrics and the currently available community snapshot. |
| Transport and hook contracts | `SlackApiResponse`, `UseSlackCommunityReturn` | Define the shape of API results and the state/actions exposed to consumers. |
| Interaction details | `SlackTypingIndicator`, `SlackReaction`, `SlackAttachment`, `SlackMessageSendRequest` | Represent transient activity, reactions, uploaded or linked content, and outgoing messages. |

## Architectural Role

The module sits between data-fetching code and presentation code. A fetcher or adapter produces a `SlackCommunityData` value, an API boundary can wrap that value in `SlackApiResponse`, and a hook can expose it together with loading state and channel/message actions through `UseSlackCommunityReturn`.

```mermaid
flowchart LR
    Source["Slack Adapter or API"] --> Response["SlackApiResponse"]
    Response --> Snapshot["SlackCommunityData"]
    Snapshot --> Hook["UseSlackCommunityReturn"]
    Hook --> Views["Community Views"]
    Views --> Request["SlackMessageSendRequest"]
    Request --> Source
    Snapshot --> Entities["Users, Channels, and Messages"]
    Entities --> Views
```

Because the module contains interfaces rather than executable services, it does not prescribe how the source is implemented. Applications may map a real Slack response, a backend response, or fixture data into these contracts as long as the required fields and literal unions are respected.

## Community Entity Model

### SlackUser

`SlackUser` represents a person shown in the community interface.

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable identifier for the user. |
| `username` | `string` | Yes | Handle or account name. |
| `displayName` | `string` | Yes | Human-readable name. |
| `avatar` | `string` | Yes | Avatar reference, commonly a URL or asset identifier. |
| `isOnline` | `boolean` | Yes | Whether the user is currently considered online. |
| `title` | `string` | No | Optional role or profile title. |
| `status` | `'online' \| 'away' \| 'busy' \| 'offline'` | No | More detailed presence status. |

`isOnline` and `status` are intentionally separate. Consumers should not assume that every user has a `status`, or that the two values are always synchronized by the type system. A presentation layer should define its precedence when both are present.

### SlackChannel

`SlackChannel` describes a channel and its participation and activity state.

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Public or application-level channel identifier. |
| `databaseId` | `string` | No | Database UUID for internal lookups. |
| `name` | `string` | Yes | Display name of the channel. |
| `isPrivate` | `boolean` | Yes | Whether the channel is private. |
| `memberCount` | `number` | Yes | Number of channel members. |
| `hasActivity` | `boolean` | Yes | Whether the channel currently has activity to surface. |
| `isJoined` | `boolean` | Yes | Whether the current user has joined the channel. |
| `lastActivity` | `string` | No | Timestamp or display-ready value for the latest activity. |
| `unreadCount` | `number` | No | Number of unread items for the current user. |
| `isActive` | `boolean` | No | Whether the channel is currently selected in the UI. |

The type distinguishes channel identity from internal persistence identity through `id` and `databaseId`. Code that navigates or sends messages should normally use `id`; repository or database operations may additionally use `databaseId` when supplied.

### SlackMessage

`SlackMessage` models a message displayed in a channel.

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable message identifier. |
| `user` | `SlackUser` | Yes | Author profile embedded in the message. |
| `message` | `string` | Yes | Message text. |
| `timestamp` | `string` | Yes | Message creation or display timestamp. |
| `channel` | `string` | Yes | Channel identifier or channel reference. |
| `type` | `'message' \| 'system' \| 'join' \| 'file'` | Yes | Message presentation category. |
| `reactions` | Array of reaction records | No | Emoji reactions and their users. |
| `isEdited` | `boolean` | No | Indicates that the message was edited. |
| `thread` | `{ count: number; lastReply: string }` | No | Thread summary when replies exist. |

The nested reaction shape on `SlackMessage` contains `emoji`, `count`, and `users`. It is structurally similar to `SlackReaction`, but it does not include `hasReacted`. The standalone `SlackReaction` is therefore the more suitable contract when the current user's reaction state must be represented.

## Community Snapshot Contracts

### SlackCommunityStats

`SlackCommunityStats` provides aggregate metrics for a community overview:

- `totalMembers`: total known community members.
- `onlineMembers`: members currently online.
- `activeToday`: members active during the current day.
- `channelCount`: available or visible channels.
- `messagesThisWeek`: messages recorded during the current week.

All statistics are required numbers. A producer that lacks a metric must establish a fallback before constructing `SlackCommunityStats`; the interface does not model missing or loading metric values.

### SlackCommunityData

`SlackCommunityData` is the primary read model consumed by the community experience. It contains:

- `stats`: aggregate community metrics.
- `channels`: the channel list.
- `recentMessages`: the messages selected for the recent activity view.
- `onlineUsers`: users currently shown as online.
- `currentUser`: optional identity for the authenticated or active user.

The snapshot can be rendered without a `currentUser`, which supports unauthenticated, partially loaded, or identity-independent community views. The other collections and statistics are required, so loading and error states should be represented outside this interface.

### SlackApiResponse

`SlackApiResponse` wraps a community snapshot at an API boundary:

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `success` | `boolean` | Yes | Whether the operation succeeded. |
| `data` | `SlackCommunityData` | Yes | Community payload. |
| `timestamp` | `string` | Yes | Response creation or retrieval time. |
| `error` | `string` | No | Error description when the operation fails or is partially successful. |

`data` remains required even when `success` is false. Consumers should therefore treat `success` as the authoritative outcome flag and avoid assuming that a failed response has meaningful data merely because the property exists.

## Hook Contract

### UseSlackCommunityReturn

`UseSlackCommunityReturn` defines the view-model boundary for a community hook.

| Property | Type | Purpose |
| --- | --- | --- |
| `data` | `SlackCommunityData \| null` | Current community snapshot, or `null` before data is available. |
| `isLoading` | `boolean` | Indicates initial or broad community loading. |
| `isLoadingMessages` | `boolean` | Indicates message-specific loading, allowing channel metadata to remain usable while messages refresh. |
| `error` | `string \| null` | Current error message, if any. |
| `refetch` | `() => Promise<void>` | Reloads the community data. |
| `sendMessage` | `(message: string, channelId?: string) => Promise<void>` | Sends text to a selected or default channel. |
| `switchChannel` | `(channelId: string) => void` | Changes the active channel locally or through the data layer. |
| `activeChannelId` | `string` | Identifier of the currently selected channel. |

The separate loading flags support incremental UI behavior. For example, a channel sidebar may remain interactive while messages for a newly selected channel are loading. `sendMessage` accepts a raw message and an optional channel ID, while the richer `SlackMessageSendRequest` is available when attachments or threading must be included at a lower-level API boundary.

## Interaction Contracts

### SlackTypingIndicator

`SlackTypingIndicator` is a transient presence record containing:

- `userId`: the typing user's identifier.
- `username`: a display handle for immediate rendering.
- `channelId`: the channel where typing is occurring.

It is intentionally smaller than `SlackUser` because a typing event does not need to carry a complete profile. Consumers should scope indicators by `channelId` and remove them when the typing signal expires or a message is received.

### SlackReaction

`SlackReaction` represents a reaction in a form suitable for interactive controls:

- `emoji`: the reaction symbol or key.
- `count`: total reaction count.
- `users`: identifiers or handles of users who reacted.
- `hasReacted`: optional flag indicating whether the current user has reacted.

`hasReacted` is optional because reaction data may be fetched independently of current-user context. A UI should treat an omitted value as unknown or false according to its product policy, rather than assuming that the server explicitly reported no reaction.

### SlackAttachment

`SlackAttachment` describes content associated with an outgoing message:

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Attachment identifier. |
| `type` | `'image' \| 'file' \| 'link'` | Yes | Attachment category. |
| `name` | `string` | Yes | Display name. |
| `url` | `string` | Yes | Retrieval or target URL. |
| `size` | `number` | No | Optional size, normally in bytes. |
| `preview` | `string` | No | Optional preview reference or content. |

The union on `type` lets renderers select an appropriate preview without inspecting arbitrary strings. Optional `size` and `preview` allow links and metadata-light attachments to use the same contract as uploaded files.

### SlackMessageSendRequest

`SlackMessageSendRequest` is the complete outgoing message payload:

- `message`: message text.
- `channelId`: destination channel identifier.
- `attachments`: optional list of `SlackAttachment` values.
- `replyTo`: optional message identifier used to create a thread reply.

This contract is more expressive than the hook's `sendMessage` method. An adapter can accept `SlackMessageSendRequest` for transport, while a higher-level hook can expose the simpler text-and-channel method for the common compose flow.

## Data And Interaction Flows

### Loading A Community Snapshot

```mermaid
sequenceDiagram
    participant View as "Community View"
    participant Hook as "Community Hook"
    participant Api as "Slack API Adapter"
    participant Model as "Types Slack Contracts"
    View->>Hook: "Request community data"
    Hook->>Hook: "Set isLoading to true"
    Hook->>Api: "Fetch community snapshot"
    Api-->>Hook: "Return SlackApiResponse"
    Hook->>Model: "Validate or map SlackCommunityData"
    Model-->>Hook: "Typed snapshot"
    Hook-->>View: "Expose data and loading state"
    Hook->>Hook: "Set isLoading to false"
```

### Switching Channels And Sending A Message

```mermaid
flowchart TD
    Start["User selects a channel"] --> Switch["Call switchChannel(channelId)"]
    Switch --> Active["Update activeChannelId"]
    Active --> Load["Load or refresh channel messages"]
    Load --> Compose["User composes message"]
    Compose --> Target["Resolve destination channel"]
    Target --> Send["Call sendMessage(message, channelId)"]
    Send --> Request["Build SlackMessageSendRequest when needed"]
    Request --> Persist["Persist or publish message"]
    Persist --> Refresh["Refresh message state"]
    Refresh --> Render["Render updated SlackMessage list"]
```

### Message Composition With Attachments And Threads

```mermaid
flowchart LR
    Composer["Message Composer"] --> Text["message"]
    Composer --> Channel["channelId"]
    Composer --> Files["attachments"]
    Composer --> Thread["replyTo"]
    Text --> Payload["SlackMessageSendRequest"]
    Channel --> Payload
    Files --> Payload
    Thread --> Payload
    Payload --> Transport["Message Transport"]
```

## State And Nullability Semantics

Types Slack uses optional properties and explicit nullable values to distinguish different lifecycle states:

- `UseSlackCommunityReturn.data` is `null` when no snapshot is available. Once populated, the snapshot itself has required collections and statistics.
- `UseSlackCommunityReturn.error` is `null` when no error is active.
- `SlackCommunityData.currentUser` may be absent when identity is unavailable or not needed.
- Channel activity, unread counts, selection, and timestamps may be absent when the producer has not supplied those details.
- Message reactions, edit state, and thread summaries may be absent for lightweight message payloads.
- Attachment size and previews are optional because not all attachment types expose them.

This design keeps the core entity shapes useful for both complete and reduced payloads while putting request lifecycle state in the hook contract rather than embedding it in every entity.

## Integration Guidance

### For Data Adapters

1. Map external identifiers consistently to `SlackUser.id`, `SlackChannel.id`, and `SlackMessage.id`.
2. Preserve channel identity separately from `databaseId` when both are available.
3. Normalize external message categories to the `SlackMessage.type` union.
4. Return a complete `SlackCommunityStats` object, supplying an intentional zero or derived value when the source has no direct metric.
5. Set `success` and `error` coherently in `SlackApiResponse`; do not use the presence of `data` as a substitute for the success flag.

### For UI Consumers

1. Handle `data === null` before accessing community collections.
2. Use `isLoadingMessages` independently from `isLoading` for channel-level refresh behavior.
3. Scope typing indicators and messages by channel.
4. Render each message category deliberately, especially `system`, `join`, and `file` messages.
5. Use `hasReacted` only when current-user reaction state is available.
6. Treat optional timestamps as data that may require formatting or fallback display.

### For Message Transports

1. Use `SlackMessageSendRequest` when sending attachments or thread replies.
2. Validate `channelId` before transmission.
3. Preserve `replyTo` when thread context is part of the compose operation.
4. Return or map the resulting message into the `SlackMessage` contract before updating the UI.

## Package And Dependency Context

The Types Slack module is exported as part of the frontend library artifact `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in the repository ecosystem metadata. It is a shared frontend contract module rather than a standalone service or backend integration.

At runtime, the surrounding frontend application supplies the implementation behind the contracts: data retrieval, channel switching, message sending, presence updates, and rendering. Types Slack keeps those concerns interoperable without coupling consumers to a particular transport or UI framework implementation.

## Design Constraints And Extension Points

- The current message model supports one nested thread summary, not a full reply collection. A thread viewer would need a separate detailed thread contract or an additional API shape.
- `SlackMessageSendRequest` supports attachments and a single `replyTo` target, which is sufficient for a message or thread reply but does not model draft state or upload progress.
- `SlackTypingIndicator` models one user typing in one channel. Aggregation of multiple indicators belongs to the consuming state layer.
- Timestamp fields are strings without a declared date format. Producers and consumers should agree on an ISO representation or document-ready representation before integrating.
- `SlackApiResponse.data` is required for both success and failure responses. If an integration needs a discriminated success/error payload, it should add an adapter-level type rather than silently changing this shared contract.

These boundaries make the module small and reusable while leaving transport, persistence, error policy, and presentation decisions to the modules that consume it.
