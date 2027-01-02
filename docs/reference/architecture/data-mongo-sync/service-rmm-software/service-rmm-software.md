# Service Rmm Software

## Purpose

The Service Rmm Software module provides package-manager-specific behavior for remote monitoring and management software operations. It adapts generic software actions into the script code and command-line arguments expected by Homebrew and WinGet agents.

The module contains two Spring components:

- `BrewPackageManagerHandler` supports Homebrew formula and cask packages.
- `WingetPackageManagerHandler` supports WinGet package identifiers and exact matching.

Both handlers implement the `PackageManagerHandler` contract from the `openframe-data-mongo-sync` library and are activated only when the `openframe.rmm.software.enabled` property is set to `true`.

## Scope and Responsibilities

Service Rmm Software is an adapter layer rather than a complete software-management workflow. It does not persist software records, execute commands on devices, or resolve package names. Instead, it performs three focused tasks:

1. Identifies the package manager represented by a handler.
2. Maps install and update actions to a manager-specific `SoftwareScriptCode`.
3. Builds validated argument lists for the agent-side script.

Package adoption is deliberately rejected by both handlers. Adoption is modeled as an order rather than as a package-manager script operation.

## Architecture Overview

```mermaid
flowchart TD
    Config["openframe.rmm.software.enabled"] --> Conditional["Spring Conditional Activation"]
    Conditional --> Contract["PackageManagerHandler Contract"]
    Contract --> Brew["BrewPackageManagerHandler"]
    Contract --> Winget["WingetPackageManagerHandler"]
    Action["SoftwareAction"] --> Brew
    Action --> Winget
    BrewType["BrewPackageType"] --> Brew
    Brew --> BrewScript["Brew Install or Update Script"]
    Winget --> WingetScript["WinGet Install or Update Script"]
    Brew --> Agent["RMM Agent Execution"]
    Winget --> Agent
```

At runtime, a higher-level RMM service selects a handler by its `PackageManagerType`. The selected handler returns a script code and argument list. The resulting command description is then available to the agent-delivery path, which is outside this module.

## Component Summary

| Component | Package manager | Script mapping | Argument behavior |
| --- | --- | --- | --- |
| `BrewPackageManagerHandler` | `BREW` | Install and update map to Homebrew script codes | Formula arguments contain the package name; cask arguments prepend `--cask` |
| `WingetPackageManagerHandler` | `WINGET` | Install and update map to WinGet script codes | Arguments use `--id`, the package name, and `-e` for exact matching |

## Handler Lifecycle

Both handlers are Spring `@Component` beans. Their beans are conditionally created only when the software feature flag is enabled. This keeps package-manager support out of the application context when RMM software functionality is disabled.

```mermaid
flowchart LR
    Disabled["Feature Disabled"] --> NoBeans["No Package Manager Handlers"]
    Enabled["Feature Enabled"] --> Beans["Spring Creates Handler Beans"]
    Beans --> Select["Select Handler by Package Manager Type"]
    Select --> Build["Resolve Script Code and Arguments"]
    Build --> Delivery["Pass Command to RMM Delivery Flow"]
```

## Brew Package Manager Handler

`BrewPackageManagerHandler` handles the `BREW` package manager.

### Manager Identification

The `manager()` method returns `PackageManagerType.BREW`, allowing a caller to select this handler when a software action targets Homebrew.

### Script Mapping

The `scriptCode()` method maps actions as follows:

| Action | Result |
| --- | --- |
| `INSTALL` | `SoftwareScriptCode.BREW_INSTALL` |
| `UPDATE` | `SoftwareScriptCode.BREW_UPDATE` |
| `ADOPT` | Throws `BadRequestException` |

The adoption error message is `No software script adopts a package: an adoption is an order`.

### Argument Construction

The `buildArgs()` method requires both a non-blank package name and a non-null `BrewPackageType`.

- For `CASK`, it returns `--cask` followed by the package name.
- For `FORMULA`, it returns only the package name.

```text
CASK package:     --cask <package-name>
FORMULA package:  <package-name>
```

A null or blank package name produces `BadRequestException` with the message `packageName is required for a brew package`. A missing package type produces `BadRequestException` with the message `brewPackageType (CASK/FORMULA) is required for a brew package`.

