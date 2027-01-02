# Jetstream Account

The Jetstream Account module models account-level usage, quotas, request statistics, and storage tiers returned by the NATS JetStream API. It is a data-only Rust module in the `async_nats` library. OpenFrame clients consume this library through the OpenFrame OSS Library distribution.

The module does not create streams, consumers, or requests itself. Instead, it provides strongly typed, Serde-compatible structures for decoding account information and, where supported, encoding request statistics.

Source implementation: [`async-nats/src/jetstream/account.rs`](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/account.rs)

## Module Role

Jetstream Account is the account-observability portion of the broader JetStream client surface. Its types describe the resource envelope within which stream and consumer operations run:

- `Account` is the top-level account snapshot.
- `Limits` describes quotas and required stream settings.
- `Requests` records API request totals and, on newer server feature builds, API level and in-flight calls.
- `Tier` describes usage and limits for a named storage tier.

The module is intentionally independent of transport and command execution. A higher-level JetStream context or service obtains the server response; this module supplies the response model.

## Architecture Overview

```mermaid
flowchart LR
    Server["JetStream Server"] -->|"Account API response"| Decoder["Serde Decoder"]
    Decoder --> Account["Account"]
    Account --> Limits["Limits"]
    Account --> Requests["Requests"]
    Account --> Tiers["Named Tier Map"]
    Tiers --> Tier["Tier"]
    Account --> Client["OpenFrame Client"]
```

The central relationship is aggregation: `Account` contains one `Limits` value, one `Requests` value, and zero or more named `Tier` values. `Tier` also contains a `Limits` value because tier-specific constraints may differ from account-wide constraints.

## Data Model

### Account

`Account` is the top-level, non-serializable account snapshot. Its fields represent current resource consumption, reservations, active resource counts, server domain, account-wide limits, API request statistics, and optional tier data.

| Field | Rust type | Meaning |
| --- | --- | --- |
| `memory` | `u64` | Memory storage currently used for stream message storage. |
| `storage` | `u64` | File storage currently used for stream message storage. |
| `reserved_memory` | `u64` | Memory bytes reserved for the account by the server. |
| `reserved_storage` | `u64` | Disk bytes reserved for the account by the server. |
| `streams` | `usize` | Number of active streams. |
| `consumers` | `usize` | Number of active consumers. |
| `domain` | `Option<String>` | JetStream domain containing the account, when supplied by the server. |
| `limits` | `Limits` | Account-wide quotas and stream configuration requirements. |
| `requests` | `Requests` | API request counters, decoded from the wire field named `api`. |
| `tiers` | `HashMap<String, Tier>` | Named storage-tier usage and limits. Defaults to an empty map when absent. |

`Account` derives `Debug`, `Default`, `Deserialize`, `Clone`, and `PartialEq`. It is therefore suitable for response decoding, diagnostics, default construction in tests, and value comparison.

### Limits

`Limits` expresses the maximum resources available to an account or tier. Most quota fields use `Option<i64>` because the server can represent an unlimited or unspecified quota with a negative value. The custom `negative_as_none` deserializer converts any negative incoming integer to `None`.

| Field | Rust type | Meaning |
| --- | --- | --- |
| `max_memory` | `Option<i64>` | Maximum memory storage for stream messages. |
| `max_storage` | `Option<i64>` | Maximum file storage for stream messages. |
| `max_streams` | `Option<i64>` | Maximum number of streams. |
| `max_consumers` | `Option<i64>` | Maximum number of consumers. |
| `max_bytes_required` | `bool` | Whether streams must specify `max_bytes`. |
| `max_ack_pending` | `i64` | Maximum outstanding acknowledgements configurable for a consumer. |
| `memory_max_stream_bytes` | `Option<i64>` | Maximum size of an individual memory-backed stream. |
| `storage_max_stream_bytes` | `Option<i64>` | Maximum size of an individual storage-backed stream. |

`Limits` derives `Debug`, `Default`, `Deserialize`, `Clone`, `Copy`, `PartialEq`, and `Eq`. It is decoded from server data and can be copied because it contains only scalar values.

### Requests

`Requests` tracks account API activity and derives both `Serialize` and `Deserialize`. Its wire representation uses the following fields:

| Field | Rust type | Meaning |
| --- | --- | --- |
| `total` | `u64` | Total requests received for the account. |
| `errors` | `u64` | Requests that produced an error response. |
| `level` | `usize` | API level, compiled only with the `server_2_11` feature. |
| `inflight` | `u64` | Currently in-flight API calls, compiled only with the `server_2_11` feature. |

The `level` and `inflight` fields use `serde(default)` when the `server_2_11` feature is enabled. This allows older responses that omit those fields to decode using their type defaults.

### Tier

`Tier` represents usage for one entry in `Account::tiers`. The map key identifies the tier, while the value contains the same broad usage dimensions as `Account`, plus tier-specific limits.

| Field | Rust type | Meaning |
| --- | --- | --- |
| `memory` | `u64` | Memory storage used by the tier. |
| `storage` | `u64` | File storage used by the tier. |
| `reserved_memory` | `u64` | Memory bytes reserved for the account on the tier. |
| `reserved_storage` | `u64` | Disk bytes reserved for the account on the tier. |
| `streams` | `usize` | Active streams associated with the tier. |
| `consumers` | `usize` | Active consumers associated with the tier. |
| `limits` | `Limits` | Limits imposed on the tier. |

`Tier` derives `Debug`, `Default`, `Deserialize`, `Clone`, `Copy`, `PartialEq`, and `Eq`.

## Serialization And Compatibility

