# Models

The Models module contains the Java data-transfer objects used by the Fleet MDM SDK. It defines request bodies, response envelopes, host and software representations, vulnerability records, authentication results, scheduled-query objects, and osquery schema descriptions.

The models are deliberately thin transport types. They do not perform HTTP calls, persistence, validation workflows, or business orchestration. The Fleet MDM client serializes request models into JSON and deserializes Fleet responses into response models. See the SDK client implementation for request execution and response parsing.

## Module Scope

Models live in the `com.openframe.sdk.fleetmdm.model` package under the `sdk/fleetmdm` library. The module currently contains 23 public model classes, with nested types for host MDM state, pagination metadata, live-query targeting, and osquery schema details.

The model set is organized around these API concerns:

| Concern | Models | Purpose |
| --- | --- | --- |
| Authentication and setup | `LoginResponse`, `SetupResponse`, `CreateUserResponse` | Carry tokens and login-related team information. |
| Host inventory | `Host`, `HostSearchResponse`, `AssignedHost` | Represent managed devices and host-search results. |
| Software inventory | `FleetSoftware`, `HostSoftwareInstalledVersion`, `HostSoftwareResponse`, `SoftwareTitleRequest`, `SoftwareTitlesResponse` | Query installed software and vulnerability associations. |
| Vulnerability inventory | `FleetVulnerability`, `AffectedSoftware`, `VulnerabilityRequest` | Represent CVE data and vulnerability search filters. |
| Policies and scheduled queries | `CreatePolicyRequest`, `UpdatePolicyRequest`, `CreateScheduledQueryRequest`, `UpdateScheduledQueryRequest`, `ScheduledQueriesResponse` | Create, update, and list Fleet policies and scheduled queries. |
| Live queries | `RunLiveQueryRequest`, `LiveQueryCampaign` | Start a distributed query and track its campaign. |
| osquery schema | `OsquerySchemaSearchRequest`, `OsquerySchemaSearchResponse`, `OsqueryTableSchema`, `OsqueryColumnSchema` | Search and describe tables and columns available to osquery. |

## Architecture Overview

The module is the type boundary between the Fleet MDM SDK client and Fleet-compatible JSON APIs. Request models flow toward the client and API, while response models flow back toward SDK consumers.

```mermaid
flowchart LR
    Consumer["SDK Consumer"] --> Client["Fleet MDM Client"]
    Client --> RequestModels["Request Models"]
    RequestModels --> FleetApi["Fleet MDM API"]
    FleetApi --> ResponseModels["Response Models"]
    ResponseModels --> Client
    Client --> Consumer
    ResponseModels --> NestedModels["Nested and Related Models"]
    NestedModels --> Consumer
```

The module has no direct dependency on transport concerns beyond Jackson annotations. Its principal responsibilities are:

- Preserve Fleet's JSON field names, including snake_case names.
- Provide Java-friendly camelCase accessors where appropriate.
- Represent optional request properties without sending unnecessary null fields.
- Tolerate additional response fields introduced by Fleet or deployment-specific extensions.
- Keep domain payloads strongly typed where the response shape is stable, while retaining flexible fields where the upstream payload is intentionally open-ended.

## Serialization and Java Conventions

### Jackson Mapping

Most response models use `@JsonIgnoreProperties(ignoreUnknown = true)`. This makes deserialization forward-compatible: fields returned by Fleet but not represented in the SDK are ignored rather than causing a mapping failure.

`@JsonProperty` maps Java names to Fleet's wire names. Common examples include:

| Java property | JSON property |
| --- | --- |
| `hostsCount` | `hosts_count` |
| `generatedCpe` | `generated_cpe` |
| `queryId` | `query_id` |
| `hasNextResults` | `has_next_results` |
| `softwareTitles` | `software_titles` |
| `openframeManaged` | `openframe_managed` |

Request models that use `@JsonInclude(JsonInclude.Include.NON_NULL)` omit unset properties. This is important for partial updates and mutually exclusive request options: an unset Java property does not overwrite a server-side value with JSON `null` unless the client explicitly supplies one.

