# Api Security

The Api Security module is the authorization boundary for the OpenFrame API service. It translates authenticated requests into caller identity and access decisions, applies area-based permissions to GraphQL Relay nodes, protects customer-scoped operations, and enforces ownership rules for user and time-entry mutations.

The module is implemented in `com.openframe.api.security` and is designed to be used by Spring Security, GraphQL data fetchers, and authorization expressions. It does not authenticate requests itself. Instead, it consumes the `Authentication` supplied by the surrounding security configuration and delegates permission evaluation to the shared access model.

## Responsibilities

The Api Security module provides five related capabilities:

- **Caller resolution:** Identifies the person behind a JWT, API key, or delegated access context and distinguishes people from agents and devices.
- **Permission normalization:** Exposes the caller's resolved `Access` object and preserves compatibility with legacy `ADMIN` and `OWNER` authorities.
- **Node authorization:** Maps Relay node types to access areas and evaluates View or Manage permissions for node reads and assignments.
- **Scope enforcement:** Rejects GraphQL operations whose customer arguments name organizations outside the caller's customer scope before the data fetcher executes.
- **Ownership and resource rules:** Protects tags, time entries, and user changes using area permissions, caller identity, tenant-aware lookup, and resource ownership.

## Architecture Overview

The module sits between request authentication and API operations. Controllers and GraphQL data fetchers provide the operation boundary, while the shared security and Relay libraries provide authentication, access levels, permissions, node parsing, and customer restrictions.

```mermaid
flowchart LR
    Authentication["Spring Authentication"] --> CallerAccess["Caller Access"]
    Authentication --> CallerIds["Caller Identity"]
    GraphQL["GraphQL Field"] --> ScopeGuard["Customer Scope Instrumentation"]
    RelayId["Relay or Raw ID"] --> NodeAccess["Node Access"]
    RelayId --> Ownership["Ownership Checks"]
    AccessModel["Shared Access Model"] --> CallerAccess
    AccessModel --> NodeAccess
    AccessModel --> ScopeGuard
    AccessModel --> TagAccess["Tag Access"]
    AccessModel --> TimeEntryAccess["Time Entry Access"]
    AccessModel --> UserAccess["User Access"]
    CallerAccess --> Decision["Authorization Decision"]
    CallerIds --> Ownership
    NodeAccess --> Decision
    ScopeGuard --> Decision
    TagAccess --> Decision
    TimeEntryAccess --> Decision
    UserAccess --> Decision
```

## Component Catalogue

| Component | Form | Primary responsibility |
| --- | --- | --- |
| `CallerAccess` | Utility class | Resolves `Access`, role, caller identity, and legacy role compatibility from `Authentication`. |
| `CallerIds` | Package-private utility class | Extracts the person ID from a JWT while excluding agent identities. |
| `CustomerScopeInstrumentation` | Spring component | Performs a pre-fetch customer-scope check for non-trivial GraphQL fields. |
| `NodeAccess` | Spring component named `nodeAccess` | Authorizes Relay node reads and assignment reads or changes by node area. |
| `NodeAreas` | Package-private utility class | Maps Relay `NodeType` values to access `Area` values. |
| `OwnIds` | Package-private utility class | Safely normalizes raw and typed Relay IDs for ownership checks. |
| `TagAccess` | Spring component named `tagAccess` | Applies the area of the tagged entity to tag reads and tag management. |
| `TimeEntryAccess` | Spring component named `timeEntryAccess` | Controls time-entry creation, editing, reassignment, unlinking, and deletion. |
| `UserAccess` | Spring component named `userAccess` | Allows self-service user changes or tenant-scoped changes by Users and roles managers. |

## Authentication And Caller Identity

### Access Resolution

`CallerAccess.of(Authentication)` is the main normalization function. It follows this order:

