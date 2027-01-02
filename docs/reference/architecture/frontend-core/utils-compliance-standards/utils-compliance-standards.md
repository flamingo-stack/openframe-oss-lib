# Utils Compliance Standards

The Utils Compliance Standards module provides the canonical vocabulary and name-resolution logic for compliance frameworks used by OpenFrame frontend surfaces. It maps a framework name or external system identifier to a stable standard definition containing the issuing body, badge mark, accepted aliases, and—when available—the corresponding official logo key.

The module is server-safe and has no React dependency. Its primary consumer is expected to be a badge, trust-center, or framework-display surface that needs consistent recognition of names such as `SOC 2 Type II`, `ISO/IEC 27001:2022`, or `NIST SP 800-53`.

## Module Location And Distribution

The implementation is in `openframe-frontend-core/src/utils/compliance-standards.ts` within the OpenFrame frontend core package. The package is published as `@flamingo-stack/openframe-frontend-core`.

[View the implementation in the repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/compliance-standards.ts)

## Responsibilities

The module has four focused responsibilities:

- Define the supported compliance-standard vocabulary in one ordered registry.
- Provide stable keys for application logic and persistence.
- Provide display metadata for badges, including the issuing body and short mark.
- Resolve one or more possible names through normalization and alias matching.

It deliberately does not render badges, load image assets, fetch compliance data, or validate whether an organization actually holds a certification. It only identifies the standard named by supplied text.

## Architecture Overview

```mermaid
flowchart LR
    Input["Framework Name Or System Identifier"] --> Resolver["complianceStandardForName"]
    Resolver --> Fold["foldStandardName"]
    Fold --> Match["standardForFolded"]
    Registry["COMPLIANCE_STANDARDS Registry"] --> Match
    Match --> Result["ComplianceStandard Or Null"]
    Result --> Badge["Badge Or Trust Center Surface"]
    Result --> Logic["Application Logic"]
```

The public resolver coordinates two internal helpers and the static registry:

1. `complianceStandardForName` examines the supplied candidates in order.
2. `foldStandardName` removes presentation differences such as spaces, slashes, and punctuation.
3. `standardForFolded` finds an alias at the start of the folded value.
4. The matching `ComplianceStandard` is returned, or `null` is returned when no candidate matches.

## Public Data Model

### `ComplianceStandard`

`ComplianceStandard` is the metadata contract for one supported standard.

| Property | Type | Purpose |
| --- | --- | --- |
| `key` | `string` | Stable application key, such as `soc2` or `iso27001`. |
| `body` | `string` | Issuing body or authority printed on the badge ring, such as `AICPA`, `ISO`, or `NIST`. |
| `mark` | `string` | Large display mark printed on the badge, such as `SOC 2`, `27001`, or `CSF`. |
| `aliases` | `readonly string[]` | Folded spellings that may identify the standard. |
| `logo` | `ComplianceLogoKey` | Optional official icon-set mark. Its absence means a generic `ComplianceBadge` can be used. |

The interface is read-only at the collection level through `readonly` properties and is intended to be consumed as immutable metadata.

### `ComplianceLogoKey`

The implementation defines these official logo keys:

- `aicpa-soc2`
- `iso`
- `iso-iec`
- `nist`
- `cmmc`
- `eu`
- `hhs`

A standard without a `logo` property is still fully recognized. The missing logo indicates only that no official mark is shipped for that entry in the icon set.

## Standard Registry

`COMPLIANCE_STANDARDS` is the canonical ordered list. It currently includes 25 entries:

| Family | Keys | Issuing Body Or Bodies |
| --- | --- | --- |
| AICPA SOC | `soc1`, `soc2`, `soc3` | AICPA |
| ISO | `iso27001`, `iso27017`, `iso27018`, `iso27701`, `iso42001`, `iso9001` | ISO |
| European regulations | `gdpr`, `euaiact`, `nis2`, `dora` | EU |
| Healthcare | `hipaa` | HHS |
| Payment security | `pcidss` | PCI |
| NIST | `nistcsf`, `nist80053`, `nist800171` | NIST |
| Government and defense | `fedramp`, `cmmc` | US GOV or DoD |
| Regional privacy | `ccpa` | CA |
| Other assurance frameworks | `hitrust`, `csastar`, `cyberessentials`, `tisax` | HITRUST, CSA, NCSC, or ENX |

