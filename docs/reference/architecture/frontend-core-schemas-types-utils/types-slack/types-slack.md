# Types Slack

The Types Slack module defines the TypeScript contracts used by the frontend Slack community experience. It models users, channels, messages, reactions, attachments, community statistics, API envelopes, and the return value of the community data hook. The module is declarative: it contains interfaces and literal unions only, with no networking, persistence, rendering, or state-management implementation.

The source is `openframe-frontend-core/src/types/slack.ts` in the OpenFrame frontend core library. Its contracts are intended to be shared by API adapters, hooks, chat and community UI components, and message-composition flows.

## Module Scope

Types Slack separates Slack-domain data into four related concerns:

- **Community state:** `SlackCommunityData` and `SlackCommunityStats` describe the aggregate view shown by the community experience.
- **Conversation entities:** `SlackUser`, `SlackChannel`, and `SlackMessage` describe participants, destinations, and messages.
- **Message extensions:** `SlackReaction`, `SlackAttachment`, and the inline thread and reaction shapes extend message presentation and composition.
- **Integration contracts:** `SlackApiResponse`, `UseSlackCommunityReturn`, `SlackTypingIndicator`, and `SlackMessageSendRequest` define response, hook, presence, and send-operation boundaries.

```mermaid
flowchart TD
    CommunityState["SlackCommunityData"] --> Stats["SlackCommunityStats"]
    CommunityState --> Channels["SlackChannel[]"]
    CommunityState --> Messages["SlackMessage[]"]
    CommunityState --> Users["SlackUser[]"]
    Messages --> Reactions["Inline reaction summaries"]
    Messages --> Threads["Inline thread summary"]
    SendRequest["SlackMessageSendRequest"] --> Attachments["SlackAttachment[]"]
    ApiEnvelope["SlackApiResponse"] --> CommunityState
    HookContract["UseSlackCommunityReturn"] --> CommunityState
    HookContract --> SendRequest
```

## Architecture Overview

The module sits at the type boundary between remote Slack-community data and frontend behavior. A data adapter can deserialize a response into `SlackApiResponse`, while a hook or controller can expose the normalized data and operations through `UseSlackCommunityReturn`. Components consume the domain interfaces without needing to know how data was fetched or updated.

```mermaid
flowchart LR
    Provider["Slack API or adapter"] --> Response["SlackApiResponse"]
    Response --> Hook["Community hook state"]
    Hook --> View["Community UI"]
    View --> Send["SlackMessageSendRequest"]
    Send --> Provider
    Provider --> Typing["SlackTypingIndicator"]
    Typing --> View
```

The module does not define an HTTP route, authentication scheme, database identifier format beyond string typing, or transport-specific error behavior. Those details belong to the consuming adapter or service layer.

## Core Domain Entities

### Slack User

`SlackUser` represents a participant visible in the community interface.

| Field | Type | Required | Purpose |
|---|---|---:|---|
| `id` | `string` | Yes | Stable user identifier. |
| `username` | `string` | Yes | Account or handle name. |
| `displayName` | `string` | Yes | Human-readable name. |
| `avatar` | `string` | Yes | Avatar reference, such as a URL or asset key. |
| `isOnline` | `boolean` | Yes | Current online presence flag. |
| `title` | `string` | No | Optional role or profile title. |
| `status` | `'online' \| 'away' \| 'busy' \| 'offline'` | No | Optional richer presence state. |

`isOnline` and `status` are intentionally separate. A consumer should not assume that the boolean and the literal status are always populated together; the interface permits either optional status information or a simpler online flag.

### Slack Channel

`SlackChannel` describes a conversation destination and its list-view state.

| Field | Type | Required | Purpose |
|---|---|---:|---|
| `id` | `string` | Yes | Public or provider-facing channel identifier. |
| `databaseId` | `string` | No | Internal database UUID for lookups. |
| `name` | `string` | Yes | Display name of the channel. |
| `isPrivate` | `boolean` | Yes | Whether the channel is private. |
| `memberCount` | `number` | Yes | Number of channel members. |
| `hasActivity` | `boolean` | Yes | Whether the channel has activity to present. |
| `isJoined` | `boolean` | Yes | Whether the current user belongs to the channel. |
| `lastActivity` | `string` | No | Timestamp or display-ready value for the latest activity. |
| `unreadCount` | `number` | No | Number of unread items. |
| `isActive` | `boolean` | No | Whether the channel is currently selected. |

`databaseId` allows an adapter to retain an internal lookup key without requiring every channel consumer to depend on a database-specific representation.

### Slack Message

`SlackMessage` is the primary conversation item.

