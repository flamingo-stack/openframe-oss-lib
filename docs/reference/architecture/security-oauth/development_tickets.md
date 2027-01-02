# Development Tickets

The Development Tickets module provides an in-memory, single-use handoff mechanism for OAuth token responses. It creates a short-lived opaque ticket, stores the associated tokens, and allows the ticket to be consumed exactly once while it remains valid. The implementation is the default Spring component used when an application does not provide another `OAuthDevTicketStore` implementation.

This module contains one core component:

- `InMemoryOAuthDevTicketStore` in `com.openframe.security.oauth.service`

The component belongs to the `security-oauth` area of the OpenFrame OSS Library and implements the `OAuthDevTicketStore` contract. The contract and the `TokenResponse` type are referenced by the implementation but are not included in the supplied component set, so their complete API details are outside this document.

## Purpose and Responsibilities

Development Tickets isolates short-lived OAuth token exchange state from the caller-facing flow. Rather than exposing the token response directly through every handoff step, a caller can create an opaque ticket and later redeem it for the original response.

The module is responsible for:

- Generating a random ticket identifier with `UUID.randomUUID()`.
- Associating each identifier with a `TokenResponse` and an absolute expiration time.
- Applying a configurable time-to-live to newly created tickets.
- Returning a ticket identifier reactively through `Mono<String>`.
- Removing a ticket when it is consumed, making successful redemption single-use.
- Rejecting tickets that are missing or expired through an empty `Mono`.
- Evicting expired entries when a new ticket is created.
- Providing a constructor that accepts an explicit `Duration` and `Clock` for deterministic testing or controlled runtime behavior.

The module does not persist tickets to a database, replicate them between instances, or refresh OAuth tokens. Its state exists only in the process that created it.

## Architecture Overview

`InMemoryOAuthDevTicketStore` is a Spring-managed adapter around a concurrent in-memory map. The map holds private `Ticket` records, each containing the original token response and an expiration instant.

```mermaid
flowchart TD
    Caller["OAuth Flow Caller"] --> Store["InMemoryOAuthDevTicketStore"]
    Store --> Contract["OAuthDevTicketStore Contract"]
    Store --> Map["ConcurrentHashMap Ticket Store"]
    Map --> Ticket["Ticket Record"]
    Ticket --> Tokens["TokenResponse"]
    Ticket --> Expiry["Expiration Instant"]
    Store --> Clock["UTC Clock"]
```

The implementation is deliberately small: the store owns lifecycle decisions, while the token response remains an opaque value from the perspective of this component.

## Spring Registration and Replacement

The class is annotated with `@Component`, so Spring can discover it automatically. It is also annotated with `@ConditionalOnMissingBean`:

```java
@ConditionalOnMissingBean(
    value = OAuthDevTicketStore.class,
    ignored = InMemoryOAuthDevTicketStore.class
)
```

This condition makes the in-memory implementation a default rather than an unconditionally enforced implementation. An application can provide another `OAuthDevTicketStore` bean, such as a shared or durable implementation, and Spring can select that implementation instead.

The default Spring constructor reads the following property:

```text
openframe.gateway.oauth.dev-ticket-ttl-seconds
```

If the property is absent, the default TTL is 120 seconds. The configured number is converted to a `Duration` in seconds, and the default constructor uses `Clock.systemUTC()`.

## State Model

Each stored entry has the following shape:

```text
Ticket identifier -> Ticket(TokenResponse tokens, Instant expiresAt)
```

The private `Ticket` record exposes one expiration rule: a ticket is expired when the current instant is equal to or later than `expiresAt`. In other words, validity is strictly bounded by the configured TTL.

```mermaid
stateDiagram-v2
    [*] --> Stored: createTicket
    Stored --> Consumed: consumeTicket with valid identifier
    Stored --> Expired: current time reaches expiresAt
    Expired --> Removed: createTicket cleanup or consumeTicket lookup
    Consumed --> Removed: atomic map removal
    Removed --> [*]
```

An expired entry that is never accessed remains in the map until a later ticket creation triggers the expired-entry cleanup pass. This is acceptable for the intended short-lived development store, but it means the map is not a continuously self-cleaning scheduler-backed cache.

## Ticket Creation Flow

`createTicket(TokenResponse tokens)` performs the following operations:

1. Reads the current time from the injected `Clock`.
2. Removes entries whose expiration time is at or before that time.
3. Generates a new UUID string.
4. Stores a `Ticket` containing the supplied token response and `now + ttl`.
5. Returns the new identifier using `Mono.just`.

```mermaid
flowchart TD
    Start["Create Ticket Request"] --> Now["Read Current Instant"]
    Now --> Cleanup["Remove Expired Entries"]
    Cleanup --> Generate["Generate UUID Identifier"]
    Generate --> Store["Store Tokens and Expiration"]
    Store --> Return["Return Mono of Ticket Identifier"]
```

The cleanup occurs before the new entry is added, so the new ticket is not accidentally considered by the cleanup pass. Ticket identifiers are generated independently for each request and are not derived from token contents.

## Ticket Consumption Flow

`consumeTicket(String ticketId)` is intentionally destructive. It first removes the identifier from the map, then validates the removed ticket:

1. Remove the entry for the supplied identifier.
2. If no entry exists, return an empty `Mono`.
3. If the entry exists but is expired, filter it out and return an empty `Mono`.
4. If the entry is still valid, return its `TokenResponse` in a `Mono`.

