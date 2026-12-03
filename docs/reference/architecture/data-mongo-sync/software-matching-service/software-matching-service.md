# Software Matching Service

The Software Matching Service module provides the package-manager-specific part of OpenFrame's remote software-management workflow. It translates a high-level software action into the script identifier and command-line arguments required by a supported package manager.

The module currently contains two Spring components:

- `BrewPackageManagerHandler`, for Homebrew on macOS and related Unix-like environments.
- `WingetPackageManagerHandler`, for Windows Package Manager on Windows devices.

Both handlers implement the shared `PackageManagerHandler` contract. They are enabled only when the `openframe.rmm.software.enabled` property is set to `true`, so applications can disable software-management behavior without removing the components from the classpath.

## Module Location

The implementation is part of the `openframe-data-mongo-sync` Maven module, under the RMM software service package. The source files are:

- [BrewPackageManagerHandler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/software/BrewPackageManagerHandler.java)
- [WingetPackageManagerHandler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/software/WingetPackageManagerHandler.java)

## Responsibilities

The Software Matching Service has a deliberately narrow boundary:

1. Identify the package manager represented by a handler.
2. Map `INSTALL` and `UPDATE` actions to the corresponding `SoftwareScriptCode`.
3. Reject `ADOPT`, because adoption is modeled as an order rather than a package-manager script.
4. Validate required package input.
5. Produce package-manager-specific argument lists.

It does not persist software records, select a matching installed application, or execute a script on a device. Those concerns belong to neighboring RMM software repositories and service layers. In particular, matching algorithms and normalized package candidates are represented by the software-matching helper components, while repository access is provided by the software repository components.

## Architecture Overview

The handlers act as adapters between domain-level software commands and agent-facing script commands. A caller can work with the common `PackageManagerHandler` interface while the selected implementation supplies the syntax and script code for its package manager.

```mermaid
flowchart LR
    Request["Software action request"] --> Contract["PackageManagerHandler contract"]
    Contract --> Brew["BrewPackageManagerHandler"]
    Contract --> Winget["WingetPackageManagerHandler"]
    Brew --> BrewOutput["Brew script code and arguments"]
    Winget --> WingetOutput["Winget script code and arguments"]
    BrewOutput --> Agent["RMM agent execution"]
    WingetOutput --> Agent
```

## Component Responsibilities

### Brew Package Manager Handler

`BrewPackageManagerHandler` identifies itself as `PackageManagerType.BREW` and supports the `INSTALL` and `UPDATE` actions:

- `INSTALL` maps to `SoftwareScriptCode.BREW_INSTALL`.
- `UPDATE` maps to `SoftwareScriptCode.BREW_UPDATE`.
- `ADOPT` raises `BadRequestException` with the message that no software script adopts a package.

The handler requires a non-null, non-blank package name and a non-null `BrewPackageType`. It formats arguments according to the package type:

| Package type | Generated arguments |
| --- | --- |
| `CASK` | `--cask`, followed by the package name |
| `FORMULA` | The package name only |

The `--cask` flag is therefore added by the adapter rather than by callers. This keeps callers independent from Homebrew's command-line syntax.

### Winget Package Manager Handler

`WingetPackageManagerHandler` identifies itself as `PackageManagerType.WINGET` and supports the same action set:

- `INSTALL` maps to `SoftwareScriptCode.WINGET_INSTALL`.
- `UPDATE` maps to `SoftwareScriptCode.WINGET_UPDATE`.
- `ADOPT` raises `BadRequestException` for the same domain reason as the Homebrew handler.

The handler requires a non-null, non-blank package name. It builds an exact package-identifier lookup using the following arguments:

```text
--id <packageName> -e
```

The exact-match option prevents a partial or ambiguous package-name match when the agent invokes Winget.

## Action Mapping

Both handlers expose the same action policy. Only package operations that can be represented by a script are accepted.

```mermaid
flowchart TD
    Action["Software action"] --> Decision{{"Supported action?"}}
    Decision -->|"INSTALL"| Install["Select manager-specific install script"]
    Decision -->|"UPDATE"| Update["Select manager-specific update script"]
    Decision -->|"ADOPT"| Reject["Raise BadRequestException"]
    Install --> Arguments["Build validated package arguments"]
    Update --> Arguments
    Arguments --> Result["Return script code and arguments"]
```