The registry stores aliases in folded form. For example, `isoiec27001` is an alias for `iso27001`, while display punctuation such as the slash in `ISO/IEC` is removed before matching.

## Name Resolution

### Resolution Contract

The exported function is:

```typescript
complianceStandardForName(
  ...names: ReadonlyArray<string | null | undefined>
): ComplianceStandard | null
```

It accepts any number of optional candidate names. The function returns the first candidate that resolves to a supported standard. If every candidate is empty, nullish, or unknown, it returns `null`.

This supports integrations where a record may contain both a machine identifier and a human-readable display name. Callers can pass both without implementing fallback logic themselves.

### Folding Rules

`foldStandardName` applies the following normalization:

1. Convert the input to lowercase.
2. Remove every character that is not an ASCII letter or digit.
3. Preserve the resulting sequence for prefix comparison.

Consequently, the following forms fold consistently:

| Input | Folded Value | Resolved Standard |
| --- | --- | --- |
| `SOC 2 Type II` | `soc2typeii` | `soc2` |
| `ISO/IEC 27001:2022` | `isoiec270012022` | `iso27001` |
| `NIST SP 800-53` | `nistsp80053` | `nist80053` |
| `PCI-DSS` | `pcidss` | `pcidss` |

The resolver uses prefix matching rather than exact matching so descriptive suffixes such as `Type II` and year editions do not prevent recognition.

### Longest Alias Wins

For each folded candidate, `standardForFolded` checks every alias in the registry and keeps the matching alias with the greatest length. This prevents a more specific alias from being shadowed by a shorter one and makes the matching policy explicit.

```mermaid
flowchart TD
    Candidate["Candidate Name"] --> FoldCandidate["Lowercase And Remove Non-Alphanumeric Characters"]
    FoldCandidate --> EmptyCheck{{"Folded Value Empty?"}}
    EmptyCheck -->|"Yes"| NextCandidate["Try Next Candidate"]
    EmptyCheck -->|"No"| AliasScan["Scan All Standard Aliases"]
    AliasScan --> PrefixCheck{{"Alias Is A Prefix?"}}
    PrefixCheck -->|"No"| AliasScan
    PrefixCheck -->|"Yes"| LengthCheck{{"Alias Longer Than Current Best?"}}
    LengthCheck -->|"Yes"| SaveBest["Save Standard As Best Match"]
    LengthCheck -->|"No"| AliasScan
    SaveBest --> AliasScan
    AliasScan --> MatchResult["Return Best Standard Or Null"]
```

The longest-alias rule is important for families with related spellings. It also ensures that a standard is selected based on the most specific registered identity rather than the first incidental prefix encountered.

## Candidate Precedence

When multiple names are supplied, candidate order is significant:

```typescript
const standard = complianceStandardForName(
  externalStandardId,
  displayName,
);
```

The function evaluates `externalStandardId` first. If it resolves, the display name is not considered. If it does not resolve, the display name becomes the fallback candidate. This makes it possible to prefer a trusted system identifier while retaining compatibility with editor-entered text.

```mermaid
sequenceDiagram
    participant Caller
    participant Resolver as Resolver
    participant Fold as Name Folding
    participant Registry as Standard Registry
    Caller->>Resolver: Provide candidate names
    Resolver->>Fold: Fold first candidate
    Fold-->>Resolver: Normalized candidate
    Resolver->>Registry: Find longest matching alias
    Registry-->>Resolver: Standard or no match
    alt Match found
        Resolver-->>Caller: Return ComplianceStandard
    else No match
        Resolver->>Fold: Fold next candidate
        Fold-->>Resolver: Normalized candidate
        Resolver->>Registry: Find longest matching alias
        Registry-->>Resolver: Standard or no match
        Resolver-->>Caller: Return match or null
    end
```

## Badge And Icon Integration

The returned metadata is designed to separate recognition from presentation:

```typescript
const standard = complianceStandardForName(frameworkName);

if (standard) {
  const label = `${standard.body} ${standard.mark}`;
  const logo = standard.logo;
  // Render the official logo when logo is present, otherwise use ComplianceBadge.
}
```