1. A null authentication produces no access.
2. An authentication implementing `HasAccess` returns its resolved `Access` directly.
3. Other authentications are translated from their granted authorities.
4. Legacy `OWNER` and `ADMIN` authorities become built-in staff roles.
5. Unknown or absent legacy authorities produce no access.

This preserves one authorization behavior when `openframe.access.mode` is enabled or disabled. In access mode, the resolved access object is authoritative. In legacy mode, the recognized authorities are interpreted as the equivalent built-in role.

`CallerAccess.withRole` narrows the result to a person with a role. Device callers, Fae, system jobs, and callers without access do not produce a role-bearing result.

### Person Identity

`CallerAccess` and `CallerIds` deliberately exclude agent identities. A person may be represented by:

- A JWT whose principal is converted through `AuthPrincipal.fromJwt`.
- An `AuthPrincipal` already supplied by an access authentication context.
- The person who owns an API key.
- The person for whom Mingo is acting.

A device or agent token is not treated as a human caller. `requireUserId` throws `UnauthorizedException` when no authenticated person is present, while `isCaller` and `CallerIds.personId` return `false` or `null` for non-person callers.

```mermaid
flowchart TD
    Start["Authentication"] --> HasAuthentication{{"Authentication present?"}}
    HasAuthentication -->|"No"| NoPerson["No access and no person"]
    HasAuthentication -->|"Yes"| ResolvedAccess{{"Has resolved access?"}}
    ResolvedAccess -->|"Yes"| UseAccess["Use Access"]
    ResolvedAccess -->|"No"| Legacy["Read legacy authorities"]
    Legacy --> LegacyRole{{"OWNER or ADMIN?"}}
    LegacyRole -->|"Yes"| BuiltIn["Create built-in staff role"]
    LegacyRole -->|"No"| NoAccess["No access"]
    UseAccess --> Principal["Inspect principal"]
    BuiltIn --> Principal
    Principal --> Person{{"Person principal?"}}
    Person -->|"Yes"| PersonId["Expose person ID"]
    Person -->|"No"| NonPerson["Treat as device or agent"]
```

## Area-Based Node Authorization

`NodeAccess` is the authorization bean for operations that accept one or more Relay IDs, including node reads, collections of nodes, and item assignments.

### Node Reads

For a Relay ID with a known area, `canView` requires the area's View permission. For a node type without an area, or for an ID that is not a recognized Relay ID, the fallback is staff access. This reflects the catalogue rule that certain operational objects are not independently permissioned.

`canViewAll` applies the same decision to every ID and fails the complete operation if any ID is not viewable. A null list uses the staff fallback.

### Assignment Access

Assignments are attached to tickets, knowledge-base items, and incidents. `canViewItem` requires View on the stored item's area, while `canManageItem` requires Manage.

The assignment check is intentionally fail-closed:

- The claimed Relay type must be one of the assignable types.
- The stored type must match the claimed type.
- If the stored item cannot be identified, the caller must have the requested level in every assignable area and must not have a customer restriction.
- A caller restricted to selected customers must be able to see the stored item.
- An item with no matching area is denied rather than treated as unrestricted.

This prevents a caller from bypassing authorization by supplying an untyped ID, a Relay ID with a mismatched type, or an item that cannot be resolved.

## Relay ID Normalization

`OwnIds.rawIdOf` is shared by ownership checks. It accepts either a raw ID or a typed Relay ID and returns a raw ID only when:

- The input is non-blank.
- A Relay ID is either absent, or has the expected node type.
- The parsed Relay ID contains a non-blank raw ID.

Malformed IDs and IDs of the wrong type return an empty result instead of throwing. The operation that owns the authorization check remains responsible for reporting invalid input. This separation lets authorization predicates answer safely with “not allowed” without converting malformed input into an authorization exception.

## Customer Scope Enforcement

`CustomerScopeInstrumentation` is a GraphQL instrumentation component. It wraps every non-trivial data fetcher and evaluates `CustomerArguments.outsideScope` against the field arguments before invoking the original fetcher.

