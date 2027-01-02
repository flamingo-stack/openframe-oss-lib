# Utils Vendor Classification

The Utils Vendor Classification module provides the presentation vocabulary for vendor classifications in the OpenFrame frontend. It enriches server-provided classification values with human-readable copy, grouping, optional OpenFrame-specific display data, and icon metadata.

The module deliberately does not define the valid database vocabulary. The server and database remain authoritative: classifications that are not present in the curated catalog continue to work and are sorted alphabetically. This makes the module forward-compatible with new server values while allowing selected values to receive consistent UI treatment.

Source: [vendor-classification.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/vendor-classification.ts)

## Module Scope

The module contains two exported interfaces, one curated catalog, and four exported helper functions:

| Area | Responsibility |
| --- | --- |
| `VendorClassificationCopy` | Describes the label, tooltip text, group, optional OpenFrame word, and optional icon for a classification. |
| `VendorClassificationIconConfig` | Describes an icon name and its visual tone. |
| `VENDOR_CLASSIFICATION_COPY` | Stores enriched classifications in their intended display order. |
| `vendorClassificationCopy` | Looks up enriched presentation data for a value. |
| `vendorClassificationGroup` | Returns the group for an enriched value. |
| `isOpenFrameClassification` | Identifies classifications rendered with the OpenFrame mark. |
| `compareVendorClassifications` | Sorts enriched values first and unknown values alphabetically afterward. |

## Architectural Role

The module sits between vendor data received from the server and frontend presentation surfaces such as tags, filters, tooltips, cards, and icon renderers. It is a presentation enrichment layer rather than a validation, persistence, or taxonomy-management layer.

```mermaid
flowchart LR
    ServerData["Server Vendor Data"] --> ClassificationValue["Classification Value"]
    ClassificationValue --> Lookup["Classification Enrichment"]
    Lookup --> Copy["Label and Description"]
    Lookup --> Group["License, Lifecycle, or OpenFrame Group"]
    Lookup --> Icon["Icon Configuration"]
    Lookup --> Sort["Filter Ordering"]
    Copy --> Surfaces["Tags, Filters, Tooltips, and Plain Text"]
    Group --> Surfaces
    Icon --> IconResolver["Shared Icon Resolver"]
    IconResolver --> Surfaces
    Sort --> Filter["Classification Filter List"]
```

### Design Boundaries

The implementation establishes several important boundaries:

- The classification type is a string, so the frontend does not constrain the server vocabulary.
- The curated catalog only enriches values that need special presentation.
- A missing catalog entry is not an error and does not prevent display.
- The database owns which values exist; adding a frontend entry does not create a valid database value.
- OpenFrame classifications are recognized by their group, not by a separate hard-coded list.
- Icon names are data consumed by a shared icon resolver; this module does not render icons itself.

## Data Model

### Classification Values

`VendorClassificationValue` is an alias for `string`. It communicates that a classification is an opaque server value and allows values to evolve without requiring a frontend type change for every database update.

`VendorClassificationGroup` is intentionally narrower and contains the presentation groups currently understood by this module:

| Group | Meaning | Presentation Use |
| --- | --- | --- |
| `openframe` | A classification associated with OpenFrame selection, connectivity, or shipped product capabilities. | Draw the OpenFrame mark and the configured `word`. |
| `license` | Describes how the software is licensed. | License tags, filters, and explanatory tooltips. |
| `lifecycle` | Describes the product's maintenance or support state. | Lifecycle tags and filters. |

### Copy Contract

`VendorClassificationCopy` contains the following fields:

- `label`: The user-facing text used on tags, filters, and plain-text surfaces.
- `description`: The explanatory text intended for a tooltip or other supporting UI.
- `group`: The presentation group used by downstream components.
- `word`: An optional single word used only for OpenFrame classifications beside the OpenFrame mark.
- `icon`: Optional icon metadata. The icon configuration contains a resolver-supported `name` and a `tone` of `accent`, `neutral`, or `warning`.

The `word` field is optional at the type level because license and lifecycle classifications do not use it. Current OpenFrame entries provide it.

## Curated Classification Catalog

`VENDOR_CLASSIFICATION_COPY` is a read-only record keyed by the exact server value. Its insertion order is also the primary display order used by `compareVendorClassifications`.

### OpenFrame Classifications

| Server Value | Label | Word | Description Focus | Icon |
| --- | --- | --- | --- | --- |
| `openframe_selected` | OpenFrame Selected | Selected | Vendors selected for excellence, community support, and MSP-specific value. | `openframe-logo`, `accent` |
| `openframe_connect` | OpenFrame Connect | Connect | Services OpenFrame connects to and manages for clients, including Microsoft 365 and Google Workspace. | `openframe-logo`, `accent` |
| `openframe_shipped` | OpenFrame Shipped | Shipped | Tools and OpenFrame products released in the current OpenFrame product, rather than roadmap items. | `openframe-logo`, `accent` |

