# Ecosystem: OpenFrame OSS Library

> Generated from the repository graph by the flamingo documentation pipeline. Do not edit by hand: it is rebuilt from the manifests and sources on every merge.

## Role

OpenFrame OSS Library is a **library** (bash, java, javascript, python, rust, tsx, typescript).

## Published artifacts

| Ecosystem | Artifact | Version |
|---|---|---|
| maven | `com.openframe.oss:openframe-access` | 7.3.41 |
| maven | `com.openframe.oss:openframe-agent-key` | 7.3.41 |
| maven | `com.openframe.oss:openframe-api-lib` | 7.3.41 |
| maven | `com.openframe.oss:openframe-api-service-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-audit-reactive` | 7.3.41 |
| maven | `com.openframe.oss:openframe-audit` | 7.3.41 |
| maven | `com.openframe.oss:openframe-authorization-service-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-client-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-config-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-core-crypto` | 7.3.41 |
| maven | `com.openframe.oss:openframe-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-device-aspect` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-kafka` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-loki` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-mongo-common` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-mongo-reactive` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-mongo-sync` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-nats` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-pinot` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-redis` | 7.3.41 |
| maven | `com.openframe.oss:openframe-data-timeentry-aspect` | 7.3.41 |
| maven | `com.openframe.oss:openframe-debezium-initializer` | 7.3.41 |
| maven | `com.openframe.oss:openframe-event-jobs` | 7.3.41 |
| maven | `com.openframe.oss:openframe-event-processing` | 7.3.41 |
| maven | `com.openframe.oss:openframe-event-publishing` | 7.3.41 |
| maven | `com.openframe.oss:openframe-exception` | 7.3.41 |
| maven | `com.openframe.oss:openframe-external-api-service-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-fe-feature-flags` | 7.3.41 |
| maven | `com.openframe.oss:openframe-gateway-service-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-graphql-node` | 7.3.41 |
| maven | `com.openframe.oss:openframe-graphql-relay` | 7.3.41 |
| maven | `com.openframe.oss:openframe-idp-configuration` | 7.3.41 |
| maven | `com.openframe.oss:openframe-machine-delivery` | 7.3.41 |
| maven | `com.openframe.oss:openframe-management-service-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-notification-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-notification-mail` | 7.3.41 |
| maven | `com.openframe.oss:openframe-pinot-initializer` | 7.3.41 |
| maven | `com.openframe.oss:openframe-presence` | 7.3.41 |
| maven | `com.openframe.oss:openframe-security-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-security-oauth` | 7.3.41 |
| maven | `com.openframe.oss:openframe-stream-service-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-test-service-core` | 7.3.41 |
| maven | `com.openframe.oss:openframe-tool-agent-nats-installation` | 7.3.41 |
| maven | `com.openframe.oss:fleetmdm` | 7.3.41 |
| npm | `@flamingo-stack/openframe-frontend-core` | 0.0.108 |
| cargo | `openframe_agent_lib` | 0.1.0 |
| cargo | `openframe_common` | 0.1.0 |

## Upstream dependencies

| Repository | Artifact | Pinned version | Edge |
|---|---|---|---|
| [NATS Rust Client](https://github.com/flamingo-stack/nats.rs) | `async_nats` | 0.53.1 | cargo |

## Downstream consumers

| Repository | Artifact | Pinned version | Edge |
|---|---|---|---|
| [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) | `@flamingo-stack/openframe-frontend-core` | https://pkg.pr.new/flamingo-stack/openframe-oss-lib/@flamingo-stack/openframe-frontend-core@0.0.1124 | npm |
| [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) | `openframe_common` | v0.0.77 | cargo |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:fleetmdm` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-api-lib` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-api-service-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-authorization-service-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-client-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-config-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-data-device-aspect` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-data-mongo-common` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-data-mongo-reactive` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-data-mongo-sync` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-data-redis` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-external-api-service-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-gateway-service-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-idp-configuration` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-management-service-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-notification-mail` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-security-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-security-oauth` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-stream-service-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-test-service-core` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `com.openframe.oss:openframe-tool-agent-nats-installation` | 7.0.11 | maven |
| [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) | `openframe_agent_lib` | v0.0.5 | cargo |

A public symbol in this repository may be used by any consumer above. Removing or renaming one is a cross-repository change.

## Graph

```mermaid
flowchart LR
  r_c4894568bcce4be89f8df71c["NATS Rust Client (stale)"]
  r_3d64a44c28ad44118397f9a9["OpenFrame OSS Frontend"]
  r_01d21e68fc3743ce874eef90["OpenFrame OSS Library"]
  r_9266475793a04351b2453dca["OpenFrame OSS Tenant"]
  r_01d21e68fc3743ce874eef90 -->|"cargo 0.53.1"| r_c4894568bcce4be89f8df71c
  r_3d64a44c28ad44118397f9a9 -->|"npm https://pkg.pr.new/flamingo-stack/openframe-oss-lib/@flamingo-stack/openframe-frontend-core@0.0.1124"| r_01d21e68fc3743ce874eef90
  r_3d64a44c28ad44118397f9a9 -->|"cargo 0.53.1"| r_c4894568bcce4be89f8df71c
  r_9266475793a04351b2453dca -->|"maven 7.0.11"| r_01d21e68fc3743ce874eef90
  class r_c4894568bcce4be89f8df71c stateStale
  class r_3d64a44c28ad44118397f9a9 roleApp
  class r_01d21e68fc3743ce874eef90 roleLibrary
  class r_9266475793a04351b2453dca roleService
  classDef roleLibrary stroke-width:2px
  classDef roleService stroke-width:2px
  classDef roleApp stroke-width:2px
  classDef roleInfra stroke-dasharray:4 2
  classDef roleFork stroke-dasharray:2 2
  classDef roleUnknown stroke-dasharray:1 3
  classDef stateStale stroke-dasharray:6 3,stroke-width:3px
  classDef stateMissing stroke-dasharray:2 4,stroke-width:1px
```

## Index state

- Snapshot: `cd31c6ba7e8d` on `main`, indexed 2027-01-02T04:35:07.56+00:00
- Coverage: partial (some repositories have no fresh graph, so an empty consumer list proves nothing about them)
- Not indexed: CodeWiki, Homebrew Openframe, MeshAgent, MeshCentral, NATS Rust Client, OpenFrame CLI, Registry, osquery
