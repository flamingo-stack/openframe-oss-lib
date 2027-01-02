# Service Rmm Software Matching

## Purpose

The Service Rmm Software Matching module maps software reported by Fleet to package-catalog entries managed by RMM package managers. It provides a common matching contract for installed programs and implements manager-specific strategies for Winget, Chocolatey, Homebrew packages, and Homebrew-installed applications.

The module is part of the MongoDB synchronization library's RMM software service area. It is deliberately conservative: a match is returned only when the available identifiers, names, editions, architectures, or versions provide enough evidence to associate an installed program with a catalog package. Ambiguous or unsupported cases remain unmatched or are explicitly marked ambiguous rather than being silently adopted.

## Scope And Responsibilities

The module is responsible for:

- Representing a Fleet-reported installed program and its correlation keys.
- Defining the `PackageMatcher` contract shared by package-manager strategies.
- Matching Winget-installed rows by the IDs reported by Winget.
- Correlating generic Windows program rows with Winget and Chocolatey catalog entries through the shared program-package correlator.
- Matching Homebrew casks by package-manager semantics.
- Matching macOS applications for adoption using bundle IDs, app names, cask metadata, and edition safeguards.
- Normalizing program and publisher names in the same form expected by the Winget index.
- Narrowing competing catalog candidates by version, architecture, edition, locale, and variant information.

It does not install, upgrade, or remove software. It produces package-match decisions for downstream RMM projection and adoption workflows.

## Architecture Overview

```mermaid
flowchart LR
    Fleet["Fleet installed-program rows"] --> Input["InstalledProgram"]
    Input --> WingetInstalled["Winget Installed Package Matcher"]
    Input --> WingetPrograms["Winget Package Matcher"]
    Input --> Choco["Chocolatey Adoption Matcher"]
    Input --> BrewCask["Brew Cask Package Matcher"]
    Input --> BrewApp["Brew App Matcher"]
    WingetInstalled --> Catalog["Package Catalog Repository"]
    WingetPrograms --> Correlator["Program Package Correlator"]
    Choco --> Correlator
    BrewCask --> BrewPackages["Brew Package Matcher"]
    BrewApp --> BrewIndex["Brew Cask Index Cache"]
    Correlator --> Catalog
    BrewPackages --> Catalog
    BrewApp --> Candidate["PackageMatch"]
    Catalog --> Candidate
```

Each matcher is a Spring component implementing `PackageMatcher`. The matchers preserve input order and return one `PackageMatch` for each `InstalledProgram`, which allows callers to associate a result with the original Fleet row without relying on a database identity.

## Matching Contract

`PackageMatcher` exposes three operations:

- `getFleetSource()` identifies the Fleet source represented by the matcher, such as Winget packages, Homebrew casks, applications, or generic programs.
- `isForAdoption()` distinguishes a package-manager match used to adopt an unmanaged program from a match representing software already installed by that package manager.
- `match(List<InstalledProgram>)` returns one result per input program, in input order.

The adoption distinction is important. `BrewAppMatcher` and `ChocoAdoptionMatcher` return adoption candidates because their source rows can represent software that was not originally installed by the manager. `WingetInstalledPackageMatcher` and `BrewCaskPackageMatcher` represent manager-owned installations and therefore are not adoption matchers. `WingetPackageMatcher` correlates generic program rows to Winget packages but also marks its result as non-adoption.

## Input Model

`InstalledProgram` is an immutable, builder-created value object representing one row reported by Fleet. It contains:

- The originating `FleetSource`.
- Display name and publisher.
- Windows correlation keys such as upgrade code, product codes, and package family names.
- The `systemComponent` flag.
- Winget IDs reported by the device.
- macOS bundle identifier, application file names, and whether the application is top-level.
- The previously projected package match and adoption match, when available.

The class intentionally uses object identity rather than value equality. Two devices may report equivalent programs, but those reports remain separate input rows and must each receive a result.

## Manager-Specific Matchers

### Winget Installed Package Matcher

`WingetInstalledPackageMatcher` handles rows for `FleetSource.WINGET_PACKAGES`. It collects all Winget IDs from the input, loads matching catalog entries through `PackageCatalogRepository`, and then resolves each row from the resulting ID map.

The matcher follows Winget's own installation identity: an installed package is reported under the package ID used to install it. The result is therefore direct when exactly one ID is present and resolves to a catalog entry. The following safeguards apply:

- No catalog lookup is performed when the complete input contains no Winget IDs.
- A row with more than one Winget ID is marked ambiguous because Fleet can group devices with different IDs under one title.
- A missing catalog entry produces `PackageMatch.noPackage()`.
- Duplicate catalog rows for an ID are resolved deterministically by retaining the first entry returned by the repository.

### Winget Package Matcher

`WingetPackageMatcher` handles generic `FleetSource.PROGRAMS` rows and delegates to `ProgramPackageCorrelator` with `PackageManagerType.WINGET`. Unlike the installed-package matcher, it must infer the catalog package from program metadata rather than trusting a manager-reported ID.

The correlator is also responsible for applying candidate narrowing. `WingetNameNormalizer` supplies the Winget-compatible name and publisher keys used during that process.

### Chocolatey Adoption Matcher

`ChocoAdoptionMatcher` handles generic program rows for adoption. It delegates to `ProgramPackageCorrelator` with `PackageManagerType.CHOCO` and returns `FleetSource.PROGRAMS`.

Chocolatey does not provide an independent correlation mechanism in this module. Its catalog entries carry Winget keys maintained by the project, so the shared program correlation path can use the same installed-program evidence while selecting Chocolatey packages.

### Brew Cask Package Matcher

`BrewCaskPackageMatcher` handles `FleetSource.HOMEBREW_CASKS`. It delegates to `BrewPackageMatcher` with `BrewPackageType.CASK`.

A cask that contains an application is treated as its own Fleet source under the cask token. The cask matcher is not an adoption matcher because the cask token indicates that Homebrew installed and manages the package itself.

### Brew App Matcher

`BrewAppMatcher` handles `FleetSource.APPS` and is the Homebrew adoption path for macOS applications. It obtains a `BrewCaskIndex` from `BrewCaskIndexCache` and evaluates each application independently.

The matching sequence is:

1. Normalize the bundle identifier to lower case.
2. Refuse Apple-owned bundle IDs, known nested applications, applications without a usable bundle ID, and bundle IDs identifying App Store, Setapp, or iOS editions.
3. Derive application names from reported file names when paths are available, otherwise from the display name after removing the `.app` suffix.
4. Find strong name evidence from casks that install or are named as the application.
5. Find weak name evidence from casks that display or remove the application.
6. Combine exact bundle-ID and bundle-ID-prefix candidates with strong or weak name candidates.
7. If bundle ID and name agree, prefer the base cask over its variants.
8. If only an exact bundle ID is available, require a meaningful shared word before accepting a candidate.
9. Select the best candidate using variant status, popularity, and package ID.
10. Return an unambiguous or ambiguous `PackageMatch` according to the remaining candidate count.

The matcher intentionally never treats an application name alone as proof. This prevents a similarly named application from being adopted when its bundle identity is missing or contradictory.

## Candidate Selection And Normalization

### Winget Name Normalization

`WingetNameNormalizer` is a Java port of Winget's initial name-normalization logic. Its output must remain compatible with the index because even small normalization differences can prevent a package lookup.

The normalizer handles:

- Unicode normalization and case folding.
- Leading and trailing symbols, brackets, URLs, paths, and common installer annotations.
- Version expressions and build markers.
- Architecture markers such as X86, X64, Arm, and Arm64.
- Known locale codes.
- Legal-entity suffixes in program and publisher names.
- Special program-name patterns, including selected product-specific forms.

`searchNames` returns the normalized name and, when an architecture was detected, an architecture-qualified form as well. `searchPublisher` produces the publisher key used by the Winget index.

### Candidate Tie-Breaking

`PackageCandidateTieBreak` narrows a set of catalog candidates without inventing a match. Its decision order is:

1. Match versions embedded in the installed program name to versions in candidate IDs.
2. Prefer the base of a complete variant family.
3. Match an explicit architecture in the program name.
4. Select the personal or free edition when the program explicitly identifies itself as personal.
5. Prefer a base edition when the installed name does not identify another edition.

Version comparison uses complete dotted versions rather than only a final numeric segment. This avoids incorrectly treating unrelated packages, such as different Python minor versions, as equivalent. The helper also identifies candidates belonging to another version so downstream correlation can reject them where appropriate.

### Homebrew Shared-Word Evidence

`BrewSharedWord` provides a fallback signal for exact bundle-ID candidates. It tokenizes package IDs and names, ignores generic application words such as `app`, `desktop`, `helper`, and `pro`, and requires words of at least three characters. Matching is substring-based after punctuation is removed, so a meaningful word can be found inside a longer identifier.

This evidence is deliberately weaker than exact bundle-ID and strong-name agreement. It is used only after stronger paths fail, and an empty shared-word result leaves the application unmatched.