### Lombok Behavior

The models use Lombok to reduce boilerplate:

- `@Data` supplies getters, setters, `equals`, `hashCode`, and `toString`.
- `@Getter` and `@Setter` are used when access needs to be controlled more precisely.
- `@Builder` supports convenient construction for search requests and user responses.
- `@NoArgsConstructor` supports Jackson construction and simple deserialization.
- `@AllArgsConstructor` supports concise test and client-side construction.

`Host` is the main exception to the otherwise standard accessor pattern. Its `mdm` property uses `@Setter(NONE)`, preventing callers from mutating the nested enrollment state through the generated setter. The nested `Mdm` record also uses write-only Jackson properties, reflecting that this data is intended to be populated from Fleet responses rather than constructed as an outbound payload.

## Host and Device Models

### Host

`Host` is the central device representation. It combines identity, enrollment, operating-system, runtime, hardware, network, Fleet-agent, team, storage, and status information.

Important groups of fields include:

- **Identity:** `id`, `hostname`, `uuid`, `osqueryHostId`, `computerName`.
- **Platform:** `platform`, `platformLike`, `osVersion`, `build`, `codeName`.
- **Fleet and osquery agents:** `osqueryVersion`, `orbitVersion`, `fleetDesktopVersion`, `scriptsEnabled`.
- **Lifecycle timestamps:** creation, update, enrollment, last-seen, software, detail, label, policy, restart, and refetch timestamps.
- **Hardware:** CPU type, subtype, brand, core counts, vendor, model, version, and serial number.
- **Network:** public and primary IP addresses and the primary MAC address.
- **Capacity and runtime:** uptime, memory, disk capacity, and available disk percentages.
- **Fleet organization:** team ID and team name.
- **Software:** a list of `FleetSoftware` entries, each of which may include vulnerabilities.
- **Presentation and state:** status, display text, display name, and refetch state.

The nested `Mdm` record reports whether the host is connected to Fleet and its enrollment status and name. The model's custom `toString()` intentionally excludes the nested MDM and software objects, avoiding an unnecessarily deep representation in logs.

### HostSearchResponse

`HostSearchResponse` wraps a list of `Host` records and carries the search request context: page, page size, sort key, sort direction, and query text. The wrapper allows consumers to display or reproduce the server-side search state alongside the returned hosts.

### AssignedHost

`AssignedHost` is a minimal assignment payload containing only a host ID. It is suitable for endpoints that need to associate an existing host without transferring the complete host representation.

## Software and Vulnerability Models

### FleetSoftware and FleetVulnerability

`FleetSoftware` represents software installed on a Fleet host. It includes the software identity and provenance (`id`, `name`, `version`, `source`, and `vendor`) plus a list of matched `FleetVulnerability` records.

`FleetVulnerability` captures vulnerability intelligence associated with that software:

- CVE identifier and details URL.
- Creation and publication timestamps.
- CVSS score and EPSS probability.
- CISA known-exploitation status.
- The version in which the vulnerability is resolved.

The nested relationship is useful when a host response needs to expose both installed software and its security findings in one object graph.

### AffectedSoftware

`AffectedSoftware` is an aggregate vulnerability-oriented representation. In addition to software identity and version, it includes browser and source information, the number of affected hosts, a generated CPE, and the version that resolves the issue. It is distinct from `FleetSoftware`: `FleetSoftware` is host-centric, while `AffectedSoftware` is suitable for vulnerability impact summaries.

### HostSoftwareInstalledVersion

`HostSoftwareInstalledVersion` describes one installed version of a software title on a host. It includes vulnerability identifiers and installed paths. It also carries platform-specific inventory attributes such as vendor, ARP key, package family, system-component status, installer type, install scope, install architecture, and a Windows winget package ID.

Several of these fields are explicitly optional because they are produced only by particular osquery tables or by the OpenFrame Fleet deployment. Consumers should therefore handle null values rather than treating these properties as universally available.

### HostSoftwareResponse and SoftwareTitlesResponse

