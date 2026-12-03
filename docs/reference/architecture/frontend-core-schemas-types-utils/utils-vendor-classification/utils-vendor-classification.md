# Utils Vendor Classification

The Utils Vendor Classification module provides the presentation metadata and ordering rules for vendor classifications used by the OpenFrame frontend. It translates server-owned classification values into human-readable labels, descriptions, groups, icons, and—where applicable—OpenFrame-branded words.

The module deliberately does not define the classification vocabulary. The database remains the authority for which values exist and which values are valid. Unknown values continue to work and are intended to be rendered by callers using a title-case fallback.

The module is part of the frontend utility and schema surface published through the `@flamingo-stack/openframe-frontend-core` package.

## Responsibilities

The module has four focused responsibilities:

- Store curated display metadata for classifications that deserve special presentation.
- Resolve a classification into its copy and visual group.
- Identify classifications that use the OpenFrame mark treatment.
- Provide a stable order for classification filter lists while preserving unknown server values.

It does not validate database values, query vendors, persist data, resolve icons, or perform title casing itself.

## Architectural Context

Vendor classification values originate outside this module. The server and database provide the raw string, while this utility enriches selected values for presentation. Components can therefore support new server values without requiring a frontend release for basic rendering; a frontend change is only needed when a new value should receive curated copy or special styling.

```mermaid
flowchart LR
    Database["Database Classification Vocabulary"] --> Server["Server Vendor Data"]
    Server --> Frontend["Frontend Vendor Data"]
    Frontend --> Utility["Utils Vendor Classification"]
    Utility --> Copy["Labels, Descriptions, Groups, Icons"]
    Utility --> Ordering["Filter Ordering"]
    Copy --> UI["Tags, Filters, Cards, Tooltips"]
    Ordering --> UI
```

### Ownership Boundary

The ownership boundary is intentional:

| Concern | Owner | Behavior |
| --- | --- | --- |
| Valid classification values | Database | The database vocabulary and constraint define validity. |
| Values present in a catalog | Server and catalog data | Filters are built from rows that exist. |
| Curated presentation metadata | Utils Vendor Classification | Known values receive labels, descriptions, groups, and icons. |
| Unknown-value fallback | Calling UI | An unenriched value remains usable and can be displayed in title case. |
| Icon rendering | Shared icon resolver | The utility supplies an icon name and tone as data. |

## Classification Model

The module defines `VendorClassificationValue` as a string. This is intentionally open-ended rather than a closed TypeScript union, because the database owns the vocabulary.

`VendorClassificationCopy` contains the optional presentation metadata for one value:

- `label`: Text used on a tag, filter, or plain-text surface.
- `description`: Tooltip-oriented explanation of the classification.
- `group`: One of `license`, `lifecycle`, or `openframe`.
- `word`: Optional word shown beside the OpenFrame mark. It is used by OpenFrame classifications.
- `icon`: Optional `VendorClassificationIconConfig`.

`VendorClassificationIconConfig` contains:

- `name`: An icon name understood by the shared icon resolver. The resolver may accept aliases, design-system kebab names, or Lucide names.
- `tone`: One of `accent`, `neutral`, or `warning`.

```mermaid
classDiagram
    class VendorClassificationCopy {
        +string label
        +string description
        +VendorClassificationGroup group
        +string word
        +VendorClassificationIconConfig icon
    }
    class VendorClassificationIconConfig {
        +string name
        +IconTone tone
    }
    class VendorClassificationValue {
        <<type>>
        string
    }
    class VendorClassificationGroup {
        <<union>>
        license
        lifecycle
        openframe
    }
    VendorClassificationCopy --> VendorClassificationIconConfig : optional icon
    VendorClassificationCopy --> VendorClassificationGroup : assigns group
```

## Classification Groups

### OpenFrame Group

The `openframe` group represents OpenFrame-specific selections or product relationships. These values use the OpenFrame mark and provide a `word` for the branded treatment.

The configured values are:

| Server Value | Label | Word | Description |
| --- | --- | --- | --- |
| `openframe_selected` | OpenFrame Selected | Selected | Vendors selected by the OpenFrame team for excellence, community support, and MSP-specific value. |
| `openframe_connect` | OpenFrame Connect | Connect | Services OpenFrame connects to and manages for clients, such as Microsoft 365 and Google Workspace, alongside devices and tickets. |
| `openframe_shipped` | OpenFrame Shipped | Shipped | Tools and OpenFrame products released in the current OpenFrame product, rather than items on the roadmap. |

