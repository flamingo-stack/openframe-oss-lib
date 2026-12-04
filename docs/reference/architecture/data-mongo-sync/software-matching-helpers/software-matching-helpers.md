# Software Matching Helpers

The Software Matching Helpers module provides the package-correlation primitives used by the RMM software service in the OpenFrame OSS Library. It converts software rows reported by Fleet into catalog package matches while preserving uncertainty when an installed program could represent multiple packages.

The module is implemented in the `com.openframe.data.service.rmm.software.matching` package under `openframe-data-mongo-sync`. Its components are Spring-managed matchers, value objects, and package-selection utilities. The code supports three related concerns:

- matching packages that a package manager explicitly installed;
- adopting independently discovered programs into a package manager's catalog; and
- normalizing names and narrowing ambiguous catalog candidates without treating weak evidence as certainty.

## Module Scope

The module contains ten core components:

| Component | Responsibility |
| --- | --- |
| `PackageMatcher` | Common contract for one Fleet software source. |
| `InstalledProgram` | Immutable input record containing Fleet-reported identity and previous match state. |
| `WingetInstalledPackageMatcher` | Resolves packages from Winget-reported package IDs. |
| `WingetPackageMatcher` | Correlates ordinary program rows against the Winget catalog. |
| `ChocoAdoptionMatcher` | Correlates ordinary program rows against Chocolatey catalog data using Winget keys. |
| `BrewCaskPackageMatcher` | Delegates Homebrew Cask matching to the Homebrew package matcher. |
| `BrewAppMatcher` | Adopts macOS applications into Homebrew Cask packages. |
| `BrewSharedWord` | Supplies conservative shared-word evidence for ambiguous Homebrew app matches. |
| `WingetNameNormalizer` | Reproduces Winget's name and publisher normalization rules. |
| `PackageCandidateTieBreak` | Narrows multiple catalog candidates using versions, editions, architecture, and naming evidence. |

The implementations depend on catalog and correlation services outside the provided component set, including `PackageCatalogRepository`, `ProgramPackageCorrelator`, `BrewPackageMatcher`, and the Homebrew Cask index types. Those collaborators are treated as integration boundaries here: this document describes how the supplied components call them, not undocumented internals.

## Architecture Overview

The module separates source-specific evidence from common package-selection policy. Matchers identify the Fleet source and whether their result is an adoption candidate. The returned list always corresponds positionally to the input list of installed programs.

```mermaid
flowchart LR
    FleetRows["Fleet Installed Program Rows"] --> Inputs["InstalledProgram Values"]
    Inputs --> WingetId["Winget Installed ID Matcher"]
    Inputs --> WingetCorrelation["Winget Program Correlator"]
    Inputs --> ChocoCorrelation["Chocolatey Program Correlator"]
    Inputs --> BrewCask["Homebrew Cask Matcher"]
    Inputs --> BrewApp["Homebrew App Adoption Matcher"]
    WingetId --> Catalog["Package Catalog"]
    WingetCorrelation --> Catalog
    ChocoCorrelation --> Catalog
    BrewCask --> Catalog
    BrewApp --> CaskIndex["Homebrew Cask Index"]
    BrewApp --> Evidence["ID, Name, and Edition Evidence"]
    Catalog --> Matches["PackageMatch Results"]
    CaskIndex --> Matches
    Evidence --> Matches
```

## Matching Contract

`PackageMatcher` defines three operations:

- `getFleetSource()` identifies the source represented by the matcher.
- `isForAdoption()` distinguishes a package manager's adoption pass from a package manager's own installed-package pass.
- `match(List<InstalledProgram>)` returns one `PackageMatch` for every input program, in the same order.

A matcher should return a no-package result when the available evidence does not identify a catalog entry. It may return an ambiguous result when a best candidate can be selected for ordering or presentation but multiple candidates remain possible. This distinction prevents an uncertain correlation from being treated as an exact package identity.

## Input Model

`InstalledProgram` is a Lombok builder-backed immutable value object. Its fields represent several classes of package-manager identity:

- `fleetSource`, `name`, and `publisher` describe the reported software row;
- `upgradeCode` and `productCodes` support Windows program correlation;
- `packageFamilyNames` supports package-family correlation;
- `wingetIds` contains the package IDs reported by Winget itself;
- `bundleIdentifier`, `appFileNames`, and `topLevelApp` support macOS application matching;
- `systemComponent` identifies system software; and
- `storedMatch` and `storedAdoptionMatch` preserve read-model results from earlier projection work.

The collection fields default to empty lists. The class intentionally does not override identity equality: equal-looking rows from different devices remain separate input records.

## Source-Specific Matchers

### Winget Installed Package Matching

`WingetInstalledPackageMatcher` handles `FleetSource.WINGET_PACKAGES` and is not an adoption matcher. It collects all Winget IDs from the input rows, performs one bulk catalog lookup for the Winget manager, and indexes the returned entries by package ID.

