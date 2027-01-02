# Utils Campaign Url

The Utils Campaign Url module provides a small, deterministic utility for attaching analytics campaign parameters to links. It defines the shape of campaign metadata and appends the corresponding `utm_*` query parameters while preserving the link's existing query string and fragment.

The module is part of the `@flamingo-stack/openframe-frontend-core` artifact. Its implementation is contained in `openframe-frontend-core/src/utils/campaign-url.ts` and relies on the local `queryString` helper for filtering and percent-encoding parameter values.

## Purpose and Scope

Utils Campaign Url is intended for frontend links whose destination should carry campaign attribution data. It supports:

- Required `source`, `medium`, and `campaign` tags.
- Optional `content` and `term` tags.
- Absolute and relative URL-like strings.
- URLs that already contain a query string.
- URLs that contain a hash fragment.
- Percent-encoding of parameter names and values.

The module does not parse, validate, normalize, or deduplicate URLs. It treats the input as a string and applies a predictable query-string transformation.

## Public Contract

### Campaign Tags

`CampaignTags` is a public TypeScript interface with the following fields:

| Field | Type | Required | Description |
| --- | --- | --- | --- |
| `source` | `string` | Yes | Identifies the traffic source and becomes `utm_source`. |
| `medium` | `string` | Yes | Identifies the marketing medium and becomes `utm_medium`. |
| `campaign` | `string` | Yes | Identifies the campaign and becomes `utm_campaign`. |
| `content` | `string` | No | Identifies a creative or link variation and becomes `utm_content`. |
| `term` | `string` | No | Identifies a keyword or targeting term and becomes `utm_term`. |

The interface uses the names expected by analytics systems after conversion to the `utm_*` naming convention.

### With Campaign Tags

The module's URL builder has the following behavior:

```typescript
withCampaignTags(url: string, tags: CampaignTags): string
```

It creates the following ordered parameter set:

1. `utm_source`
2. `utm_medium`
3. `utm_campaign`
4. `utm_content`, when `tags.content` is truthy
5. `utm_term`, when `tags.term` is truthy

The resulting string retains the original URL path, adds the campaign query, and restores the original fragment after the query parameters.

## Architecture Overview

Utils Campaign Url has one public data contract and one public transformation. The transformation delegates only query serialization to the local `queryString` helper.

```mermaid
flowchart TD
    Consumer["Frontend Consumer"] --> CampaignFunction["withCampaignTags()"]
    CampaignFunction --> CampaignTags["CampaignTags"]
    CampaignFunction --> QueryHelper["queryString()"]
    QueryHelper --> EncodedQuery["Encoded UTM Query"]
    CampaignFunction --> Result["Tagged URL"]
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `CampaignTags` | Describes the required and optional campaign metadata accepted by the URL builder. |
| `withCampaignTags` | Separates the fragment, chooses the query separator, serializes tags, and assembles the final URL string. |
| `queryString` | Removes `undefined` values, percent-encodes keys and values, and joins pairs with `&`. |

The query helper is an implementation dependency of Utils Campaign Url rather than a separate campaign-specific policy layer.

## Processing Flow

The transformation follows a fixed sequence. It does not depend on browser URL APIs, so it can preserve relative addresses without converting them into absolute URLs.

```mermaid
flowchart TD
    Start["Receive URL and Campaign Tags"] --> BuildParams["Map Tags to UTM Parameter Names"]
    BuildParams --> OmitOptional["Omit Undefined Optional Values"]
    OmitOptional --> Encode["Percent Encode Keys and Values"]
    Encode --> SplitHash["Split URL Before First Hash"]
    SplitHash --> ChooseSeparator{{"Existing Query?"}}
    ChooseSeparator -->|"Yes"| Ampersand["Use Ampersand Separator"]
    ChooseSeparator -->|"No"| QuestionMark["Use Question Mark Separator"]
    Ampersand --> Assemble["Append Query Before Fragment"]
    QuestionMark --> Assemble
    Assemble --> RestoreHash["Restore Fragment When Present"]
    RestoreHash --> Finish["Return Tagged URL"]
```

## URL Assembly Details

### Query Placement

The input is split at the first `#` into a query-bearing portion and a fragment. Campaign parameters are appended to the portion before the fragment, ensuring that the fragment does not become part of the query value.

- If the pre-fragment portion contains `?`, the function uses `&`.
- Otherwise, it uses `?`.
- If a fragment exists, it is restored after the generated query.

For example, the following transformations illustrate the behavior:

```text
/products                    -> /products?utm_source=...&utm_medium=...&utm_campaign=...
/products?ref=nav            -> /products?ref=nav&utm_source=...&utm_medium=...&utm_campaign=...
/products#pricing            -> /products?utm_source=...&utm_medium=...&utm_campaign=...#pricing
/products?ref=nav#pricing   -> /products?ref=nav&utm_source=...&utm_medium=...&utm_campaign=...#pricing
```

The examples use ellipses for generated values; the actual values are percent-encoded by `queryString`.

### Relative Addresses