Adoption is intentionally rejected in both implementations. The exception is a domain validation response, not an indication that the package manager lacks an adoption command: adoption is handled as an order in the surrounding RMM workflow.

## Validation and Failure Behavior

Validation happens before package-manager arguments are returned.

| Handler | Invalid input | Result |
| --- | --- | --- |
| Homebrew | Null or blank package name | `BadRequestException` stating that `packageName` is required for a brew package |
| Homebrew | Null package type | `BadRequestException` stating that `brewPackageType` must be `CASK` or `FORMULA` |
| Winget | Null or blank package name | `BadRequestException` stating that `packageName` is required for a winget package |
| Either handler | `ADOPT` action | `BadRequestException` stating that no software script adopts a package |

The handlers do not silently substitute defaults for missing package names or Homebrew package types. This prevents malformed commands from reaching an agent.

## Configuration and Lifecycle

Both classes are Spring `@Component` beans and use the same conditional property:

```yaml
openframe:
  rmm:
    software:
      enabled: true
```

When the property is not set to `true`, neither handler is registered by Spring Boot's conditional configuration. When enabled, the common interface allows a higher-level service to select a handler by `PackageManagerType` without constructing implementations directly.

The configuration flag controls bean availability; it does not change argument validation or action mapping once a handler is active.

## Request Flow

A typical software operation moves through the following stages:

```mermaid
sequenceDiagram
    participant Caller as "RMM software service"
    participant Handler as "Package manager handler"
    participant Domain as "Software action and script types"
    participant Agent as "Device agent"

    Caller->>Handler: Select handler by package manager
    Caller->>Handler: Resolve script code for action
    Handler->>Domain: Map action to SoftwareScriptCode
    Caller->>Handler: Build arguments for package name
    Handler-->>Caller: Return manager-specific arguments
    Caller->>Agent: Deliver script and arguments
    Agent-->>Caller: Report operation result
```

The handlers only cover the translation steps shown in the middle of this flow. Delivery, execution, result recording, and installed-software reconciliation are outside this module's implementation.

## Relationship to Adjacent RMM Software Components

The module sits within a larger software-management area:

- The software repository components provide persistence and aggregation for software associated with devices.
- The software-matching helper components provide package-name normalization, installed-program models, and manager-specific matching strategies such as Brew, Cask, Choco, and Winget matching.
- The broader RMM service coordinates software actions and device workflows.
- The package-search DTO and domain types provide `PackageManagerType`, `BrewPackageType`, `SoftwareAction`, and `SoftwareScriptCode`, which are consumed by these handlers.

This separation keeps matching and persistence concerns out of command construction. A package can be matched or stored independently from the syntax required to install or update it on a device.

## Extension Points

A new package manager should follow the same adapter pattern:

1. Implement `PackageManagerHandler`.
2. Return a new `PackageManagerType` from `manager()`.
3. Map supported actions to new `SoftwareScriptCode` values.
4. Reject actions that are orders rather than executable scripts.
5. Validate all required package metadata.
6. Return arguments in the exact order expected by the device agent.
7. Register the handler conditionally with the same software-management feature flag unless the new manager needs a separate rollout control.

The shared interface is the key compatibility boundary. Callers should not need to know whether a handler requires a cask flag, an exact identifier flag, or another manager-specific option.

## Testing Considerations

Tests for this module should verify behavior rather than Spring wiring alone:

- Each handler returns the correct `PackageManagerType`.
- `INSTALL` and `UPDATE` select the correct script code.
- `ADOPT` consistently fails with `BadRequestException`.
- Null and blank package names are rejected.
- Homebrew rejects a missing package type.
- Homebrew emits `--cask` only for `CASK` and emits only the package name for `FORMULA`.
- Winget emits `--id`, the package name, and `-e` in that order.
- The conditional property controls whether the components are registered.

## Summary

The Software Matching Service module is a small, policy-focused adapter layer. It converts common RMM software actions into safe, manager-specific script codes and argument lists for Homebrew and Winget. Its validation rules prevent incomplete commands, its conditional registration supports feature rollout, and its shared interface allows the surrounding software workflow to remain independent of package-manager syntax.