For each program:

1. More than one reported Winget ID produces an ambiguous result because Fleet can group devices under one title even when their installed IDs differ.
2. One ID is looked up in the bulk result map.
3. A known entry produces an exact package match.
4. A missing ID or missing catalog entry produces a no-package result.

The bulk lookup avoids a catalog query per row and ensures that duplicate catalog rows with the same ID resolve consistently by retaining the first entry.

### Winget Program Matching

`WingetPackageMatcher` handles `FleetSource.PROGRAMS` and delegates to `ProgramPackageCorrelator` with `PackageManagerType.WINGET`. It is not an adoption matcher. The detailed correlation keys and candidate narrowing are intentionally owned by the collaborator rather than duplicated in this adapter.

### Chocolatey Adoption Matching

`ChocoAdoptionMatcher` also consumes `FleetSource.PROGRAMS`, but marks its results as adoption results. It delegates to `ProgramPackageCorrelator` with `PackageManagerType.CHOCO`.

The implementation comment documents an important catalog invariant: Chocolatey does not provide its own correlation in this path, so catalog entries use Winget keys prepared by the application. The matcher therefore shares the common program-correlation boundary while selecting Chocolatey as the manager type.

### Homebrew Cask Package Matching

`BrewCaskPackageMatcher` handles `FleetSource.HOMEBREW_CASKS` and is not an adoption matcher. It delegates to `BrewPackageMatcher` with `BrewPackageType.CASK`, preserving the distinction between a cask installed by Brew and an application discovered independently.

### Homebrew Application Adoption Matching

`BrewAppMatcher` handles `FleetSource.APPS` and is an adoption matcher. It uses a cached `BrewCaskIndex` and applies multiple evidence sources to each application:

1. Reject applications without a usable bundle identifier.
2. Reject Apple-owned bundle identifiers and known nested applications.
3. Reject bundle identifiers that identify App Store, Setapp, or iOS editions.
4. Build normalized names from application file names, or from the display name when file names are absent.
5. Find strong name evidence and weak name evidence in the Cask index.
6. Intersect name evidence with exact or prefix bundle-ID evidence.
7. If ID and name evidence agree, select a base cask and remove its variants from consideration.
8. If only an exact bundle ID is available, require a meaningful shared word before accepting the match.
9. Select the best candidate by variant status, popularity, and package ID.

An exact bundle ID is therefore not always sufficient. This is deliberate: a cask can list other applications in cleanup metadata, so a bundle ID without a corroborating application name may identify a related application rather than the installed one.

```mermaid
flowchart TD
    App["Installed macOS Application"] --> Bundle["Read Bundle Identifier"]
    Bundle --> Valid{{"Usable and eligible?"}}
    Valid -->|"No"| NoMatch["No Package Match"]
    Valid -->|"Yes"| Names["Normalize Display and File Names"]
    Names --> Strong["Find Strong Name Casks"]
    Names --> Weak["Find Weak Name Casks"]
    Bundle --> Ids["Find Exact and Prefix ID Casks"]
    Strong --> Agreement["Intersect ID and Name Evidence"]
    Weak --> Agreement
    Ids --> Agreement
    Agreement -->|"Agreement exists"| Choose["Remove Variants and Rank"]
    Agreement -->|"Exact ID only"| Shared["Require a Meaningful Shared Word"]
    Shared -->|"No shared word"| NoMatch
    Shared -->|"Shared word"| Choose
    Choose --> Result["Exact or Ambiguous Package Match"]
```

## Name Normalization

`WingetNameNormalizer` is a package-private utility that ports Winget's initial name-normalization behavior. Its correctness depends on preserving Winget's ordering and normalization details; the source comment notes that the corresponding test suite uses Winget's own test data.

The normalizer provides four principal operations:

- `searchNames` returns the normalized search name, including an architecture-qualified form before the architecture-free fallback when architecture is detected.
- `normalize` applies Unicode folding, trimming, wrapper removal, architecture extraction, locale removal, version and bracket cleanup, and separator-aware word processing.
- `normalizePublisher` applies publisher-specific cleanup, including legal-entity handling.
- `searchPublisher` folds the publisher and produces the key used for catalog search.

Architecture handling is ordered. Combined 32/64-bit forms are recognized before x64 and x86 forms, and ARM forms are handled separately. Locale removal is restricted to known locale codes so that arbitrary text resembling a locale is not silently discarded.

The implementation also handles catalog-specific edge cases such as SAP package identifiers, KB numbers, file paths, URLs, bracketed editions, Roblox and Bomgar names, and legal-entity suffixes. These rules are not generic fuzzy matching: they are compatibility behavior intended to produce the same keys as the Winget index.

## Candidate Tie-Breaking