The module is primarily a deserialization boundary:

1. A JetStream account response arrives as structured server data.
2. Serde maps the response into `Account`.
3. The `api` response member is renamed to the Rust field `requests`.
4. Missing `tiers` data becomes an empty `HashMap`.
5. Negative quota values become `None` for fields using `negative_as_none`.
6. Consumers inspect usage and limits without handling wire-format details.

The only type that supports serialization is `Requests`. Its serialized field names follow the Rust field names unless a Serde attribute changes them. On server feature builds that include `server_2_11`, `level` and `inflight` are present in the Rust type and default when omitted during deserialization.

```rust
use async_nats::jetstream::account::{Account, Limits, Requests, Tier};

fn summarize(account: &Account) -> (usize, usize, Option<i64>) {
    (
        account.streams,
        account.consumers,
        account.limits.max_streams,
    )
}

fn request_error_count(requests: &Requests) -> u64 {
    requests.errors
}

fn tier_limit(tier: &Tier) -> Option<i64> {
    tier.limits.max_storage
}

fn unlimited_memory(limits: &Limits) -> bool {
    limits.max_memory.is_none()
}
```

The example demonstrates inspection only. It does not issue an API request or mutate server state.

## Account Inspection Flow

```mermaid
sequenceDiagram
    participant Client as OpenFrame Client
    participant JetStream as JetStream Context
    participant Server as JetStream Server
    participant Decoder as Serde Decoder
    Client->>JetStream: Request account information
    JetStream->>Server: Send account API request
    Server-->>JetStream: Return account payload
    JetStream->>Decoder: Decode response
    Decoder-->>JetStream: Produce Account
    JetStream-->>Client: Expose usage and limits
```

Jetstream Account participates at the decoding and inspection stages. Transport, subject construction, authentication, and request scheduling belong to the surrounding JetStream client layers rather than to this module.

## Quota Interpretation

When evaluating a quota, callers should distinguish between a concrete limit and an unavailable or unlimited limit:

- `Some(value)` represents the non-negative numeric value decoded from the response.
- `None` for a field handled by `negative_as_none` means the incoming value was negative and is treated as unlimited or unspecified by this model.
- `max_ack_pending` is not optional. Its value is retained as an `i64`, including any server-provided sentinel value.
- `storage_max_stream_bytes` is an `Option<i64>` but does not use `negative_as_none`; its incoming value is preserved by the default Serde behavior.

This difference is important when presenting limits or calculating remaining capacity. Application code should not assume that all optional fields use identical server-sentinel semantics.

## Feature-Gated Fields

The `server_2_11` Cargo feature controls two members of `Requests`:

- `level`, which reports the account API level.
- `inflight`, which reports the number of currently in-flight API calls.

Both fields are annotated with `serde(default)` so a response from a server that does not provide them can still be decoded when the feature is enabled. Code that uses these members should compile and test against the same feature set used by the consuming application.

## Operational Considerations

### Capacity Reporting

`memory` and `storage` describe current usage, while `reserved_memory` and `reserved_storage` describe server reservations. They are not interchangeable. A dashboard or admission decision should label these values separately.

### Account And Tier Views

The top-level `Account::limits` describes account-wide constraints. Entries in `Account::tiers` provide a more granular view and carry their own `Limits`. Consumers should select the appropriate scope before comparing usage with a limit.

### Missing Data

An absent `tiers` member is normalized to an empty map. An absent `domain` remains `None`. These states should be preserved in user interfaces and diagnostics rather than rendered as fabricated values.

### Numeric Units

The source types store storage and reservation quantities as byte counts represented by unsigned integers. The module does not perform unit conversion or formatting; presentation layers should apply any human-readable conversion explicitly.

## Component Reference

| Component | Responsibility | Derives |
| --- | --- | --- |
| `Account` | Top-level account usage, quotas, request statistics, domain, and tiers. | `Debug`, `Default`, `Deserialize`, `Clone`, `PartialEq` |
| `Limits` | Account or tier quota model. | `Debug`, `Default`, `Deserialize`, `Clone`, `Copy`, `PartialEq`, `Eq` |
| `Requests` | API request counters and optional server-version fields. | `Debug`, `Default`, `Serialize`, `Deserialize`, `Clone`, `Copy`, `PartialEq`, `Eq` |
| `Tier` | Usage and quotas for one named storage tier. | `Debug`, `Default`, `Deserialize`, `Clone`, `Copy`, `PartialEq`, `Eq` |
| `negative_as_none` | Converts negative incoming quota values to `None`. | Private helper |

## Relationship To The OpenFrame Library

The module comes from the `async_nats` artifact supplied by the NATS Rust Client repository. In the OpenFrame OSS Library ecosystem, the Rust client dependency is pinned to `async_nats` version `0.53.1`; OpenFrame clients use the assembled client functionality at runtime. Jetstream Account is therefore a shared response model at the boundary between NATS JetStream account APIs and OpenFrame client code.

Because the module exposes public Rust types, changes to field names, Serde attributes, feature gates, or sentinel handling can affect downstream OpenFrame consumers even when no request behavior changes.

## Maintenance Guidance

When changing this module:

1. Preserve the server wire names, especially the `api` to `requests` mapping.
2. Treat changes to `Option` behavior as compatibility-sensitive.
3. Keep feature-gated fields compatible with responses from older servers.
4. Add decoding coverage for omitted fields, negative quota values, and tier maps.
5. Verify downstream clients that inspect account usage or limits.

Jetstream Account is small in implementation size but high in compatibility responsibility: it defines how server-reported account state becomes a stable client-facing Rust model.
