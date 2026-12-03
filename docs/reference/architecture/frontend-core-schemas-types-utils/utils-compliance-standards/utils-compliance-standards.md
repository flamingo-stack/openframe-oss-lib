# Utils Compliance Standards

The Utils Compliance Standards module provides the shared vocabulary used to identify compliance frameworks throughout the OpenFrame frontend. It defines the canonical display metadata for each supported standard, the official icon-set mark associated with a standard when one exists, and a tolerant name resolver for matching provider or editor spellings to a canonical entry.

The module is a server-safe TypeScript utility in the `openframe-frontend-core` package. It has no React dependency and does not perform network access, persistence, rendering, or policy evaluation.

## Module Location And Ownership

The implementation is `openframe-frontend-core/src/utils/compliance-standards.ts` in the OpenFrame OSS Library repository. The module is published as part of the `@flamingo-stack/openframe-frontend-core` npm package, version `0.0.108` in the repository's current published-artifact metadata.

[View the compliance standards source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/compliance-standards.ts)

## Responsibilities

Utils Compliance Standards has four closely related responsibilities:

1. **Canonical vocabulary** — `COMPLIANCE_STANDARDS` is the authoritative list of supported standards.
2. **Badge metadata** — each entry supplies an internal key, issuing body, large display mark, aliases, and optionally an official logo key.
3. **Input normalization** — `foldStandardName` makes comparison resilient to case, spaces, punctuation, slashes, and colons.
4. **Canonical resolution** — `complianceStandardForName` resolves one or more possible names to the first matching standard, using the longest matching alias within each candidate name.

It deliberately does not decide whether an organization is compliant. It only identifies the framework named by an input and supplies the metadata needed by consuming UI or content code.

## Architecture Overview

The module is intentionally small and data-oriented. Consumers depend on the exported catalog and resolver; the resolver depends on private folding and prefix-matching helpers.

```mermaid
flowchart LR
    Consumer["Frontend consumer"] --> Catalog["COMPLIANCE_STANDARDS"]
    Consumer --> Resolver["complianceStandardForName()"]
    Resolver --> Fold["foldStandardName()"]
    Resolver --> Match["standardForFolded()"]
    Match --> Catalog
    Catalog --> Metadata["ComplianceStandard metadata"]
    Metadata --> Badge["Badge or framework presentation"]
```

### Public API

#### `ComplianceStandard`

`ComplianceStandard` is the exported structural contract for one framework:

| Field | Type | Meaning |
| --- | --- | --- |
| `key` | `string` | Stable canonical identifier, such as `soc2` or `iso27001`. |
| `body` | `string` | Issuing organization or authority printed in the small badge text. |
| `mark` | `string` | Primary display mark, such as `SOC 2`, `27001`, or `CSF`. |
| `aliases` | `readonly string[]` | Folded spellings accepted by the resolver. |
| `logo` | `ComplianceLogoKey` or absent | Official icon-set mark, when one is shipped. |

The type is exported as an interface, so consumers can use it for annotations without importing implementation details.

#### `ComplianceLogoKey`

The private file also exports the `ComplianceLogoKey` union, which constrains official logo references to the supported icon-set keys:

- `aicpa-soc2`
- `iso`
- `iso-iec`
- `nist`
- `cmmc`
- `eu`
- `hhs`

An entry without `logo` is still a valid standard. The consuming badge can fall back to the drawn `ComplianceBadge` treatment rather than assuming every framework has an official supplied mark.

#### `COMPLIANCE_STANDARDS`

`COMPLIANCE_STANDARDS` is a readonly array of 25 canonical entries. It is the source of truth for supported vocabulary and is grouped by family in the source data:

| Family | Canonical entries |
| --- | --- |
| AICPA SOC | `soc1`, `soc2`, `soc3` |
| ISO | `iso27001`, `iso27017`, `iso27018`, `iso27701`, `iso42001`, `iso9001` |
| European Union | `gdpr`, `euaiact`, `nis2`, `dora` |
| Health and payment | `hipaa`, `pcidss` |
| NIST and government security | `nistcsf`, `nist80053`, `nist800171`, `fedramp`, `cmmc` |
| Regional and industry frameworks | `ccpa`, `hitrust`, `csastar`, `cyberessentials`, `tisax` |

The array and its entries are readonly at the type level. Consumers should treat the catalog as immutable configuration rather than adding entries at runtime.

## Resolution Algorithm