## WinGet Package Manager Handler

`WingetPackageManagerHandler` handles the `WINGET` package manager.

### Manager Identification

The `manager()` method returns `PackageManagerType.WINGET`.

### Script Mapping

The `scriptCode()` method maps actions as follows:

| Action | Result |
| --- | --- |
| `INSTALL` | `SoftwareScriptCode.WINGET_INSTALL` |
| `UPDATE` | `SoftwareScriptCode.WINGET_UPDATE` |
| `ADOPT` | Throws `BadRequestException` |

The adoption error message is `No software script adopts a package: an adoption is an order`.

### Argument Construction

The `buildArgs()` method requires a non-null, non-blank package name. It always returns the exact WinGet identifier form:

```text
--id <package-name> -e
```

The `-e` flag requests exact matching, while `--id` tells WinGet to interpret the supplied value as a package identifier. The second method parameter is present because the shared handler contract supports package-manager-specific package metadata, but WinGet does not use the Homebrew package type.

A null or blank package name produces `BadRequestException` with the message `packageName is required for a winget package`.

## Request Processing Flow

```mermaid
sequenceDiagram
    participant Caller as "RMM Software Service"
    participant Handler as "Selected Package Manager Handler"
    participant Action as "Software Action"
    participant Agent as "RMM Agent Delivery"

    Caller->>Handler: Select by package manager type
    Caller->>Handler: Request script code for action
    Handler->>Action: Validate INSTALL, UPDATE, or ADOPT
    alt install or update
        Action-->>Handler: Return manager-specific script code
        Caller->>Handler: Build arguments from package metadata
        Handler-->>Caller: Return validated argument list
        Caller->>Agent: Deliver script code and arguments
    else adoption
        Action-->>Handler: Raise BadRequestException
        Handler-->>Caller: Reject adoption as an order
    end
```

## Validation and Error Handling

Validation occurs before an argument list is returned:

- Null and blank package names are rejected for both managers.
- Homebrew requires an explicit `BrewPackageType`.
- WinGet ignores the Homebrew-specific type parameter.
- Adoption is rejected uniformly because it is not represented by an executable package script.

The handlers use `BadRequestException`, which places invalid caller input on the request-validation path rather than allowing malformed commands to reach an agent.

## Dependency Boundaries

The module relies on shared types from neighboring library areas:

- `PackageManagerHandler` defines the common handler contract.
- `PackageManagerType` identifies the supported package manager.
- `SoftwareAction` supplies the requested operation.
- `SoftwareScriptCode` identifies the agent script to run.
- `BrewPackageType` distinguishes Homebrew formulas from casks.
- `BadRequestException` communicates invalid software-operation input.

Persistence and query responsibilities remain in the RMM software repositories and document types. Device delivery remains in the machine-delivery and agent integration paths. Package matching and normalization remain in the Service Rmm Software Matching module. Keeping these boundaries separate lets this module focus on translating validated intent into package-manager-specific execution details.

## Source Files

- [`BrewPackageManagerHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/software/BrewPackageManagerHandler.java)
- [`WingetPackageManagerHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/software/WingetPackageManagerHandler.java)

## Operational Considerations

### Feature Activation

Set `openframe.rmm.software.enabled` to `true` in the consuming Spring application to register both handlers. If the property is absent or has another value, neither handler is created by Spring.

### Package Name Semantics

The handlers do not normalize, search for, or verify package names. Callers must provide a package name that is suitable for the selected package manager. WinGet receives the value as an exact package identifier. Homebrew receives the value as either a formula or cask name according to the supplied package type.

### Security Boundary

The handlers produce argument lists and script identifiers, not shell command strings. Downstream delivery code remains responsible for safe serialization, transport, execution, and device authorization. Callers should treat package names as structured inputs and preserve argument boundaries when constructing agent commands.

## Design Invariants

1. Every enabled package manager handler reports one stable `PackageManagerType`.
2. Install and update operations always resolve to a manager-specific script code.
3. Adoption never resolves to a script code.
4. No handler returns an argument list for a missing or blank package name.
5. Homebrew casks always include `--cask`.
6. WinGet always uses identifier mode and exact matching through `--id` and `-e`.