```mermaid
sequenceDiagram
    participant Caller as Caller
    participant Store as InMemoryOAuthDevTicketStore
    participant Map as ConcurrentHashMap
    participant Clock as Clock
    Caller->>Store: consumeTicket(ticketId)
    Store->>Map: remove(ticketId)
    alt Entry missing
        Map-->>Store: null
        Store-->>Caller: Empty Mono
    else Entry found
        Store->>Clock: instant()
        alt Ticket expired
            Store-->>Caller: Empty Mono
        else Ticket valid
            Store-->>Caller: Mono<TokenResponse>
        end
    end
```

Because removal happens before expiration filtering, an expired ticket cannot be retried after a failed consumption attempt. A valid ticket is also unavailable after its first successful consumption.

## Concurrency and Atomicity

The backing store is a `ConcurrentHashMap`, allowing concurrent callers to create and consume tickets without using an explicit lock around the entire component.

The key single-use operation is the map removal performed by `consumeTicket`. A successful removal transfers ownership of the entry to the consuming operation; a later consumer finds no entry for the same identifier. The expiration check occurs after removal, so concurrent consumers cannot both receive the same token response through this method.

Creation also performs an expiration cleanup pass using `removeIf`. Since the map is concurrent, cleanup is safe for concurrent map access, but callers should treat cleanup as best-effort under concurrent activity rather than as a globally synchronized maintenance operation.

## Reactive API Behavior

The implementation uses Reactor `Mono` as a lightweight result wrapper:

| Operation | Result when successful | Result when unavailable |
|---|---|---|
| `createTicket` | `Mono<String>` containing a new UUID ticket | The method normally emits a ticket immediately |
| `consumeTicket` | `Mono<TokenResponse>` containing the stored response | Empty `Mono` for an unknown or expired ticket |

No asynchronous I/O is performed by this implementation. The reactive return types allow the store to fit into a broader reactive OAuth flow and leave room for replacement implementations that may use a remote store.

## Configuration

The Spring-managed constructor supports one configuration property:

| Property | Type | Default | Meaning |
|---|---|---:|---|
| `openframe.gateway.oauth.dev-ticket-ttl-seconds` | `long` | `120` | Number of seconds a newly created ticket remains valid |

The configured value is passed to `Duration.ofSeconds`. Deployments should therefore provide a positive, operationally appropriate TTL and should avoid treating these tickets as durable credentials.

The explicit constructor has the following shape:

```java
public InMemoryOAuthDevTicketStore(Duration ttl, Clock clock)
```

Supplying a fixed `Clock` makes boundary behavior testable. For example, a test can create a ticket at a known instant, advance the clock to exactly `expiresAt`, and verify that consumption returns an empty `Mono`.

## Security and Operational Considerations

Development Tickets carry OAuth token responses in process memory. The implementation has several important operational characteristics:

- **Process-local state:** A ticket created by one application instance cannot be consumed by another instance unless traffic is pinned to the creating instance.
- **Ephemeral state:** All tickets disappear when the process restarts.
- **Opaque identifiers:** Ticket IDs are random UUID strings and do not encode the token response.
- **Single-use redemption:** Consumption removes the entry before returning the response.
- **Bounded validity:** Expiration is enforced during consumption, even if cleanup has not yet run.
- **Memory cleanup:** Expired entries are removed during ticket creation and when an expired entry is explicitly consumed.
- **Token handling:** The associated `TokenResponse` remains in memory while the ticket is stored. Logging or exposing ticket contents should therefore be avoided.

For a multi-instance deployment, a shared implementation of `OAuthDevTicketStore` is generally more appropriate. The conditional bean registration is designed to permit that substitution without changing callers of the contract.

## Failure and Boundary Behavior

The implementation does not throw a special exception for an unknown or expired ticket. Both cases produce an empty `Mono<TokenResponse>`, which lets the surrounding reactive flow decide how to translate the absence into an OAuth or HTTP response.

Expiration uses an inclusive boundary:

```text
valid when currentTime < expiresAt
expired when currentTime >= expiresAt
```

A ticket with a zero TTL is therefore expired at creation time for practical purposes. Negative TTL values create already-expired tickets and should not be used in normal configuration.

## Component Interaction Summary

```mermaid
flowchart LR
    OAuthFlow["OAuth Handoff Flow"] -->|"createTicket(tokens)"| Store["InMemoryOAuthDevTicketStore"]
    Store -->|"UUID and expiration"| Memory["Process Memory"]
    OAuthFlow -->|"consumeTicket(ticketId)"| Store
    Store -->|"valid response"| OAuthFlow
    Store -->|"missing or expired"| Empty["Empty Mono"]
    Config["Spring Configuration"] -->|"TTL seconds"| Store
    Time["UTC Clock"] -->|"current instant"| Store
```

The module is therefore a boundary component: the OAuth flow owns when a ticket is created or consumed, while the store owns identifier generation, expiration, and one-time state transitions.

## Extension and Maintenance Guidance

When changing this module, preserve the following behavioral contract unless the surrounding OAuth flow is intentionally updated:

1. Ticket identifiers must not reveal token contents.
2. A ticket must not produce a token response more than once.
3. Expired tickets must not be returned by `consumeTicket`.
4. Creation must apply the configured TTL consistently.
5. The default implementation must remain replaceable by another `OAuthDevTicketStore` bean.
6. Reactive callers should continue to receive an empty `Mono` for unavailable tickets rather than a token response with an invalid state.

Potential enhancements, such as scheduled eviction, a distributed backing store, or explicit metrics, should retain the same contract-level semantics. In particular, a replacement implementation must preserve single-use consumption and expiration enforcement across concurrent requests.