The resolver accepts a variadic, readonly list of nullable names:

```typescript
complianceStandardForName(
  ...names: ReadonlyArray<string | null | undefined>
): ComplianceStandard | null
```

This accommodates records that may have several possible sources for a framework name, such as a provider identifier followed by an editor-facing display name.

### Normalization

`foldStandardName` applies the following transformation:

1. Convert the value to lowercase.
2. Remove every character except ASCII letters and digits.
3. Treat `null` and `undefined` as an empty string through the resolver's `name ?? ''` expression.

For example, `SOC 2 Type II` folds to `soc2typeii`, and `ISO/IEC 27001:2022` folds to `isoiec270012022`.

### Prefix Matching

`standardForFolded` tests whether the folded candidate starts with any configured alias. It returns the standard associated with the longest matching alias. This is important when aliases overlap: a more specific alias wins rather than a shorter prefix.

The resolver processes candidate names in argument order. For each name, it folds the value, attempts a match, and immediately returns the first successful `ComplianceStandard`. If every candidate is empty or unmatched, it returns `null`.

```mermaid
flowchart TD
    Start["Candidate names"] --> Next["Read next name"]
    Next --> FoldName["Lowercase and remove non-alphanumerics"]
    FoldName --> HasText{{"Has folded text?"}}
    HasText -->|"No"| MoreNames{{"More names?"}}
    HasText -->|"Yes"| FindAlias["Check aliases by prefix"]
    FindAlias --> Longest["Keep longest matching alias"]
    Longest --> Found{{"Match found?"}}
    Found -->|"Yes"| ReturnStandard["Return canonical ComplianceStandard"]
    Found -->|"No"| MoreNames
    MoreNames -->|"Yes"| Next
    MoreNames -->|"No"| ReturnNull["Return null"]
```

### Why Longest Alias Wins

The longest-prefix rule prevents a broad alias from masking a more precise framework name. It also allows display-oriented suffixes to resolve cleanly:

| Input | Folded form | Resolution |
| --- | --- | --- |
| `SOC 2 Type II` | `soc2typeii` | `soc2` / `SOC 2` |
| `ISO/IEC 27001:2022` | `isoiec270012022` | `iso27001` / `27001` |
| `NIST Cybersecurity Framework` | `nistcybersecurityframework` | `nistcsf` / `CSF` |
| `CPRA` | `cpra` | `ccpa` / `CCPA` |
| `PCI DSS` | `pcidss` | `pcidss` / `DSS` |
| `Unknown framework` | `unknownframework` | `null` |

The match is prefix-based by design. A recognized alias may therefore include a version or qualifier after the framework identifier without requiring a separate catalog entry.

## Supported Standards And Logo Behavior

Each standard combines machine-facing identity with presentation metadata. The issuing body and mark are separate so that a badge can render, for example, `AICPA` as the ring text and `SOC 2` as the prominent mark, or `ISO` and `27001` for an ISO framework.

Official logo availability is intentionally sparse. Standards with a `logo` field can use a supplied official mark from the `icons-v2/compliance-logos` icon set. Standards without one should use the product's generic compliance badge rather than inferring a logo from the issuing body.

```mermaid
flowchart LR
    Resolved["Resolved standard"] --> HasLogo{{"Official logo configured?"}}
    HasLogo -->|"Yes"| Official["Render configured compliance logo"]
    HasLogo -->|"No"| Generic["Render drawn ComplianceBadge"]
    Official --> BadgeOutput["Consistent compliance presentation"]
    Generic --> BadgeOutput
```

The source comments document the provenance and intended use of the marks. Those comments are part of the maintenance contract: adding a logo should correspond to an icon that is actually available in the named icon set and suitable for the product's usage rights.

## Runtime Data Flow

The module can sit between an external or editorial representation of a framework and a presentation component. No external request is made by the utility; all input and output remain in memory.

```mermaid
sequenceDiagram
    participant Source as "Provider or editor"
    participant Consumer as "Frontend consumer"
    participant Utility as "Compliance resolver"
    participant Catalog as "Standards catalog"
    participant Badge as "Badge presentation"
    Source->>Consumer: Supplies framework name or identifier
    Consumer->>Utility: Passes one or more candidate names
    Utility->>Utility: Folds case and punctuation
    Utility->>Catalog: Searches aliases by prefix
    Catalog-->>Utility: Returns longest matching canonical entry
    Utility-->>Consumer: Returns ComplianceStandard or null
    Consumer->>Badge: Uses mark and optional logo
```