`HostSoftwareResponse` wraps host software results and exposes `meta.has_next_results` for continuation. `SoftwareTitlesResponse` wraps software-title aggregates, including result count, the timestamp at which counts were updated, and both forward and backward pagination indicators.

These response types reference Fleet software-title payload types supplied alongside the SDK's Fleet integration. The wrappers keep pagination metadata separate from the individual result records.

## Policy and Scheduled-Query Models

### Policy Requests

`CreatePolicyRequest` and `UpdatePolicyRequest` represent policy payloads with the same four fields:

- `name`
- `query`
- `description`
- `platform`

Both omit null properties during serialization. The separate types communicate operation intent at the API boundary even though their current payload shapes are identical.

### Scheduled-Query Requests

`CreateScheduledQueryRequest` and `UpdateScheduledQueryRequest` add scheduling and OpenFrame-specific controls to the policy-like fields:

- `interval`
- `openframeManaged`
- `automationsEnabled`
- `discardData`

They use the same non-null serialization policy as the policy requests. This allows callers to construct partial update bodies and prevents absent controls from being emitted as explicit null values.

### ScheduledQueriesResponse

`ScheduledQueriesResponse` wraps scheduled-query records and a nested `Meta` object. `Meta.hasNextResults` is mapped from `has_next_results` and signals whether the caller should request another page.

## Live-Query Models

### RunLiveQueryRequest

`RunLiveQueryRequest` describes the body for a distributed live-query operation. A caller provides either:

- `query`, containing ad-hoc SQL; or
- `queryId`, referencing an existing saved query.

The nested `Selected` type identifies the target population through host IDs, label IDs, or team IDs. All three selector lists are optional, and null values are omitted from JSON. The model does not enforce the mutually exclusive query/query-ID rule in Java; the Fleet API remains responsible for validating the request combination.

### LiveQueryCampaign

`LiveQueryCampaign` represents the campaign returned after a live query is started. It includes the campaign ID, saved query ID when applicable, query text, status, initiating user ID, and creation timestamp. The campaign ID is the stable identifier used to associate asynchronous websocket results with the operation.

```mermaid
sequenceDiagram
    participant Consumer as SDK Consumer
    participant Client as Fleet MDM Client
    participant Fleet as Fleet MDM API
    participant Stream as Live Query Stream
    Consumer->>Client: Build RunLiveQueryRequest
    Client->>Fleet: Submit query and selected targets
    Fleet-->>Client: Return LiveQueryCampaign
    Client-->>Consumer: Return campaign identifier
    Fleet->>Stream: Publish distributed results
    Stream-->>Consumer: Deliver results associated with campaign ID
```

## osquery Schema Models

### OsquerySchemaSearchRequest

`OsquerySchemaSearchRequest` contains a schema search string, an optional platform filter, and a result limit. It is a compact request model with generated constructors, accessors, and value methods.

### OsquerySchemaSearchResponse

`OsquerySchemaSearchResponse` echoes the query and platform, reports the result count, and returns matching `OsqueryTableSchema` entries. Echoing the search inputs makes it possible for callers to associate a response with the exact filter used.

### OsqueryTableSchema

`OsqueryTableSchema` describes an osquery table through its name, supported platforms, description, column list, examples, notes, documentation URL, and evented/cacheable flags.

### OsqueryColumnSchema

`OsqueryColumnSchema` describes a table column through its name, type, description, supported platforms, notes, required state, visibility, and index status. The model uses both primitive booleans and boxed `Boolean` values: `required`, `evented`, and `cacheable` default to `false` when absent, while nullable metadata such as `hidden` and `index` can preserve an unspecified upstream value.

```mermaid
flowchart TD
    SearchRequest["Osquery Schema Search Request"] --> FleetSchema["Fleet Schema Endpoint"]
    FleetSchema --> SearchResponse["Osquery Schema Search Response"]
    SearchResponse --> TableSchema["Osquery Table Schema"]
    TableSchema --> ColumnSchema["Osquery Column Schema"]
    ColumnSchema --> Consumer["SDK Consumer"]
```

