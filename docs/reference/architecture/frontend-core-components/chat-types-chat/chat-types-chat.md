# Chat Types Chat

The Chat Types Chat module defines the shared vocabulary for chat identity, authorship, message roles, assistants, approvals, presentation variants, connection state, and quick-action controls. It is a small TypeScript type module with no rendering, transport, persistence, or state-management logic.

The implementation is in [`chat.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/chat.types.ts) in the `openframe-frontend-core` package.

## Purpose And Scope

Chat Types Chat provides two kinds of exports:

- **Literal registries** such as `CHAT_TYPE`, `OWNER_TYPE`, and `CONNECTION_STATUS`. These are runtime-safe constant objects whose values are narrowed with `as const`.
- **TypeScript types and interfaces** derived from those registries, including `MessageOwner` and `QuickAction`.

The module gives chat UI, transport, and message-processing code a consistent vocabulary without coupling those layers to one another. It does not define a message payload, perform validation, open a connection, or decide how a component renders a value.

## Architectural Position

The module belongs to the frontend chat type layer. Its definitions can be used by the broader chat component family, including message models, API types, network and processing types, chat components, hooks, and stream handling. The module tree also contains specialized areas such as Chat Types Message, Chat Types API, Chat Types Component, Chat Types Network Processing Unified, and Chat Stream Processing; those areas provide the surrounding contracts, while Chat Types Chat supplies foundational chat vocabulary.

```mermaid
flowchart LR
    ChatTypesChat["Chat Types Chat"] --> ChatTypesMessage["Chat Types Message"]
    ChatTypesChat --> ChatTypesAPI["Chat Types API"]
    ChatTypesChat --> ChatTypesComponent["Chat Types Component"]
    ChatTypesChat --> ChatTypesNetwork["Chat Types Network Processing Unified"]
    ChatTypesChat --> ChatStream["Chat Stream Processing"]
    ChatTypesMessage --> ChatComponents["Chat Core Components"]
    ChatTypesAPI --> ChatEngine["Chat Engine And Transport"]
    ChatTypesNetwork --> ChatEngine
    ChatStream --> ChatEngine
```

The diagram describes the module's conceptual position in the supplied module tree. The source file itself contains only the definitions shown in this document; it does not import the neighboring modules.

## Export Catalog

| Export | Kind | Role |
| --- | --- | --- |
| `CHAT_TYPE` | Constant object | Identifies client and administrative AI chat contexts. |
| `ChatType` | Type | Union of the values in `CHAT_TYPE`. |
| `OWNER_TYPE` | Constant object | Identifies who or what owns a message. |
| `OwnerType` | Type | Union of the values in `OWNER_TYPE`. |
| `MESSAGE_ROLE` | Constant object | Provides user, assistant, and system message roles. |
| `MessageRole` | Type | Union of the values in `MESSAGE_ROLE`. |
| `ASSISTANT_TYPE` | Constant object | Identifies the Fae and Mingo assistants. |
| `AssistantType` | Type | Union of the values in `ASSISTANT_TYPE`. |
| `AUTHOR_TYPE` | Constant object | Provides author categories used by chat presentation code. |
| `AuthorType` | Type | Union of the values in `AUTHOR_TYPE`. |
| `APPROVAL_STATUS` | Constant object | Represents the lifecycle of an approval request. |
| `ChatApprovalStatus` | Type | Union of the values in `APPROVAL_STATUS`. |
| `ChatApprovalPartStatus` | Type | Extends approval status with intermediate and incomplete outcomes. |
| `APPROVAL_BLOCK_VARIANT` | Constant object | Selects the administrative or client-safe approval presentation. |
| `ApprovalBlockVariant` | Type | Union of the approval block variants. |
| `CHAT_APPEARANCE` | Constant object | Selects the classic or version 2 visual treatment. |
| `ChatAppearance` | Type | Union of the chat appearance values. |
| `CONNECTION_STATUS` | Constant object | Describes connection and reconnection state. |
| `ConnectionStatus` | Type | Union of the connection status values. |
| `MessageOwner` | Interface | Carries identity and optional metadata for a message sender. |
| `QuickAction` | Interface | Describes a small action chip with an identifier and display text. |

## Chat Identity And Roles

### Chat Type

`CHAT_TYPE` separates the two top-level contexts:

- `CLIENT` has the value `CLIENT_CHAT`.
- `ADMIN` has the value `ADMIN_AI_CHAT`.

`ChatType` is derived directly from those values, so callers can use the constants at runtime and retain a narrow compile-time type.

### Owner Type

`OWNER_TYPE` distinguishes the source of a message or event:

- `CLIENT` and `ADMIN` identify human-facing application participants.
- `ASSISTANT` identifies an AI assistant.
- `EMAIL` identifies an inbound email sender in email-to-ticket flows.
- `SYSTEM` identifies a system-generated ticket event or notice.

`OwnerType` represents this set. The distinction between `OwnerType` and `MessageRole` is intentional: an owner describes the entity behind a message, while a role describes the conversational position of the message.

### Message Role

`MESSAGE_ROLE` contains the conventional roles `user`, `assistant`, and `system`. `MessageRole` is appropriate when code needs protocol- or conversation-level role semantics rather than the richer identity metadata in `MessageOwner`.

### Assistant And Author Types

`ASSISTANT_TYPE` identifies the two assistant personas:

- `FAE`, with value `fae`.
- `MINGO`, with value `mingo`.

`AUTHOR_TYPE` contains `user`, `admin`, `fae`, `mingo`, and `system`. It is a presentation-oriented category that can represent either a human, assistant, or system author in a single union.

```mermaid
flowchart TD
    ChatContext["Chat Context"] --> ChatType["Chat Type"]
    ChatContext --> Owner["Message Owner"]
    ChatContext --> Role["Message Role"]
    Owner --> HumanOwner["Client Or Admin"]
    Owner --> AssistantOwner["Assistant"]
    Owner --> ExternalOwner["Email Or System"]
    AssistantOwner --> AssistantType["Fae Or Mingo"]
    Role --> UserRole["User"]
    Role --> AssistantRole["Assistant"]
    Role --> SystemRole["System"]
```

## Message Owner

`MessageOwner` is the principal structured interface in the module. It has one required field and several optional fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `type` | `OwnerType` | Required category of the owner. |
| `machineId` | `string` | Optional machine identifier associated with the owner. |
| `userId` | `string` | Optional application user identifier. |
| `model` | `string` | Optional assistant model identifier. |
| `modelName` | `string` | Optional human-readable model name. |
| `providerName` | `string` | Optional model provider name. |
| `address` | `string` | Optional email address for an email sender. |
| `name` | `string \| null` | Optional display name; explicitly permits `null`. |
| `user` | Nested optional object | Optional user profile and avatar metadata. |

The nested `user` object requires `id` and may contain `firstName`, `lastName`, and `image`. The `image` field can be `null`; when present, it may contain an optional `imageUrl`, which can itself be `null` or absent. The source comments specify that a host resolves relative image URLs into an absolute or proxied URL.

```mermaid
classDiagram
    class MessageOwner {
        +OwnerType type
        +string machineId
        +string userId
        +string model
        +string modelName
        +string providerName
        +string address
        +string name
        +UserProfile user
    }
    class UserProfile {
        +string id
        +string firstName
        +string lastName
        +UserImage image
    }
    class UserImage {
        +string imageUrl
    }
    MessageOwner --> UserProfile
    UserProfile --> UserImage
```

### Owner Metadata Guidelines

Use the fields that correspond to the selected owner type rather than assuming every owner has every identity field:

- For an assistant owner, `model`, `modelName`, and `providerName` can describe the generated response.
- For an email owner, `address` and `name` can preserve the sender information supplied by the email.
- For a user-oriented owner, `userId` and `user` can provide application identity and display data.
- For a machine-related owner, `machineId` can associate the message with a device or machine.
- For a system owner, the required `type` is sufficient when no user or external identity exists.

The interface uses optional properties because these cases do not have the same identity shape. Callers should branch on `type` and handle missing values rather than treating optional fields as guaranteed.

## Approval State And Visibility

`APPROVAL_STATUS` defines four terminal or externally visible lifecycle values:

- `pending`: a request awaits a decision.
- `approved`: the request was accepted.
- `rejected`: the request was declined.
- `cancelled`: the request was cancelled.

`ChatApprovalPartStatus` adds three states for the status of an individual approval-related tool part:

- `approving`: approval was granted locally, but the server has not confirmed the result.
- `failed`: the approved operation was refused or failed, so it must not be presented as approved.
- `unknown`: the stream ended before the final outcome was known.

These values describe different observations of a part and should not be collapsed into a simple status map when the distinction matters.

`APPROVAL_BLOCK_VARIANT` controls who sees an approval block:

- `admin` is the full administrative view, including command or script preview and expandable arguments or results.
- `client` is the end-user-safe view, showing the generated title and the approval controls or resolved status without exposing raw commands and scripts.

```mermaid
stateDiagram-v2
    [*] --> Pending
    Pending --> Approving: approval granted locally
    Pending --> Rejected: approval declined
    Pending --> Cancelled: request cancelled
    Approving --> Approved: server confirms
    Approving --> Failed: operation refused or failed
    Approving --> Unknown: stream ends early
    Approved --> [*]
    Rejected --> [*]
    Cancelled --> [*]
    Failed --> [*]
    Unknown --> [*]
```

The state diagram represents the broader set in `ChatApprovalPartStatus`; not every transition is enforced by this type-only module.

## Appearance And Connection State

### Chat Appearance

`CHAT_APPEARANCE` offers two visual generations:

- `classic`: the default treatment for existing Mingo and administrative views.
- `v2`: the Fae chat version 2 treatment, including the documented author-label, avatar, spacing, and in-thread information or error presentation changes.

`ChatAppearance` allows a host surface to opt into a known visual contract without encoding layout logic in the type module.

### Connection Status

`CONNECTION_STATUS` describes connection lifecycle state with six values:

| Value | Meaning |
| --- | --- |
| `connecting` | An initial connection attempt is in progress. |
| `connected` | The connection is available. |
| `disconnected` | The connection is not currently available. |
| `reconnecting` | The client is attempting to restore a connection. |
| `closed` | The connection was closed. |
| `error` | The connection encountered an error state. |

```mermaid
flowchart LR
    Connecting["Connecting"] --> Connected["Connected"]
    Connected --> Disconnected["Disconnected"]
    Disconnected --> Reconnecting["Reconnecting"]
    Reconnecting --> Connected
    Connected --> Closed["Closed"]
    Connecting --> Error["Error"]
    Reconnecting --> Error
    Error --> Reconnecting
```

This is a vocabulary for consumers such as transport adapters and connection indicators. It does not implement retry timing, recovery, or event dispatch.

## Quick Actions

`QuickAction` is the minimal shape for a suggested or contextual action:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable identifier used by the host to recognize the action. |
| `text` | `string` | Display label shown to the user. |

The module deliberately leaves execution behavior to the consuming component or hook. A quick action carries identity and presentation text, not a callback, route, payload, or permission policy.

## Typical Composition

The following example shows how the exported constants and types can be composed in a consumer. It is illustrative of the public shapes in the source file; the module does not provide a factory function.

```typescript
import {
  APPROVAL_STATUS,
  CHAT_TYPE,
  CONNECTION_STATUS,
  OWNER_TYPE,
  type MessageOwner,
  type QuickAction,
} from './chat.types'

const chatType = CHAT_TYPE.ADMIN
const connection = CONNECTION_STATUS.CONNECTED

const owner: MessageOwner = {
  type: OWNER_TYPE.ASSISTANT,
  model: 'assistant-model-id',
  modelName: 'Assistant Model',
  providerName: 'Provider',
}

const action: QuickAction = {
  id: 'open-ticket',
  text: 'Open ticket',
}

const approval = APPROVAL_STATUS.PENDING
```

Consumers should import the runtime constant when they need a value at runtime and import the type when they only need compile-time checking. The `as const` declarations ensure that values such as `CHAT_TYPE.ADMIN` remain literal types instead of widening to arbitrary strings.

## Design Characteristics

### Single Source Of Literal Values

Each union type is derived from its corresponding constant object. This keeps runtime comparisons and compile-time types aligned and avoids separately maintained string unions.

### Deliberate Optionality

`MessageOwner` supports several owner categories with different metadata requirements. Optional properties express that variability without forcing unrelated fields onto every sender.

### Separation Of Concerns

The module contains no React components, hooks, network clients, reducers, persistence adapters, or side effects. This makes it suitable as a low-level contract for those higher-level layers.

### Client-Safe Approval Vocabulary

Approval block variants and part statuses make visibility and incomplete outcomes explicit. A consumer can choose a client-safe representation and distinguish local approval from server-confirmed completion.

## Integration Considerations

- Treat the literal values as stable protocol vocabulary when communicating with other chat layers.
- Branch on `MessageOwner.type` before reading owner-specific optional metadata.
- Do not expose raw approval commands or scripts in a client variant; the source contract explicitly reserves those details for administrative views.
- Handle `approving`, `failed`, and `unknown` distinctly when rendering or reconciling approval parts.
- Keep connection transitions in the transport or state layer; this module only names the possible states.
- Keep quick-action execution outside `QuickAction`; the type intentionally contains no behavior.
- Resolve relative owner avatar URLs in the host application as documented by the interface comments.

## Source Reference

- [`openframe-frontend-core/src/components/chat/types/chat.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/chat.types.ts)