## Decision Flow

```mermaid
flowchart TD
    Start["Installed program"] --> Source["Select PackageMatcher"]
    Source --> ManagerId{{"Manager ID available"}}
    ManagerId -->|"Yes"| Direct["Load catalog entry by manager ID"]
    ManagerId -->|"No"| Correlate["Correlate program keys and normalized names"]
    Correlate --> Narrow["Narrow versions, variants, architectures, and editions"]
    Direct --> Count{{"Exactly one usable candidate"}}
    Narrow --> Count
    Count -->|"Yes"| Match["Return PackageMatch.of"]
    Count -->|"No candidate"| None["Return PackageMatch.noPackage"]
    Count -->|"Several candidates"| Ambiguous["Return PackageMatch.ambiguous"]
```

For Homebrew applications, the source-specific flow adds bundle-ID and cask-name evidence before candidate selection:

```mermaid
flowchart TD
    App["Reported macOS application"] --> Bundle["Normalize bundle identifier"]
    Bundle --> Safe{{"Safe to correlate"}}
    Safe -->|"No"| NoApp["No package"]
    Safe -->|"Yes"| Names["Derive display and file names"]
    Names --> Strong["Find strong cask-name candidates"]
    Names --> Weak["Find weak cask-name candidates"]
    Bundle --> Id["Find exact and prefix bundle-ID candidates"]
    Strong --> Agree["Intersect ID and name evidence"]
    Weak --> Agree
    Id --> Agree
    Agree --> Fallback{{"Strong agreement exists"}}
    Fallback -->|"Yes"| Choose["Choose base cask and best candidate"]
    Fallback -->|"No"| Shared["Require a meaningful shared word"]
    Shared --> Choose
    Choose --> Result["Return match or ambiguity"]
```

## Result Semantics

The matchers use three observable outcomes:

- A successful match identifies a catalog entry for the installed program.
- `noPackage` indicates that available evidence was insufficient or that the program was intentionally excluded.
- `ambiguous` indicates that multiple candidates remain and automatic selection would be unsafe.

Callers should preserve ambiguity rather than treating it as a successful match. In particular, multiple Winget IDs, multiple cask candidates, and unresolved edition or variant choices are evidence that human or higher-level policy may be required.

## Dependencies And Integration Boundaries

The module integrates with types and services outside the supplied component set:

- `PackageCatalogEntry`, `PackageManagerType`, and `BrewPackageType` provide catalog and manager metadata.
- `PackageCatalogRepository` supplies catalog entries for direct Winget-ID lookups.
- `ProgramPackageCorrelator` performs shared program-to-package correlation for generic program rows.
- `BrewPackageMatcher` handles Homebrew package matching for casks.
- `BrewCaskIndexCache` and `BrewCaskIndex` expose indexed cask metadata.
- `FleetSource`, `PackageMatch`, and `SoftwarePackageMatch` carry source and match results into RMM read-model processing.

These collaborators are intentionally treated as integration boundaries. The classes in this module focus on evidence selection and manager-specific policy rather than persistence, package installation, or event publication.

## Operational Considerations

### Conservative Adoption

Adoption changes the package-manager ownership of software. The adoption matchers therefore require stronger evidence than a display-name lookup. Bundle identifiers, package-manager IDs, and normalized catalog keys should be retained in diagnostic data when investigating an unexpected no-match or ambiguity.

### Catalog Consistency

The correctness of direct and correlated matches depends on catalog metadata. For Chocolatey, the catalog's maintained Winget keys are particularly important. For Homebrew applications, bundle IDs, app names, weak names, variants, and popularity affect both correctness and deterministic tie-breaking.

### Compatibility With Winget

`WingetNameNormalizer` mirrors Winget's normalization behavior and is coupled to the index format. Changes to its patterns should be made with the corresponding Winget test data and should be evaluated as compatibility changes, not as cosmetic refactoring.

### Input Ordering

Every matcher promises one result per input program in the same order. Any caller that zips programs and results can therefore rely on positional correspondence, provided it does not reorder either list between invocation and consumption.

## Summary

Service Rmm Software Matching is a policy layer between Fleet's installed-software observations and the package catalog used by OpenFrame's RMM workflows. It combines direct manager IDs, Windows program identifiers, Winget-compatible normalization, Homebrew bundle metadata, and conservative candidate tie-breaking. The result is a consistent set of package matches that supports both manager-owned inventory and carefully controlled software adoption without silently guessing when evidence conflicts.