Because the implementation concatenates strings rather than constructing a `URL` object, a relative address remains relative. This is useful for internal navigation and does not require a browser origin.

The same behavior applies to absolute URLs, protocol-relative URLs, and other URL-like strings, provided the caller supplies a correctly formed input for its use case.

### Existing Campaign Parameters

The function always appends the generated `utm_*` parameters. It does not inspect the existing query for duplicate UTM keys and does not replace previous values. Callers that require replacement or deduplication should normalize the URL before invoking this utility.

## Query Serialization

The local `queryString` helper processes the generated parameter object as follows:

1. Iterates over entries in insertion order.
2. Removes entries whose value is `undefined`.
3. Applies `encodeURIComponent` to each key and value.
4. Joins the resulting `key=value` pairs with `&`.

This means spaces, ampersands, question marks, hash characters, and other reserved characters in tag values are encoded as query data rather than being interpreted as URL structure.

Optional values use the expression `tags.content || undefined` and `tags.term || undefined`. Consequently, empty strings are omitted in the same way as other falsy optional values. The required fields are passed directly and therefore remain present even when their value is an empty string.

## Data Flow Example

Given this input:

```typescript
const tags: CampaignTags = {
  source: 'newsletter',
  medium: 'email',
  campaign: 'spring launch',
  content: 'hero link',
  term: 'managed services',
};

const taggedUrl = withCampaignTags('/pricing?ref=header#plans', tags);
```

The data moves through the module as follows:

```mermaid
flowchart LR
    Input["CampaignTags Object"] --> Mapping["UTM Field Mapping"]
    Mapping --> Serialization["queryString()"]
    Serialization --> Encoded["Percent Encoded Parameters"]
    Url["/pricing?ref=header#plans"] --> FragmentSplit["Path and Fragment Split"]
    FragmentSplit --> Join["Join Existing Query and New Parameters"]
    Encoded --> Join
    Join --> Output["/pricing?ref=header&utm_source=...#plans"]
```

The fragment `#plans` remains at the end of the result, while the existing `ref=header` query parameter remains before the appended campaign parameters.

## Integration Guidance

Use Utils Campaign Url at the point where a link is created or selected, rather than mutating the URL after navigation has begun. A typical integration pattern is:

```typescript
const destination = withCampaignTags('/signup', {
  source: 'product-page',
  medium: 'cta',
  campaign: 'spring-launch',
});
```

When optional metadata is unavailable, omit the field instead of supplying a placeholder. This keeps the resulting query concise and prevents placeholder values from being recorded as attribution data.

For links with an existing query or fragment, pass the complete URL-like string. The function is responsible for placing the generated parameters before the fragment, but it does not validate whether unrelated query syntax is correct.

## Edge Cases and Limitations

- **Empty required values:** `source`, `medium`, and `campaign` are required by the type contract, but TypeScript does not prevent empty strings at runtime. Empty required values serialize as empty query values.
- **Empty optional values:** Empty `content` and `term` values are omitted because the implementation converts falsy values to `undefined`.
- **Duplicate UTM keys:** Existing UTM parameters are not removed or overwritten; new parameters are appended.
- **Fragments:** The first `#` marks the fragment boundary. The fragment text is restored unchanged after that boundary, including any additional `#` characters within it.
- **Existing question marks:** Any `?` before the fragment causes the function to use `&`, even if the input ends with `?` or contains unusual query syntax.
- **URL validation:** The function does not reject malformed or empty URL strings. Validation, normalization, and policy decisions remain the caller's responsibility.
- **Encoding:** Keys and values are encoded, but the surrounding URL structure is not normalized.

## Testing Considerations

Tests for integrations using Utils Campaign Url should cover both the contract and the string-assembly behavior:

- Required tags appear in the documented order.
- Optional tags are present when non-empty and absent when omitted or empty.
- Existing query parameters are preserved.
- Relative URLs remain relative.
- Fragments remain after the generated query.
- Special characters in tag values are percent-encoded.
- Existing UTM parameters are appended rather than silently replaced.
- Empty required values produce explicit empty values if runtime inputs bypass normal type-level expectations.

The code graph currently reports no associated test files for `CampaignTags`; the absence is not proof that no tests exist because the repository graph has partial coverage.

## Distribution and Compatibility

The module is shipped as part of the public `@flamingo-stack/openframe-frontend-core` package. `CampaignTags` is not private, so consumers should treat changes to its field names and requiredness as a public API change. The URL builder's parameter order, omission rules, fragment placement, and encoding behavior are also observable contract details for consumers that compare or cache generated URLs.

The package is published by the OpenFrame OSS Library at the frontend-core artifact version recorded by the repository ecosystem metadata. Downstream frontend consumers use this package through the library's published package channel.

## Summary

Utils Campaign Url is a focused attribution utility: it maps typed campaign metadata to ordered `utm_*` parameters, encodes the values, appends them to an existing URL-like string, and preserves relative paths, existing queries, and fragments. Its deliberately string-based implementation makes the behavior predictable, while leaving URL validation, deduplication, and campaign policy to callers.