| Field | Type | Required | Purpose |
|---|---|---:|---|
| `id` | `string` | Yes | Message identifier. |
| `user` | `SlackUser` | Yes | Author information embedded in the message. |
| `message` | `string` | Yes | Message content. |
| `timestamp` | `string` | Yes | Message creation or display timestamp. |
| `channel` | `string` | Yes | Channel identifier or channel reference. |
| `type` | `'message' \| 'system' \| 'join' \| 'file'` | Yes | Presentation category for the item. |
| `reactions` | Array of reaction summaries | No | Emoji, count, and reacting user IDs. |
| `isEdited` | `boolean` | No | Whether the content was edited. |
| `thread` | `{ count: number; lastReply: string }` | No | Thread count and latest reply timestamp. |

The message reaction shape is local to `SlackMessage` and contains `emoji`, `count`, and `users`. `SlackReaction` is a reusable, richer reaction contract that additionally supports `hasReacted`; consumers should choose the shape appropriate to the API or UI boundary rather than silently treating the two as identical.

## Community Aggregates

### Slack Community Statistics

`SlackCommunityStats` provides summary metrics for a community overview:

- `totalMembers`: total membership count.
- `onlineMembers`: members currently online.
- `activeToday`: members or participants active during the current day.
- `channelCount`: number of available channels.
- `messagesThisWeek`: messages recorded during the current week.

All metrics are required numbers. The interface therefore expects the adapter to normalize missing or unavailable aggregate values before constructing the community state.

### Slack Community Data

`SlackCommunityData` is the aggregate read model consumed by the community interface. It requires `stats`, `channels`, `recentMessages`, and `onlineUsers`, and optionally exposes `currentUser`.

```mermaid
classDiagram
    class SlackCommunityData {
        +SlackCommunityStats stats
        +SlackChannel[] channels
        +SlackMessage[] recentMessages
        +SlackUser[] onlineUsers
        +SlackUser currentUser
    }
    class SlackCommunityStats {
        +number totalMembers
        +number onlineMembers
        +number activeToday
        +number channelCount
        +number messagesThisWeek
    }
    class SlackChannel
    class SlackMessage
    class SlackUser
    SlackCommunityData *-- SlackCommunityStats
    SlackCommunityData *-- SlackChannel
    SlackCommunityData *-- SlackMessage
    SlackCommunityData o-- SlackUser
```

`currentUser` is optional because a community view may be loaded before identity resolution or may be usable in a context where the current user is not returned by the data source.

## Integration Contracts

### Slack API Response

`SlackApiResponse` wraps a community payload with:

- `success: boolean`, indicating the operation outcome.
- `data: SlackCommunityData`, containing the community read model.
- `timestamp: string`, identifying when the response was produced.
- `error?: string`, carrying an optional error description.

Because `data` is required even when `success` is false, consumers should define an explicit normalization policy for unsuccessful responses. The type alone does not state whether `data` should contain an empty model, stale data, or a partially populated result.

### Use Slack Community Return

`UseSlackCommunityReturn` describes the state and operations exposed by a community hook or equivalent controller:

| Member | Type | Responsibility |
|---|---|---|
| `data` | `SlackCommunityData \| null` | Current community data, or no data before loading or after reset. |
| `isLoading` | `boolean` | Overall community-data loading state. |
| `isLoadingMessages` | `boolean` | Loading state specifically for messages. |
| `error` | `string \| null` | Current user-facing or diagnostic error. |
| `refetch` | `() => Promise<void>` | Reloads community data. |
| `sendMessage` | `(message: string, channelId?: string) => Promise<void>` | Sends text to an optional or active channel. |
| `switchChannel` | `(channelId: string) => void` | Changes the active channel. |
| `activeChannelId` | `string` | Identifier of the selected channel. |

The contract distinguishes general loading from message loading so a consumer can keep channel and community chrome interactive while messages are being refreshed.

## Message Composition And Interaction Types

### Slack Message Send Request

`SlackMessageSendRequest` represents a transport-ready message composition request:

- `message: string` is the message body.
- `channelId: string` identifies the destination.
- `attachments?: SlackAttachment[]` adds optional files, images, or links.
- `replyTo?: string` identifies the parent message for threading.

`UseSlackCommunityReturn.sendMessage` accepts only message text and an optional channel ID, so an implementation that supports attachments or threaded replies must use `SlackMessageSendRequest` at a lower adapter boundary or extend the hook contract separately.

### Slack Attachment

`SlackAttachment` models an attachment with required `id`, `type`, `name`, and `url` fields. The allowed types are `image`, `file`, and `link`. `size` and `preview` are optional presentation or metadata fields.

### Slack Reaction

`SlackReaction` contains an emoji, aggregate count, reacting user IDs, and an optional `hasReacted` flag for the current user. The optional flag supports optimistic UI and reaction-toggle controls without changing the shared aggregate representation.

### Slack Typing Indicator