The behavior is:

1. Trivial fetchers are returned unchanged.
2. A non-trivial fetcher receives a wrapper.
3. The wrapper extracts customer identifiers from the GraphQL arguments.
4. If any identifier is outside the caller's scope, it throws Spring Security's `AccessDeniedException`.
5. Otherwise, the original fetcher executes normally.

This guard complements repository filtering. Mongo-backed lists and by-ID reads may already filter visible customers, but the instrumentation also covers writes and argument-driven operations that name a customer directly, such as remote access settings, guardrails, AI settings, and lock-screen messages.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant GraphQL as "GraphQL Engine"
    participant Guard as "Customer Scope Instrumentation"
    participant Fetcher as "Data Fetcher"
    participant Store as "Data Store"

    Client->>GraphQL: Submit field and arguments
    GraphQL->>Guard: Prepare non-trivial fetcher
    Guard->>Guard: Inspect customer arguments
    alt Customer is outside scope
        Guard-->>GraphQL: AccessDeniedException
        GraphQL-->>Client: Authorization failure
    else Customer is allowed
        Guard->>Fetcher: Invoke wrapped fetcher
        Fetcher->>Store: Execute operation
        Store-->>Fetcher: Return result
        Fetcher-->>GraphQL: Return field value
        GraphQL-->>Client: Return response
    end
```

## Tag Authorization

`TagAccess` derives authorization from the entity a tag labels rather than treating all tags as one global resource.

| Tag entity type | Access area | Read level | Management level |
| --- | --- | --- | --- |
| Device | Devices | View | Manage |
| Ticket | Tickets | View | Manage |
| Knowledge article | Knowledge base | View | Manage |
| Script | Script library | View | Manage |

`canView` checks the area for the supplied `TagEntityType`. `canManage` resolves the entity type name and checks Manage. `canManageTag` decodes the tag ID, loads the tag from `TagRepository`, and derives the area from the stored entity type.

Unknown entity types and unknown tags fall back to staff access. This allows the underlying operation to report invalid or missing resources while preventing an unknown tag classification from silently granting ordinary callers access.

Attaching or removing a tag is not authorized by tag management alone. Those actions change the tagged object and must be checked by the object's own authorization rule.

## Time-Entry Authorization

`TimeEntryAccess` distinguishes self-service time tracking from administrative changes.

### Global Changes

`changesEveryonesEntries` requires the legacy `ADMIN` authority. With access mode enabled, this authority is expected to be derived from the resolved Owner or Admin role rather than copied directly from an untrusted token. Owners and admins can therefore create, edit, move, unlink, or delete any user's time entry.

### Self-Service Changes

A caller with `TIME_ENTRIES_MANAGE` may operate on their own entries:

- `canCreate` allows creating an entry for the caller's own user ID.
- `canChange` allows editing an entry authored by the caller.
- A change may keep the entry assigned to the caller or explicitly assign it to the caller.
- Moving an entry to another user is denied for self-service callers.
- `isAuthor` loads the entry through `TimeEntryService` and compares its author to the JWT person ID.
- `isSelf` compares a normalized User Relay ID with the caller's person ID.

Unknown entries, wrong-type IDs, device callers, and callers without a person ID fail these predicates safely.

## User Authorization

`UserAccess` permits a user to change their own profile without requiring the broader Users and roles permission. For changes to another person, the caller must have `USERS_AND_ROLES_MANAGE`.

Before allowing a manager-level change, the component calls `UserAccessService.requirePerson` after decoding the user ID. This tenant-aware lookup ensures that a person from another tenant is not changed through a plain ID lookup. The service may raise `UserNotFoundException` when the ID does not identify a person in the current tenant.

Self checks accept raw IDs and User Relay IDs but reject blank values, IDs of another node type, device callers, and callers without a person identity.

## Authorization Decision Patterns

The module uses several consistent patterns across its components:

- **Delegate permission semantics:** `AccessCheck` decides whether an authentication has a permission or authority; the module supplies the relevant area and level.
- **Separate identity from access:** Caller identity is extracted independently from role and area checks.
- **Fail closed for ambiguous resources:** Unknown assignment types, mismatched Relay types, invisible customer-scoped items, and unresolved ownership do not grant access.
- **Leave input validation to operations:** Safe predicates return no authorization for malformed IDs while the owning operation remains responsible for invalid-input responses.
- **Preserve legacy compatibility:** `OWNER`, `ADMIN`, and the `/me` behavior remain aligned with the resolved access model.
- **Apply tenant boundaries before mutation:** User changes require a tenant-aware person lookup, and customer arguments are checked before GraphQL fetchers run.

## Request Decision Flow

```mermaid
flowchart TD
    Request["Authenticated API Request"] --> GraphQLField{{"GraphQL field?"}}
    GraphQLField -->|"Yes"| CustomerCheck["Check customer arguments"]
    GraphQLField -->|"No"| Operation["Operation authorization"]
    CustomerCheck --> ScopeResult{{"Outside customer scope?"}}
    ScopeResult -->|"Yes"| DenyScope["Deny request"]
    ScopeResult -->|"No"| Operation
    Operation --> ResourceType{{"Resource-specific rule?"}}
    ResourceType -->|"Relay node"| AreaCheck["Check node area and level"]
    ResourceType -->|"Tag"| TagCheck["Check tagged entity area"]
    ResourceType -->|"Time entry"| TimeCheck["Check role or ownership"]
    ResourceType -->|"User"| UserCheck["Check self or tenant manager access"]
    AreaCheck --> Decision{{"Allowed?"}}
    TagCheck --> Decision
    TimeCheck --> Decision
    UserCheck --> Decision
    Decision -->|"Yes"| Execute["Execute operation"]
    Decision -->|"No"| Deny["Deny request"]