## Authentication and Setup Responses

`LoginResponse`, `SetupResponse`, and `CreateUserResponse` carry tokens returned during different Fleet setup or authentication workflows.

- `LoginResponse` contains a token and `availableTeams`, mapped from `available_teams`.
- `SetupResponse` contains a setup token.
- `CreateUserResponse` contains a user token and supports builder construction.

These response objects ignore unknown fields so that additional authentication metadata does not break SDK deserialization.

## Search and Filter Requests

`SoftwareTitleRequest` and `VulnerabilityRequest` provide reusable search parameters for software and vulnerability endpoints:

| Field | Meaning |
| --- | --- |
| `page` | Requested result page. |
| `perPage` | Number of records per page. |
| `query` | Free-text or endpoint-specific search text. |
| `orderKey` | Server-side sort field. |
| `orderDirection` | Server-side sort direction. |
| `vulnerable` | Software vulnerability filter. |
| `exploit` | Exploitability filter for vulnerability searches. |
| `teamId` | Team scope for the search. |

Both models support builder construction and no-argument construction, making them convenient for incremental filter assembly.

## Data Flow and Error Boundaries

The models are passive and therefore do not translate HTTP failures into domain errors. A typical response path is:

```mermaid
flowchart LR
    JsonPayload["Fleet JSON Payload"] --> Jackson["Jackson Mapper"]
    Jackson --> TypedModel["Typed SDK Model"]
    TypedModel --> ClientParser["Client Response Parser"]
    ClientParser --> ConsumerCode["Consumer Code"]
    UnknownFields["Unrecognized Response Fields"] --> Ignored["Ignored by Response Models"]
    Jackson --> Ignored
```

The boundary has several practical consequences:

1. Unknown response fields are generally non-fatal because response models opt into Jackson's ignore-unknown behavior.
2. Snake_case API names are normalized to camelCase Java properties where `@JsonProperty` is present.
3. Null request fields are omitted only by request classes annotated with `@JsonInclude(Include.NON_NULL)`.
4. Model construction does not guarantee endpoint validity. Required-field, mutually exclusive-field, and target-selection rules remain API or client concerns.
5. Timestamp fields are represented as `String`, preserving the wire value without imposing a timezone or date-time parsing policy on SDK consumers.

## Usage Guidance

- Use response models as read-oriented representations of Fleet payloads; do not assume every optional field is populated for every Fleet deployment.
- Prefer builders for `SoftwareTitleRequest`, `VulnerabilityRequest`, and `CreateUserResponse` when constructing objects incrementally.
- Use request DTOs rather than maps so JSON names and optional-field behavior remain explicit.
- Treat `Host.software`, vulnerability collections, and pagination metadata as nullable or deployment-dependent unless the endpoint contract guarantees them.
- Preserve campaign IDs from `LiveQueryCampaign` when correlating asynchronous live-query results.
- Avoid logging authentication response objects or complete host objects in production because they may contain tokens, network identifiers, hardware identifiers, and operational metadata.

## Source Files

The Models module is implemented in the repository under the `sdk/fleetmdm` source tree:

- [Fleet host model](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/sdk/fleetmdm/src/main/java/com/openframe/sdk/fleetmdm/model/Host.java)
- [Fleet software model](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/sdk/fleetmdm/src/main/java/com/openframe/sdk/fleetmdm/model/FleetSoftware.java)
- [Fleet vulnerability model](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/sdk/fleetmdm/src/main/java/com/openframe/sdk/fleetmdm/model/FleetVulnerability.java)
- [Live-query request](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/sdk/fleetmdm/src/main/java/com/openframe/sdk/fleetmdm/model/RunLiveQueryRequest.java)
- [osquery table schema](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/sdk/fleetmdm/src/main/java/com/openframe/sdk/fleetmdm/model/OsqueryTableSchema.java)
- [Software-title response](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/sdk/fleetmdm/src/main/java/com/openframe/sdk/fleetmdm/model/SoftwareTitlesResponse.java)

These links point to the exact repository paths represented by the supplied source components.