`SlackTypingIndicator` identifies a user typing in a channel using `userId`, `username`, and `channelId`. It is an event-oriented type rather than part of `SlackCommunityData`, which keeps transient typing state separate from the community snapshot.

## Typical Data And Interaction Flows

### Loading Community Data

```mermaid
sequenceDiagram
    participant UI as Community UI
    participant Hook as Community Hook
    participant Adapter as Slack Adapter
    participant API as Slack API
    UI->>Hook: Request community state
    Hook->>Adapter: Fetch community data
    Adapter->>API: Send provider request
    API-->>Adapter: Return community payload
    Adapter-->>Hook: SlackApiResponse
    Hook-->>UI: SlackCommunityData or error state
```

### Switching Channels

```mermaid
flowchart TD
    Select["User selects a channel"] --> Validate["Validate channel identifier"]
    Validate --> State["Call switchChannel"]
    State --> Active["Update activeChannelId"]
    Active --> Load["Load or filter channel messages"]
    Load --> Render["Render selected channel"]
```

The interfaces do not prescribe whether switching loads messages remotely, filters `recentMessages` locally, or uses a hybrid strategy. They only establish the channel identifier and active-channel state needed by either implementation.

### Sending A Message

```mermaid
sequenceDiagram
    participant Composer as Message Composer
    participant Hook as Community Hook
    participant Adapter as Slack Adapter
    participant API as Slack API
    Composer->>Hook: sendMessage(text, channelId)
    Hook->>Adapter: Build SlackMessageSendRequest
    Adapter->>API: Submit message and optional metadata
    API-->>Adapter: Return success or error
    Adapter-->>Hook: Resolve or reject operation
    Hook-->>Composer: Update state and loading indicators
```

### Typing Presence

```mermaid
flowchart LR
    Event["Typing event"] --> Indicator["SlackTypingIndicator"]
    Indicator --> Match["Match channelId"]
    Match --> Display["Show username in channel"]
    Stop["Typing timeout or stop event"] --> Remove["Remove transient indicator"]
```

## Type Safety And Invariants

The interfaces encode several important invariants:

1. Every community snapshot has statistics, channels, recent messages, and online users.
2. Every message has an author, timestamp, channel reference, content string, and presentation type.
3. Message and channel categories are constrained by string literal unions rather than arbitrary strings.
4. Optional fields represent genuinely conditional data, including private-channel metadata, thread summaries, attachments, current-user identity, and current-user reaction state.
5. Mutation operations are asynchronous where provider work is expected: `refetch` and `sendMessage` return promises.
6. `switchChannel` is synchronous at the contract level, leaving any subsequent message loading to the implementation.

These are compile-time contracts. Runtime validation, malformed-payload handling, timestamp parsing, authorization, and attachment security are outside this module.

## Consumer Guidance

When implementing a consumer:

- Treat `SlackApiResponse.error` as optional and do not assume it is present for every unsuccessful response.
- Handle `data === null` before rendering community content.
- Use `isLoadingMessages` independently from `isLoading` when displaying message-specific progress.
- Prefer `channelId` and `activeChannelId` for selection logic; do not use channel names as stable identifiers.
- Treat `timestamp`, `lastActivity`, and `thread.lastReply` as strings whose format must be agreed upon by the adapter and UI.
- Render `SlackMessage.type` explicitly so system, join, and file entries are not forced through the standard text-message presentation.
- Preserve optional fields when mapping provider responses so thread, reaction, unread, and attachment features remain available.
- Keep transient typing indicators outside persisted community snapshots unless a separate state model is intentionally introduced.

## Module Boundaries

Types Slack is a leaf-style contract module within the frontend core schemas and types area. It does not depend on the Java services, NATS modules, data repositories, or Slack transport implementation listed elsewhere in the repository tree. Those systems may provide data consumed by an adapter, but no endpoint, event subject, repository, or configuration key is defined by the supplied source.

The module can therefore be used by multiple frontend layers without coupling them to a particular provider implementation. Changes to exported interfaces, literal unions, or required fields should be treated as public contract changes and reviewed for compatibility with API adapters, hooks, message composers, channel navigation, and community views.

## Summary

Types Slack provides the shared vocabulary for a Slack-style community experience:

- `SlackUser` and `SlackChannel` model participants and destinations.
- `SlackMessage`, `SlackReaction`, and `SlackAttachment` model conversation content and extensions.
- `SlackCommunityStats` and `SlackCommunityData` form the aggregate read model.
- `SlackApiResponse` defines a response envelope.
- `UseSlackCommunityReturn` defines the state and operations exposed to UI code.
- `SlackTypingIndicator` and `SlackMessageSendRequest` support transient presence and message composition.

Together, these interfaces keep frontend presentation and integration code aligned while leaving transport, persistence, validation, and runtime behavior to their respective layers.
