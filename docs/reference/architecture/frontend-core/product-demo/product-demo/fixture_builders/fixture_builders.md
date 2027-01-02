# Fixture Builders

The Fixture Builders area converts a resolved `DemoCast` into deterministic, feature-shaped data for the Product Demo screens. It covers cloud tenants, devices, knowledge, logs, policies, remote sessions, and scripts.

## Data Flow

```mermaid
flowchart TD
    Cast["Resolved Demo Cast"] --> Builders["Fixture Builders"]
    Shared["Shared Fleet And Time Constants"] --> Builders
    FeatureTypes["Feature View Contracts"] --> Builders
    Builders --> Cloud["Cloud Tenants"]
    Builders --> Devices["Devices"]
    Builders --> Knowledge["Knowledge Base"]
    Builders --> Logs["Logs"]
    Builders --> Policies["Policies"]
    Builders --> Remote["Remote Session"]
    Builders --> Scripts["Scripts"]
```

## Fixture Responsibilities

| Builder | Scenario |
| --- | --- |
| `buildCloudTenantsFixture` | Six Microsoft 365 and Google Workspace tenants, including one disconnected tenant |
| `buildDevicesFixture` | Eight managed devices, facets, counts, connectivity, and unread notifications |
| `buildWindowsDevicesFixture` | The Windows-only search result derived from the complete fleet |
| `buildKnowledgeFixture` | A published client-specific new-hire laptop runbook |
| `buildLogsFixture` | Sign-in events, fixed formatting, facets, selected details, and a selected device |
| `POLICIES_FIXTURE` | Four policies computed from a 213-host fleet, with seven disk-encryption failures |
| `buildRemoteSessionFixture` | Front-desk printer support chat and desktop state |
| `buildScriptsFixture` | PowerShell cleanup source, approval provenance, schedule, and execution history |

## Consistency Rules

Builders resolve names and ownership through `DemoCast` rather than copying identities. Relative timestamps use the fixed `DEMO_NOW` clock. Log and script table labels use stable locale or calendar-day formatting. Policy summaries and statuses call the feature's own computation helpers. Action callbacks are no-ops because these fixtures demonstrate state rather than mutate services.

The fixtures intentionally connect their stories: the selected log references a cast device, the knowledge article names a cast client and device, the remote session uses the front-desk device, and script executions use cast hostnames and approver identity.

## Scenario Details

- **Cloud tenants:** connected write-enabled directories and one stale disconnected integration.
- **Devices:** a mix of Windows, macOS, and Linux devices with one offline reception desktop.
- **Knowledge:** an onboarding runbook covering enrollment, encryption, applications, accounts, Wi-Fi, printers, and handoff.
- **Logs:** routine sign-ins plus a new-country event and a burst of failed sign-ins.
- **Policies:** critical disk encryption and firewall policies, plus low-severity screen-lock and local-admin policies.
- **Remote session:** a user reports an offline printer, a technician restarts the spooler, and the user confirms recovery.
- **Scripts:** a daily PowerShell temporary-file cleanup with running, failed, successful, and AI-assistant executions.

## Maintenance

Keep each exported fixture interface aligned with its imported feature type. Add new devices to the shared device map and fleet together. Prefer derived counts and statuses over duplicated literals, and preserve the fixed clock so screenshots remain reproducible.

## Source Components

The builders are in `openframe-frontend-core/src/components/product-demo/fixtures/`. Shared seats, fleet entries, device places, and time helpers are in `fixtures/shared.ts`.
