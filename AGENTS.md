# AGENTS

<!-- flamingo-ecosystem:start -->
## Ecosystem (generated)

This repository is a library in the OpenFrame ecosystem.
It publishes: com.openframe.oss:openframe-access, com.openframe.oss:openframe-agent-key, com.openframe.oss:openframe-api-lib, com.openframe.oss:openframe-api-service-core, com.openframe.oss:openframe-audit-reactive, com.openframe.oss:openframe-audit, com.openframe.oss:openframe-authorization-service-core, com.openframe.oss:openframe-client-core, com.openframe.oss:openframe-config-core, com.openframe.oss:openframe-core-crypto, com.openframe.oss:openframe-core, com.openframe.oss:openframe-data-device-aspect, com.openframe.oss:openframe-data-kafka, com.openframe.oss:openframe-data-loki, com.openframe.oss:openframe-data-mongo-common, com.openframe.oss:openframe-data-mongo-reactive, com.openframe.oss:openframe-data-mongo-sync, com.openframe.oss:openframe-data-nats, com.openframe.oss:openframe-data-pinot, com.openframe.oss:openframe-data-redis, ….
Consumed by: OpenFrame OSS Frontend (https://pkg.pr.new/flamingo-stack/openframe-oss-lib/@flamingo-stack/openframe-frontend-core@0.0.1124), OpenFrame OSS Frontend (v0.0.77), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (7.0.11), OpenFrame OSS Tenant (v0.0.5).
Never remove or rename a public symbol here without checking those consumers; the flamingo reviewer refuses such a change when the graph shows a consumer.
Depends on: async_nats 0.53.1.
Details: docs/reference/architecture/ecosystem.md (generated on every merge).

### Changes that span repositories

- EVERY pull request declares its change set: a `Change-Set: <slug>` line in its description, the SAME line on every pull request of the change in every repository (3-64 of a-z, 0-9, `.`, `_`, `-`, starting with a letter or digit; the branch name through the slug rule, e.g. `Change-Set: feat-vanta-trust-center` for `feat/vanta-trust-center`). A change that is one pull request so far is a change set too.
- When a pull request needs another merged first, also add one line per dependency (a dependency line alone puts the pull request in a set too, so it satisfies the rule above):
  `Depends-On: https://github.com/<owner>/<repo>/pull/<n>` (or `Depends-On: <owner>/<repo>#<n>`; `Depends-On: #<n>` for this repository).
- The hub's `flamingo Code Graph / change-set` commit status fails a new pull request that is in no change set.
- Never edit the hub’s `flamingo-change-set` or `flamingo-change-set-suggestion` blocks in a pull request description (HTML-comment markers); the hub maintains them.
- The flamingo reviewer then checks imports and consumers against that pull request’s branch and states the merge order.
- Before changing code on a pull request, load its set: `/change-set <owner/repo#n>` or the hub MCP tool `get_change_set`. Then pass that pull request as `pull_request` to `resolve_code_imports` and `find_code_consumers`, so they read the siblings’ open branches too.
<!-- flamingo-ecosystem:end -->