`PackageCandidateTieBreak` narrows a list of `PackageCatalogEntry` candidates without inventing a candidate when the evidence is inconclusive. Its `narrow` method applies the first successful strategy in this order:

1. Match the installed version to version-bearing package IDs.
2. Select a base package when all remaining IDs are variants of it.
3. Match an explicitly named architecture such as x64, x86, or arm64.
4. Select the Free edition for a program explicitly marked `(personal)`.
5. Select a base edition when the program name does not identify one of its edition suffixes.

Version handling compares complete dotted versions rather than only the final segment. For example, a package version ending in `3.3` must not be confused with every package in a `3.x` family. Package IDs and catalog names are both checked when determining whether a candidate represents another version.

If no strategy produces a unique decision, `narrow` returns the original candidate list. That behavior preserves ambiguity for the caller instead of applying an unsafe arbitrary choice.

## Homebrew Shared-Word Evidence

`BrewSharedWord` supports the final fallback in `BrewAppMatcher`. It extracts words of at least three characters, excludes generic application words such as `app`, `desktop`, `helper`, and `pro`, and compares compacted text so a word can occur inside a longer token. For example, a meaningful token can be recognized inside a compound identifier.

The utility compares both directions:

- words from the application name against the cask's token, display name, app names, and weak app names; and
- words from the cask metadata against the application names.

Cask variants are evaluated using their base token before shared-word comparison. The result is only supporting evidence; it is used after exact bundle-ID candidates have been found and does not by itself create a match.

## Result Semantics

The matchers expose three practically important outcomes:

| Outcome | Meaning |
| --- | --- |
| Package match | Evidence identifies one catalog package. |
| Ambiguous match | A preferred candidate exists, but multiple catalog packages remain plausible. |
| No package match | No safe catalog correlation was found. |

The difference between an exact match and an adoption match is carried by the matcher metadata (`isForAdoption`) rather than by a separate input type. Consumers can therefore run the same positional result pipeline while deciding whether a result should be adopted into a package-manager-managed inventory.

## End-to-End Processing Flow

```mermaid
sequenceDiagram
    participant Service as "RMM Software Service"
    participant Matcher as "PackageMatcher"
    participant Catalog as "Catalog or Correlator"
    participant Policy as "Candidate Selection Policy"

    Service->>Matcher: Provide ordered InstalledProgram rows
    Matcher->>Matcher: Identify Fleet source and adoption mode
    Matcher->>Catalog: Query IDs or correlate program attributes
    Catalog-->>Matcher: Return catalog entries or candidates
    Matcher->>Policy: Normalize, corroborate, or narrow candidates
    Policy-->>Matcher: Exact, ambiguous, or empty decision
    Matcher-->>Service: Return one PackageMatch per input row
```

## Design Invariants

- **Positional output:** every matcher returns one result per input program, in input order.
- **Evidence before selection:** identifiers, names, versions, editions, and architecture are combined before a candidate is selected.
- **Conservative ambiguity:** multiple plausible IDs or candidates remain ambiguous rather than being silently merged.
- **Manager-specific semantics:** adoption status and Fleet source are explicit properties of each matcher.
- **Catalog compatibility:** Winget normalization follows the external index's established rules; changing it can make valid packages unsearchable.
- **Variant awareness:** base packages and variants are collapsed only when the candidate set proves that relationship.
- **Immutable inputs:** `InstalledProgram` instances carry report data and stored state without mutating the original Fleet row.

## Maintenance Guidance

When modifying this module, preserve the ordering of normalization and tie-break rules. A seemingly harmless regex change can alter catalog keys or cause a different package edition to win. Changes to `WingetNameNormalizer`, `PackageCandidateTieBreak`, or public matcher behavior should be covered by tests for positive matches, no-match cases, and ambiguity cases.

For Homebrew adoption behavior, test at least these boundaries:

- missing and Apple bundle identifiers;
- nested applications and alternate App Store or Setapp editions;
- exact versus prefix bundle IDs;
- strong versus weak name evidence;
- cask variants and popularity tie-breaking; and
- cleanup-only bundle IDs that lack a shared application word.

For Windows and Winget behavior, test multiple IDs, missing catalog entries, version families, architecture suffixes, personal editions, locale suffixes, and publisher normalization. The module should continue to prefer a safe no-match or ambiguous result over a false positive.

## Source Layout

The implementation resides under:

```text
openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/software/matching/
```

The source files represented by this documentation are `PackageMatcher.java`, `InstalledProgram.java`, `WingetInstalledPackageMatcher.java`, `WingetPackageMatcher.java`, `ChocoAdoptionMatcher.java`, `BrewCaskPackageMatcher.java`, `BrewAppMatcher.java`, `BrewSharedWord.java`, `WingetNameNormalizer.java`, and `PackageCandidateTieBreak.java`.