All three values use the `openframe-logo` icon with the `accent` tone.

### License Group

The `license` group describes how software is licensed:

| Server Value | Label | Description | Icon | Tone |
| --- | --- | --- | --- | --- |
| `open_source` | Open Source | Released under an OSI-approved open-source license. | `code` | `accent` |
| `source_available` | Source-available | Public source code with restrictions such as SSPL, BSL, the Elastic License, company-size limits, or restrictions on offering the software as a service. | `file-code` | `neutral` |
| `commercial` | Commercial | Proprietary software sold by the vendor. | `dollar` | `neutral` |

### Lifecycle Group

The `lifecycle` group describes the product's maintenance or support status:

| Server Value | Label | Description | Icon | Tone |
| --- | --- | --- | --- | --- |
| `end_of_life` | End of life | The vendor has discontinued or retired the product and provides no new releases. | `alert-triangle` | `warning` |
| `end_of_support` | End of support | The vendor no longer provides support or security fixes, although the product can still be obtained. | `clock` | `warning` |
| `unmaintained` | Unmaintained | No release for years and no official end-of-life notice. | `pause-circle` | `warning` |

A lifecycle classification can be used as a tag and filter. The source comments also establish that a card's single tag remains the license classification when both license and lifecycle information are available; this utility supplies the group information that lets consuming UI code make that distinction.

## Public API

### `VENDOR_CLASSIFICATION_COPY`

`VENDOR_CLASSIFICATION_COPY` is a read-only record keyed by the raw server value. Its object-key order is significant because it defines the curated display order used by `compareVendorClassifications`.

The order is:

1. `openframe_selected`
2. `openframe_connect`
3. `openframe_shipped`
4. `open_source`
5. `source_available`
6. `commercial`
7. `end_of_life`
8. `end_of_support`
9. `unmaintained`

The record is typed as `Readonly<Record<string, VendorClassificationCopy>>`, so consumers should treat both the record and its entries as configuration rather than mutable application state.

### `vendorClassificationCopy`

```typescript
vendorClassificationCopy(
  value: string | null | undefined,
): VendorClassificationCopy | undefined
```

Returns the curated copy for a known classification. It returns `undefined` when:

- The value is `null`.
- The value is `undefined`.
- The value is an empty string.
- The value is not an own property of `VENDOR_CLASSIFICATION_COPY`.

The implementation uses `hasOwnProperty` explicitly, which prevents inherited object properties from being treated as classifications.

### `vendorClassificationGroup`

```typescript
vendorClassificationGroup(
  value: string | null | undefined,
): VendorClassificationGroup | undefined
```

Returns the group from `vendorClassificationCopy(value)`. Unknown, empty, null, and undefined values return `undefined`.

This helper keeps group selection consistent with copy resolution: callers do not need to duplicate the lookup or infer a group from a label.

### `isOpenFrameClassification`

```typescript
isOpenFrameClassification(
  value: string | null | undefined,
): boolean
```

Returns `true` only when the resolved group is `openframe`. It returns `false` for every unknown, empty, null, undefined, license, and lifecycle value.

This is the appropriate predicate for selecting the OpenFrame mark treatment instead of checking whether a raw value happens to begin with `openframe_`.

### `compareVendorClassifications`

```typescript
compareVendorClassifications(a: string, b: string): number
```

Sorts classification values for filter lists using two rules:

1. Known values use the curated order from `VENDOR_CLASSIFICATION_COPY`.
2. Unknown values appear after all known values and are sorted with `localeCompare`.

When both values are unknown, their relative order is determined entirely by `a.localeCompare(b)`. When one value is known, the known value sorts first.

```mermaid
flowchart TD
    Start["Compare Two Classification Values"] --> FindA["Find First Value in Curated Order"]
    FindA --> FindB["Find Second Value in Curated Order"]
    FindB --> KnownCheck{"Either Value Is Known?"}
    KnownCheck -->|"No"| Alphabetical["Use localeCompare"]
    KnownCheck -->|"Yes"| FirstUnknown{"First Value Is Unknown?"}
    FirstUnknown -->|"Yes"| SecondKnown["Place First Value After Second"]
    FirstUnknown -->|"No"| SecondUnknown{"Second Value Is Unknown?"}
    SecondUnknown -->|"Yes"| FirstKnown["Place First Value Before Second"]
    SecondUnknown -->|"No"| Curated["Compare Curated Positions"]
    Alphabetical --> Result["Return Sort Result"]
    SecondKnown --> Result
    FirstKnown --> Result
    Curated --> Result
```