A consuming surface can use:

- `key` for stable comparisons, filtering, or serialized state.
- `body` for the issuing organization shown in small text.
- `mark` for the prominent badge label.
- `logo` to select an official asset from `icons-v2/compliance-logos`.
- The absence of `logo` to select the generic drawn compliance badge.

The module does not establish legal or certification status. A successful match means only that the supplied name corresponds to a known vocabulary entry.

## Data Flow And Failure Behavior

```mermaid
flowchart TD
    Source["Framework Record"] --> Candidates["System ID And Display Name"]
    Candidates --> Resolver["complianceStandardForName"]
    Resolver --> Known["Known Standard"]
    Resolver --> Unknown["Unknown Or Missing Name"]
    Known --> Metadata["Key Body Mark Aliases And Optional Logo"]
    Metadata --> Presentation["Compliance Badge Or Framework UI"]
    Unknown --> Fallback["Caller Chooses Fallback Or Omits Badge"]
```

Failure is intentionally non-throwing for ordinary unknown input. Nullish values are converted to an empty string during folding, and an unrecognized value results in `null`. Callers should therefore check the return value before reading metadata.

## Design Constraints

- **Server-safe:** The file contains types, constants, and pure functions only. It does not import React, browser APIs, network clients, or framework-specific runtime code.
- **Deterministic:** The same ordered inputs and registry produce the same result.
- **Extensible:** Adding a framework normally requires one registry entry and, when applicable, a logo key supported by the icon set.
- **Prefix-aware:** Human display names may include editions, years, or descriptive suffixes after the canonical alias.
- **Explicitly bounded:** Only standards registered in `COMPLIANCE_STANDARDS` are recognized.

## Extension Guidelines

When adding a standard:

1. Choose a stable, lowercase `key`.
2. Set `body` to the issuing organization shown by the badge design.
3. Set `mark` to the prominent display text.
4. Add folded aliases that cover trusted system identifiers and common display spellings.
5. Add a `logo` only when the official icon-set asset is available and approved.
6. Consider whether the alias can overlap another alias and verify that the longest-alias rule produces the intended result.
7. Keep aliases lowercase and alphanumeric because the resolver compares them against folded input.

When changing or removing a key, review all consumers that may persist or compare the stable key. The package is published for reuse, so public vocabulary changes can affect downstream frontend applications.

## Operational Examples

### Resolve A Display Name

```typescript
const result = complianceStandardForName('ISO/IEC 27001:2022');

// result?.key === 'iso27001'
// result?.body === 'ISO'
// result?.mark === '27001'
// result?.logo === 'iso-iec'
```

### Use A Machine ID With A Display Fallback

```typescript
const result = complianceStandardForName(
  record.standard,
  record.displayName,
);

if (!result) {
  return null;
}

return {
  standardKey: result.key,
  badgeBody: result.body,
  badgeMark: result.mark,
  logoKey: result.logo,
};
```

### Handle Unknown Input

```typescript
const result = complianceStandardForName('An Internal Control Framework');

if (result === null) {
  // Do not invent a standard key or render an official compliance mark.
}
```

## Testing Considerations

The pure resolver is suitable for table-driven tests covering:

- Exact aliases such as `soc2` and `gdpr`.
- Punctuation and whitespace folding, such as `ISO/IEC 27001:2022`.
- Descriptive suffixes, such as `SOC 2 Type II`.
- Multiple candidates where the first candidate resolves.
- Multiple candidates where the first candidate is unknown and the fallback resolves.
- Nullish and empty candidates.
- Unknown names returning `null`.
- Alias overlap and longest-alias selection.
- Entries with and without an official `logo`.

No runtime side effects are required to exercise these cases; tests can call the resolver directly and compare the returned metadata.

## Summary

Utils Compliance Standards is the shared, server-safe compliance vocabulary for OpenFrame frontend code. Its static registry captures supported framework metadata, while `complianceStandardForName` turns inconsistent external or editor-provided names into a stable `ComplianceStandard` result. The longest-prefix alias strategy tolerates common display variations without guessing unsupported standards, and optional logo metadata lets presentation code choose between an official mark and the generic compliance badge.