All three entries belong to the `openframe` group and are therefore eligible for OpenFrame mark rendering.

### License Classifications

| Server Value | Label | Description | Icon |
| --- | --- | --- | --- |
| `open_source` | Open Source | Released under an OSI-approved open-source license. | `code`, `accent` |
| `source_available` | Source-available | Public source code with usage restrictions such as SSPL, BSL, the Elastic License, company-size limits, or restrictions on offering it as a service. | `file-code`, `neutral` |
| `commercial` | Commercial | Proprietary software sold by the vendor. | `dollar`, `neutral` |

### Lifecycle Classifications

| Server Value | Label | Description | Icon |
| --- | --- | --- | --- |
| `end_of_life` | End of life | The vendor discontinued or retired the product, with no new releases. | `alert-triangle`, `warning` |
| `end_of_support` | End of support | The vendor no longer provides support or security fixes, although the product can still be obtained. | `clock`, `warning` |
| `unmaintained` | Unmaintained | No release for years and no official end-of-life notice. | `pause-circle`, `warning` |

## Lookup And Classification Flow

The lookup helpers treat null, undefined, empty, and unknown values as ordinary absence of enrichment. Only an exact own-property match in the catalog returns copy.

```mermaid
flowchart TD
    Input["Classification Input"] --> Present{{"Value Present?"}}
    Present -->|"No"| NoCopy["Return Undefined"]
    Present -->|"Yes"| Known{{"Catalog Entry Exists?"}}
    Known -->|"No"| NoCopy
    Known -->|"Yes"| Enriched["Return Vendor Classification Copy"]
    Enriched --> GroupLookup["Read Group"]
    GroupLookup --> OpenFrame{{"Group Is OpenFrame?"}}
    OpenFrame -->|"Yes"| Marked["Render OpenFrame Mark and Word"]
    OpenFrame -->|"No"| Standard["Render Standard Classification"]
```

### `vendorClassificationCopy`

`vendorClassificationCopy(value)` returns the catalog entry for an enriched value or `undefined` otherwise.

Behavior:

1. A falsy input returns `undefined`.
2. A value that is not an own property of `VENDOR_CLASSIFICATION_COPY` returns `undefined`.
3. An exact catalog key returns its immutable copy object.

The own-property check avoids treating inherited object properties as classification entries.

### `vendorClassificationGroup`

`vendorClassificationGroup(value)` delegates to `vendorClassificationCopy` and returns the matching group. It returns `undefined` for values without enrichment.

This keeps group derivation consistent with copy lookup and avoids maintaining a second group map.

### `isOpenFrameClassification`

`isOpenFrameClassification(value)` returns `true` when the enriched value belongs to the `openframe` group. It returns `false` for unknown, empty, license, and lifecycle values.

Consumers should use this helper when deciding whether to render the OpenFrame mark. They should not infer OpenFrame status by checking whether a value happens to contain a particular string.

## Sorting Behavior

`compareVendorClassifications(a, b)` is intended for sorting filter lists and other classification collections.

The ordering is:

1. `openframe_selected`
2. `openframe_connect`
3. `openframe_shipped`
4. `open_source`
5. `source_available`
6. `commercial`
7. `end_of_life`
8. `end_of_support`
9. `unmaintained`
10. Every other server-provided value in locale-aware alphabetical order

Known and unknown values are handled as follows:

- If both values are known, their catalog insertion positions determine the result.
- If only `a` is known, `a` sorts before `b`.
- If only `b` is known, `b` sorts before `a`.
- If neither value is known, `localeCompare` determines their relative order.

```mermaid
flowchart TD
    Values["Classification Values"] --> KnownSplit{{"Catalog Values?"}}
    KnownSplit -->|"Known"| CatalogOrder["Use Curated Display Order"]
    KnownSplit -->|"Unknown"| UnknownValues["Keep Server Value"]
    UnknownValues --> Alphabetical["Sort Unknown Values Alphabetically"]
    CatalogOrder --> Combined["Known Values First"]
    Alphabetical --> Combined
    Combined --> FilterList["Ordered Filter List"]
```

The comparator does not normalize case, trim whitespace, or translate unknown values. Those behaviors, if required, belong at the data boundary or in a separate utility.

## Integration With Frontend Core

The module is part of the frontend core package published by this repository as `@flamingo-stack/openframe-frontend-core`. It supplies reusable data and helper behavior to frontend components that display vendor classifications.