## Presentation Flow

A typical consumer receives a raw classification from vendor data, asks this module for enrichment, and then chooses a rendering strategy. Unknown values follow the fallback path rather than being discarded.

```mermaid
sequenceDiagram
    participant Data as Vendor Data
    participant UI as Frontend Component
    participant Utils as Utils Vendor Classification
    participant Icons as Shared Icon Resolver
    Data->>UI: Provide raw classification string
    UI->>Utils: Call vendorClassificationCopy(value)
    alt Curated value
        Utils-->>UI: Return label, description, group, and icon metadata
        UI->>Icons: Resolve configured icon name
        Icons-->>UI: Return icon definition
        UI-->>UI: Render curated tag, filter, or tooltip
    else Unknown or empty value
        Utils-->>UI: Return undefined
        UI-->>UI: Render title-case fallback or omit optional enrichment
    end
```

## Filter Ordering Behavior

The sorting helper is designed for a list built from values that actually occur in the catalog. It does not add absent classifications. This means a filter list can contain only a subset of the curated values, while still placing those values in the intended relative order.

For example, given the values `commercial`, `openframe_shipped`, `custom_status`, and `open_source`, the resulting order is:

```text
openframe_shipped
open_source
commercial
custom_status
```

The example demonstrates that:

- The OpenFrame value appears before license values.
- License values retain their curated order.
- The unknown server value is retained and placed afterward alphabetically relative to other unknown values.

## Integration Guidance

### Rendering A Tag

A tag renderer should first resolve the copy. When copy exists, it can use `label`, `group`, and `icon`. When copy does not exist, it should retain the raw value and apply the product's existing title-case fallback.

### Rendering A Filter

A filter should be built from classifications present in the server data, then sorted with `compareVendorClassifications`. It should not iterate over `VENDOR_CLASSIFICATION_COPY` to manufacture filter options for values that do not occur in the catalog.

### Rendering OpenFrame Branding

Use `isOpenFrameClassification` to select the OpenFrame mark treatment. For a known OpenFrame value, use its `word` alongside the mark. Do not assume that every classification has a `word`; the field is optional and is specific to the OpenFrame group.

### Rendering Icons

Pass `icon.name` and `icon.tone` to the shared icon resolver and visual system. The utility intentionally stores icon configuration as data, allowing the resolver to own icon lookup and allowing callers to remain independent of icon implementation details.

### Adding A New Curated Value

When a new server value needs special presentation:

1. Add the value to the database vocabulary first, if it is a new valid classification.
2. Add a `VendorClassificationCopy` entry to `VENDOR_CLASSIFICATION_COPY`.
3. Select the correct group and provide concise label and tooltip copy.
4. Add an icon only when the consuming presentation requires one.
5. Place the entry in the desired display order.
6. Preserve the unknown-value fallback for values not yet enriched.

Adding an entry here does not make a value valid in the database. Conversely, adding a database value without a frontend entry is supported, but it will use the consumer's fallback presentation.

## Edge Cases And Invariants

- Classification values are case-sensitive record keys. A differently cased value is treated as unknown.
- Empty strings are treated as absent by the lookup helpers.
- `null` and `undefined` are safe inputs to all lookup and OpenFrame-predicate helpers.
- Unknown values are not errors and are not removed by the sorting helper.
- The database, not the TypeScript module, defines the allowed vocabulary.
- The OpenFrame mark is selected by group resolution, not by string-prefix matching.
- `word` is optional and should not be read without checking that the resolved copy provides it.
- Icon names are resolver inputs, not imported icon components.
- The configured display order depends on object insertion order; changes to entry order change filter ordering.

## Maintenance Considerations

This module is intentionally small and declarative. Most changes should be limited to the classification record rather than the lookup functions. Keep descriptions suitable for tooltips, keep labels short enough for tags and filters, and preserve the distinction between license, lifecycle, and OpenFrame semantics.

When changing a public classification key, consider both server data and downstream frontend consumers. The published frontend package is consumed by other OpenFrame applications, so renaming a key can create a cross-package compatibility issue even when the TypeScript change is local.

## Source Location

The implementation is located at `openframe-frontend-core/src/utils/vendor-classification.ts` and defines `VendorClassificationCopy`, `VendorClassificationIconConfig`, the curated copy record, and the four lookup and sorting helpers described above.
