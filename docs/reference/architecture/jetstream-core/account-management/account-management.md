# Account Management

The Account Management module models JetStream account usage, quotas, request telemetry, and tier-level statistics returned by the NATS server. It is implemented in the `async_nats` dependency and is consumed at runtime by OpenFrame clients through the NATS client library.

The module is a data-model layer rather than an active account-management service. It does not create accounts, enforce limits, or issue requests itself. Instead, it provides strongly typed Rust structures for deserializing account information and, for request counters, serializing compatible payloads.

**Source:** [NATS `account.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/account.rs)

## Purpose and Scope

Account Management represents four related concepts:

- **Account** — the complete account snapshot, including usage, domain, limits, API counters, and tiers.
- **Limits** — configured ceilings for storage, streams, consumers, acknowledgements, and stream sizes.
- **Requests** — API request totals, error totals, and optional server-version-specific request metadata.
- **Tier** — usage and limits for one named storage or resource tier.

The types are intentionally lightweight. They derive common comparison and construction traits so callers can inspect snapshots, compare them in tests, copy the smaller value objects, and use default values when a response is absent or being assembled incrementally.

## Position in the Runtime Architecture

The source belongs to the `async_nats` JetStream implementation supplied by the NATS Rust Client. OpenFrame code consumes the published client library; the Account Management types sit below the application-facing JetStream context and above the wire-format response.

```mermaid
flowchart LR
    Server["NATS JetStream Server"] -->|"Account response payload"| Client["async_nats Client"]
    Client -->|"Deserialization"| Account["Account Management"]
    Account --> Context["JetStream Context"]
    Context --> OpenFrame["OpenFrame Client"]
    Account --> Usage["Usage and quota inspection"]
    Account --> Telemetry["Request telemetry"]
```

The module does not own the request transport. Transport, authentication, JetStream context creation, and account-query orchestration are responsibilities of surrounding NATS client components. Account Management supplies the structured result those components can expose to OpenFrame code.

## Data Model

An `Account` is the aggregate root for a snapshot. Its scalar usage fields describe the account as a whole, while `limits`, `requests`, and `tiers` provide structured details.

```mermaid
classDiagram
    class Account {
        +u64 memory
        +u64 storage
        +u64 reserved_memory
        +u64 reserved_storage
        +usize streams
        +usize consumers
        +Option~String~ domain
        +Limits limits
        +Requests requests
        +HashMap~String,Tier~ tiers
    }
    class Limits {
        +Option~i64~ max_memory
        +Option~i64~ max_storage
        +Option~i64~ max_streams
        +Option~i64~ max_consumers
        +bool max_bytes_required
        +i64 max_ack_pending
        +Option~i64~ memory_max_stream_bytes
        +Option~i64~ storage_max_stream_bytes
    }
    class Requests {
        +u64 total
        +u64 errors
        +usize level
        +u64 inflight
    }
    class Tier {
        +u64 memory
        +u64 storage
        +u64 reserved_memory
        +u64 reserved_storage
        +usize streams
        +usize consumers
        +Limits limits
    }
    Account *-- Limits
    Account *-- Requests
    Account *-- Tier
    Tier *-- Limits
```

### Account

`Account` contains the complete account-level snapshot:

| Field | Meaning |
| --- | --- |
| `memory` | Memory storage currently used for stream messages, in bytes. |
| `storage` | File storage currently used for stream messages, in bytes. |
| `reserved_memory` | Memory reserved for the account on the server, in bytes. |
| `reserved_storage` | Disk reserved for the account on the server, in bytes. |
| `streams` | Number of active streams. |
| `consumers` | Number of active consumers. |
| `domain` | Optional JetStream domain containing the account. |
| `limits` | Account-level quotas and stream-size constraints. |
| `requests` | API request counters, exposed under the wire key `api`. |
| `tiers` | Named tier snapshots keyed by server-provided tier names. |

`Account` derives `Debug`, `Default`, `Deserialize`, `Clone`, and `PartialEq`. It is not `Copy`, because it owns the optional domain string and tier map.

### Limits

`Limits` captures the constraints imposed on an account or tier. Most capacity and count fields are `Option<i64>` because the deserializer converts negative sentinel values to `None`.

| Field | Meaning |
| --- | --- |
| `max_memory` | Maximum memory used by stream messages. |
| `max_storage` | Maximum file storage used by stream messages. |
| `max_streams` | Maximum number of streams. |
| `max_consumers` | Maximum number of consumers. |
| `max_bytes_required` | Whether created streams must set `max_bytes`. |
| `max_ack_pending` | Maximum outstanding acknowledgements configurable for a consumer. |
| `memory_max_stream_bytes` | Maximum size of one memory-backed stream. |
| `storage_max_stream_bytes` | Maximum size of one storage-backed stream. |

`Limits` derives `Debug`, `Default`, `Deserialize`, `Clone`, `Copy`, `PartialEq`, and `Eq`. The signed integer type is retained for compatibility with the response representation, while optional fields provide a semantic distinction between a concrete non-negative limit and an unlimited or unspecified value.

#### Negative Limit Normalization

The private `negative_as_none` deserializer reads an `i64`. Values below zero become `None`; zero and positive values become `Some(value)`. This conversion is applied to `max_memory`, `max_storage`, `max_streams`, `max_consumers`, and `memory_max_stream_bytes`.

`storage_max_stream_bytes` is not annotated with that custom deserializer in the source. Consequently, it is deserialized directly as `Option<i64>` and does not receive the same negative-sentinel normalization in this module.

```mermaid
flowchart TD
    Wire["Encoded limit value"] --> Decode["Deserialize as i64"]
    Decode --> Check{"Value is negative?"}
    Check -->|"Yes"| NoneValue["Return None"]
    Check -->|"No"| SomeValue["Return Some(value)"]
    NoneValue --> LimitField["Normalized Limits field"]
    SomeValue --> LimitField
```

### Requests

`Requests` records account-level API activity:

- `total` is the total number of requests received.
- `errors` is the total number of requests that produced an error response.
- `level` is the API level when the `server_2_11` feature is enabled.
- `inflight` is the current number of in-flight API calls when the `server_2_11` feature is enabled.

The `level` and `inflight` fields are compiled only with the `server_2_11` feature and use `serde(default)`. This allows payloads from servers that omit those fields to deserialize with their type defaults. `Requests` derives `Serialize` as well as `Deserialize`, unlike `Account`, `Limits`, and `Tier`.

The Rust field `requests` on `Account` maps to the wire property `api` through `#[serde(rename = "api")]`. Callers should use `account.requests`; they do not need to address the wire-level name directly.

### Tier

`Tier` holds the same principal usage and count categories as `Account`, but represents one named entry in the account's `tiers` map. It includes its own `Limits`, allowing the server to report tier-specific quotas alongside tier-specific consumption.

`Tier` derives `Debug`, `Default`, `Deserialize`, `Clone`, `Copy`, `PartialEq`, and `Eq`. Its fields are all copyable value types, so a tier snapshot can be copied without transferring ownership.

## Deserialization and Response Flow

Account data arrives as a server response and is transformed into the nested model in a predictable sequence.

```mermaid
sequenceDiagram
    participant Server as NATS Server
    participant Transport as async_nats Transport
    participant Decoder as Serde Decoder
    participant Model as Account Management
    participant App as OpenFrame Client
    Server->>Transport: Return JetStream account payload
    Transport->>Decoder: Provide response bytes
    Decoder->>Model: Deserialize Account fields
    Model->>Model: Normalize configured negative limits
    Model->>Model: Map api to requests
    Model-->>App: Expose typed account snapshot
```

The model layer does not validate business policy beyond the field-level normalization described above. For example, it stores usage and limits; it does not decide whether a new stream or consumer should be accepted.

## Usage Patterns

### Inspect Account Usage

A caller can read aggregate usage and compare it with an optional quota without interpreting the raw wire payload.

```rust
use async_nats::jetstream::account::Account;

fn account_summary(account: &Account) -> (u64, u64, usize, usize) {
    (
        account.memory,
        account.storage,
        account.streams,
        account.consumers,
    )
}
```

### Check an Optional Limit

Optional limits should be handled as potentially absent rather than assumed to be zero.

```rust
use async_nats::jetstream::account::Limits;

fn within_stream_limit(limits: &Limits, current: i64) -> bool {
    match limits.max_streams {
        Some(maximum) => current <= maximum,
        None => true,
    }
}
```

This interpretation is appropriate for fields normalized by `negative_as_none`: `None` means the server supplied a negative sentinel that represents no concrete limit in the model.

### Examine Named Tiers

Tier names are dynamic and are preserved as the keys supplied by the server.

```rust
use async_nats::jetstream::account::Account;

fn active_tier_count(account: &Account) -> usize {
    account.tiers.len()
}
```

Callers should not assume that a particular tier key exists. An account can have no tiers, one tier, or multiple server-defined tier names.

## Invariants and Compatibility Details

- All usage counters represented as `u64` are non-negative by type.
- Stream and consumer counts use `usize`, matching the source model rather than a fixed wire integer width.
- Optional account domains may be absent.
- `Account::requests` is populated from the response property named `api`.
- Missing `tiers` data defaults to an empty `HashMap` because the field uses `serde(default)`.
- Missing `level` and `inflight` values default when the `server_2_11` feature is enabled.
- Negative values are normalized only on the fields explicitly annotated with `negative_as_none`.
- The types contain no asynchronous methods, network handles, locks, or mutable global state.

## Error and Edge-Case Handling

Deserialization errors from malformed or type-incompatible payloads are returned by Serde to the surrounding NATS client operation. Account Management does not replace those errors with custom domain errors.

When consuming a snapshot:

1. Treat `None` limits as an absent concrete limit, not as a numeric zero.
2. Treat `domain: None` as a valid account state.
3. Use the `tiers` map defensively because tier names and presence are server-defined.
4. Avoid assuming that feature-gated request fields are present in every server response.
5. Keep `storage_max_stream_bytes` behavior distinct from the other normalized limits because the source does not apply the custom deserializer to that field.

## Testing and Maintenance Guidance

Tests around this module should focus on serialized response shapes and boundary values:

- A negative value for each annotated limit becomes `None`.
- Zero remains `Some(0)` for normalized limit fields.
- Positive values remain unchanged.
- The `api` response property populates `Account::requests`.
- Missing `tiers` produces an empty map.
- Feature-gated `level` and `inflight` fields default when omitted.
- Tier usage and tier limits deserialize independently of account-level usage.
- `storage_max_stream_bytes` follows its direct `Option<i64>` deserialization behavior.

Because the module is a shared library data contract, changes to field names, Serde attributes, feature gates, or sentinel handling can affect every OpenFrame client that consumes the NATS client artifact. Preserve wire compatibility unless a coordinated migration is intended.

## Summary

Account Management is the typed JetStream account snapshot model used by OpenFrame's NATS client path. `Account` aggregates usage, domain, limits, API request counters, and named tiers. `Limits` translates selected negative server sentinels into optional values, `Requests` reports API activity with optional server-version fields, and `Tier` supplies per-tier usage and quota data. The module remains deliberately focused on representation and deserialization, leaving transport and policy decisions to the surrounding JetStream and application layers.