Typical integration responsibilities are separated as follows:

| Concern | Owned By |
| --- | --- |
| Receive the vendor classification from an API or domain object | Calling feature or data layer |
| Decide whether a value has curated copy | Utils Vendor Classification |
| Display the label and description | Calling UI component |
| Resolve and render the configured icon | Shared icon resolver and calling UI component |
| Decide whether the OpenFrame mark and word are shown | Calling UI component using `isOpenFrameClassification` and `word` |
| Determine which values are valid | Server and database |
| Order a classification filter list | Calling feature using `compareVendorClassifications` |

The module does not fetch data, persist classifications, validate database constraints, or render React components.

## Example Consumer Flow

A classification-aware filter can obtain server values, sort them with the module comparator, and then enrich each value independently. Unknown values remain visible because lookup failure is non-fatal.

```typescript
const orderedValues = values.slice().sort(compareVendorClassifications);

const options = orderedValues.map((value) => {
  const copy = vendorClassificationCopy(value);

  return {
    value,
    label: copy?.label ?? toTitleCase(value),
    description: copy?.description,
    group: copy?.group,
    icon: copy?.icon,
  };
});
```

The fallback `toTitleCase` operation in this example represents consumer behavior; it is not provided by Utils Vendor Classification. A consumer should choose a fallback appropriate to its surface.

## Extension Guidelines

### Adding A Better Presentation For An Existing Server Value

Add a new exact key to `VENDOR_CLASSIFICATION_COPY` with its label, description, group, and any applicable icon metadata. The value must already be accepted and emitted by the server or database.

Adding the entry automatically makes the value:

- Discoverable through `vendorClassificationCopy`.
- Groupable through `vendorClassificationGroup`.
- Eligible for OpenFrame detection when its group is `openframe`.
- Included in the curated sort order at its insertion position.

### Adding A New Classification Value

A frontend catalog entry alone is insufficient. The server-side vocabulary and database constraint must first accept the value. After that, add an enrichment entry if the value needs a curated label, tooltip, group, or icon.

### Choosing A Group

Use `license` for licensing model, `lifecycle` for product maintenance state, and `openframe` only for classifications that should use the OpenFrame mark and a single display word. Do not use `openframe` as a generic product category.

### Choosing Icon Metadata

Use a name supported by the shared icon resolver. The source comments describe accepted forms such as an alias, a design-set kebab name, or a Lucide name. Select tones consistently:

- `accent` for brand or primary emphasis.
- `neutral` for secondary informational presentation.
- `warning` for lifecycle or attention-required states.

## Operational Considerations

### Forward Compatibility

Unknown classifications are expected. They remain usable in filters and other surfaces as long as the consumer provides a fallback label. This prevents a frontend release from being required every time the server introduces a value.

### Display Order Stability

`DISPLAY_ORDER` is derived from `Object.keys(VENDOR_CLASSIFICATION_COPY)`. Consequently, changing object insertion order changes filter ordering. Treat catalog order as intentional UI behavior and review reorderings as user-facing changes.

### Exact Matching

Lookups are exact and case-sensitive. Values such as `Open_Source`, `open-source`, or values with surrounding whitespace do not match `open_source`. If normalization is needed, it should occur before calling this module and should be applied consistently across data and filters.

### Copy And Product Semantics

Descriptions are product-facing copy. Changes can affect tooltips, filter explanations, and accessibility-adjacent descriptive surfaces even when TypeScript signatures remain unchanged. Review wording changes for accuracy and consistency with the server's classification semantics.

## Testing And Maintenance Checklist

When modifying this module, verify the following behavior:

- A known value returns the expected label, description, group, and icon.
- `null`, `undefined`, and an empty string return `undefined` from lookup helpers.
- An unknown value remains distinguishable from a known value and does not throw.
- OpenFrame values return `true` from `isOpenFrameClassification`.
- License and lifecycle values return `false` from `isOpenFrameClassification`.
- Known values sort in their documented display order.
- Unknown values sort after known values and alphabetically among themselves.
- Adding a catalog entry changes ordering only at the intended insertion point.
- Icon names and tones are accepted by the shared icon resolver.
- Descriptions accurately explain the server classification without implying that the frontend defines database validity.

## Summary

Utils Vendor Classification is a small, intentionally permissive presentation utility. It translates selected server classification values into consistent frontend copy and visual metadata, identifies OpenFrame-specific treatments, and provides stable ordering for classification filters. Its most important architectural property is the separation between server-owned vocabulary and frontend-owned presentation: unknown values continue to function, while curated entries improve the experience for values the product explicitly understands.