```

## Dependencies And Integration Points

The implementation depends on the following contracts visible in the component code:

- **Spring Security:** `Authentication`, `GrantedAuthority`, JWT principals, and access-denied exceptions.
- **OpenFrame access model:** `Access`, `AccessCheck`, `Area`, `Level`, `Permissions`, `PrincipalType`, `CallerCustomers`, `CustomerArguments`, and related role types.
- **OpenFrame authentication model:** `AuthPrincipal` and `ActorType`.
- **GraphQL Java:** Instrumentation hooks and data-fetcher environments.
- **OpenFrame Relay support:** `NodeType`, `ParsedRelayId`, and `RelayIdCodec`.
- **Data access services:** `TagRepository`, `TimeEntryService`, and `UserAccessService`.

The Spring component names `nodeAccess`, `tagAccess`, `timeEntryAccess`, and `userAccess` are part of the integration surface when authorization expressions or other framework configuration refer to these beans.

## Operational Considerations

When extending this module:

1. Add every new Relay node type to `NodeAreas` if it has an area-based permission model.
2. Decide explicitly whether a node without an area should be staff-only or receive a dedicated area.
3. Preserve type validation and fail-closed behavior in ownership and assignment checks.
4. Exclude agents and devices from person-only operations unless the operation has a deliberate device-token rule.
5. Add customer-scope enforcement for new GraphQL arguments that identify a customer, especially mutation inputs.
6. Keep tenant-aware lookup in user mutations so an ID cannot cross tenant boundaries.
7. Treat legacy authority handling as compatibility logic, not as a replacement for resolved access.

## Summary

The Api Security module centralizes authorization decisions that are specific to the API surface. It combines normalized caller identity, area and level permissions, customer scope checks, Relay ID safety, and resource ownership into reusable Spring beans and GraphQL instrumentation. The result is a consistent security layer for API reads and mutations, with explicit protection against device impersonation, cross-customer access, wrong-type IDs, and cross-tenant user changes.