## Consumer Guidance

### Resolve Before Rendering

Consumers should resolve an input once and pass the resulting object to presentation code. This keeps alias handling out of components and ensures all surfaces use the same canonical mark.

```typescript
const standard = complianceStandardForName(
  framework.standard,
  framework.displayName,
);

if (standard) {
  renderComplianceBadge({
    body: standard.body,
    mark: standard.mark,
    logo: standard.logo,
  });
}
```

The example assumes a consumer-provided `framework` object and `renderComplianceBadge` function; neither is defined by this module.

### Handle `null` Explicitly

A `null` result means that no configured alias matched the supplied names. Consumers should provide a neutral fallback, omit the badge, or preserve the original text for review. They should not manufacture a `ComplianceStandard` from arbitrary input because the catalog is the controlled vocabulary.

### Preserve Canonical Keys

Use `key` for stable comparisons, filtering, and serialization. Use `mark` for user-facing display. Do not use the display mark as a persistent identifier because several standards can share a mark, such as `CSF` for NIST and HITRUST.

### Do Not Treat Resolution As Validation

A successful match identifies a framework name only. It does not prove that an organization holds a certification, maintains a report, satisfies a control set, or is currently compliant.

## Dependency And Integration Boundaries

The module has no imports and no runtime dependencies. Its integration surface is therefore defined by consumers in the broader frontend core package:

- Data-loading or editorial code can provide one or more raw names.
- UI code can use `body`, `mark`, and `logo` to render a consistent badge.
- Content and trust-center models can store or compare `key` values without duplicating alias rules.
- Icon rendering remains outside this utility; the `logo` value is only the typed key for the icon-set lookup.

This separation keeps the module usable in browser, server, build-time, and test environments.

## Maintenance And Extension

When adding or changing a standard:

1. Choose a stable lowercase `key` that will not be tied to a display spelling.
2. Set `body` and `mark` according to the intended badge presentation.
3. Add folded aliases only for spellings the product actually receives.
4. Check alias overlap and confirm that the longest-prefix behavior still selects the intended entry.
5. Add `logo` only when the corresponding official mark exists in the icon set and its use is approved.
6. Keep the array readonly and preserve the resolver's `null` behavior for unknown names.
7. Update consumers or tests that enumerate the catalog, if applicable.

Alias changes are compatibility changes. Adding an alias can cause previously unknown input to resolve, while changing or removing an alias can change or eliminate a match. Changing a canonical `key` can affect persisted values and cross-package consumers even if the display text remains unchanged.

## Error And Edge-Case Behavior

| Input condition | Behavior |
| --- | --- |
| `null` or `undefined` candidate | Treated as empty and skipped. |
| Empty string or punctuation-only value | Folds to empty and is skipped. |
| Mixed case or punctuation | Normalized before matching. |
| Name with a recognized alias and suffix | Resolves by prefix, such as `SOC 2 Type II` to `soc2`. |
| Several candidates | Returns the first candidate that resolves. |
| Unknown name | Returns `null`. |
| Alias overlap | The longest alias wins within the candidate. |
| No official logo | The returned object has no `logo`; consumers should use the generic badge fallback. |

The folding regex intentionally recognizes ASCII letters and digits only. Non-ASCII characters are removed rather than transliterated, so locale-specific spellings should be represented by explicit aliases if they are required.

## Testing Considerations

Tests for this module should focus on observable contract behavior rather than private helper structure:

- Every catalog entry has a stable key, body, mark, and at least one alias.
- Known aliases resolve to the expected canonical entry.
- Case, spaces, slashes, punctuation, and version suffixes are handled as documented.
- `null`, `undefined`, empty, and unknown inputs return `null` when no later candidate matches.
- Candidate order controls which successful match is returned.
- Overlapping aliases select the longest alias.
- Logo-bearing entries expose only valid `ComplianceLogoKey` values, while logo-less entries remain valid.

## Summary

Utils Compliance Standards is the canonical, server-safe compliance vocabulary for OpenFrame frontend code. `COMPLIANCE_STANDARDS` defines the supported framework metadata, `ComplianceStandard` describes the data contract, and `complianceStandardForName` converts inconsistent external or editorial names into stable entries. Its narrow scope makes it suitable for reuse across trust-center, content, and badge surfaces while leaving certification claims, policy evaluation, and rendering decisions to their respective consumers.
