# Agent Version

The Agent Version module is a small, stateless Java utility in `openframe-data-mongo-sync`. It determines whether the version reported by an OpenFrame client meets a configured minimum version. The comparison is designed for dotted numeric versions, such as `1.4.2`, and ignores any suffix beginning at the first non-digit character within a version segment.

The module contains one public type, `com.openframe.data.service.machine.AgentVersion`. Its private constructor prevents instantiation because all behavior is exposed through the static `isAtLeast` method.

## Purpose and Scope

Agent Version provides a defensive minimum-version check for client or agent compatibility decisions:

- It rejects a missing or blank actual version.
- It accepts any actual version when the minimum version is missing or blank.
- It compares dotted segments numerically rather than lexically.
- It treats omitted trailing segments as zero.
- It ignores suffix text after the numeric portion of each segment.
- It converts malformed or non-numeric segments to zero instead of throwing an exception.

The module does not parse a formal semantic-version specification. It has no dependency on persistence, network clients, Spring beans, or mutable state. Its only framework-level dependency is Spring's `StringUtils.hasText` for blank-value detection.

## Architecture Overview

Agent Version sits at the utility layer of the data and service code. A caller supplies an agent-reported version and a configured minimum. The utility validates the two boundary conditions, tokenizes both values, normalizes each segment, and performs a numeric comparison.

```mermaid
flowchart LR
    Caller["Compatibility Caller"] --> Check["AgentVersion.isAtLeast"]
    Check --> ActualCheck["Validate Actual Version"]
    Check --> MinimumCheck["Validate Minimum Version"]
    ActualCheck --> Compare["Compare Dotted Segments"]
    MinimumCheck --> Compare
    Compare --> Normalize["Normalize Each Segment"]
    Normalize --> Result["Boolean Compatibility Result"]
```

## Public API

### `isAtLeast`

```java
public static boolean isAtLeast(String actual, String min)
```

The method returns `true` when `actual` is at least `min` according to the module's dotted numeric comparison rules.

| Input condition | Result |
| --- | --- |
| `actual` is null, empty, or whitespace-only | `false` |
| `actual` contains text and `min` is null, empty, or whitespace-only | `true` |
| Both values contain text and `actual` is greater than `min` | `true` |
| Both values contain text and `actual` equals `min` | `true` |
| Both values contain text and `actual` is less than `min` | `false` |

The method is static and side-effect free. It does not modify either input and does not retain results between calls.

## Comparison Algorithm

The comparison is implemented in three stages.

### Boundary Checks

`isAtLeast` first calls `hasText(actual)`. A missing actual version cannot satisfy a compatibility requirement, so the method immediately returns `false`.

It then calls `hasText(min)`. A missing minimum imposes no lower bound, so a non-blank actual version returns `true`.

### Segment Comparison

When both inputs contain text, `compare` splits each string on a literal dot. It compares positions from left to right until it finds different numeric values. The first difference determines the result.

The number of comparison positions is the length of the longer array. Therefore, absent positions are compared as zero:

- `1.2` is equivalent to `1.2.0`.
- `1.2` is less than `1.2.1`.
- `2` is greater than `1.9.9` because the first segment differs.

### Segment Normalization

The `part` helper converts one segment to an integer:

1. A missing position returns `0`.
2. The segment is truncated at the first non-digit character.
3. The remaining prefix is parsed as an integer.
4. If parsing fails, the segment returns `0`.

For example, `3-beta` contributes `3`, while a segment that does not begin with digits contributes `0`. This behavior is intentionally tolerant, but it also means the utility should not be treated as a validator for version format.

```mermaid
flowchart TD
    Start["Start isAtLeast"] --> Actual["Does actual contain text?"]
    Actual -->|"No"| FalseResult["Return false"]
    Actual -->|"Yes"| Minimum["Does min contain text?"]
    Minimum -->|"No"| TrueResult["Return true"]
    Minimum -->|"Yes"| Split["Split both values on dots"]
    Split --> Positions["Visit every position in the longer value"]
    Positions --> NormalizeParts["Normalize segments to integers"]
    NormalizeParts --> Different["Do normalized values differ?"]
    Different -->|"Yes"| Ordered["Return numeric ordering"]
    Different -->|"No"| More["Are positions remaining?"]
    More -->|"Yes"| Positions
    More -->|"No"| Equal["Return equal, so actual meets minimum"]
```

## Component Interaction

The class has one public operation and two private helpers. The public operation owns the compatibility contract, while the helpers own comparison and segment conversion.

```mermaid
sequenceDiagram
    participant Caller as Caller
    participant Version as AgentVersion
    participant Compare as compare
    participant Part as part
    Caller->>Version: isAtLeast(actual, min)
    Version->>Version: Check actual with hasText
    Version->>Version: Check min with hasText
    Version->>Compare: compare(actual, min)
    Compare->>Compare: Split values into dotted segments
    loop Each segment position
        Compare->>Part: Normalize actual segment
        Part-->>Compare: Numeric value or zero
        Compare->>Part: Normalize minimum segment
        Part-->>Compare: Numeric value or zero
    end
    Compare-->>Version: Numeric ordering
    Version-->>Caller: Boolean result
```

## Data Flow

The method treats both inputs as immutable text values. No data is stored outside the current call, and the final result is derived entirely from the normalized segment values.

```mermaid
flowchart LR
    ActualInput["Actual Version Text"] --> ActualParts["Actual Segments"]
    MinimumInput["Minimum Version Text"] --> MinimumParts["Minimum Segments"]
    ActualParts --> ActualNumbers["Actual Numeric Parts"]
    MinimumParts --> MinimumNumbers["Minimum Numeric Parts"]
    ActualNumbers --> Pairwise["Pairwise Numeric Comparison"]
    MinimumNumbers --> Pairwise
    Pairwise --> Decision["Greater Than or Equal"]
```

## Examples

The following examples illustrate the behavior of `isAtLeast`:

| Actual | Minimum | Result | Reason |
| --- | --- | --- | --- |
| `2.4.1` | `2.4.0` | `true` | The third segment is greater. |
| `2.4` | `2.4.0` | `true` | The missing third segment is treated as zero. |
| `2.4.0` | `2.4.1` | `false` | The third segment is lower. |
| `3.0-beta` | `3.0` | `true` | The suffix after `0` is ignored. |
| `1.10` | `1.9` | `true` | Segments are compared numerically, not lexically. |
| `1.2` | blank | `true` | A blank minimum imposes no requirement. |
| blank | `1.0` | `false` | A blank actual version cannot satisfy the requirement. |
| `release` | `1.0` | `false` | The first malformed segment normalizes to zero. |

A concise usage example is:

```java
boolean supported = AgentVersion.isAtLeast(reportedAgentVersion, requiredAgentVersion);
```

## Edge Cases and Compatibility Considerations

### Blank Values

Blankness is determined by Spring's `StringUtils.hasText`, so null, empty, and whitespace-only strings are treated as missing. The asymmetry is intentional: a missing actual version fails closed, while a missing minimum version disables the lower-bound check.

### Suffixes

Suffix text is ignored only after a numeric prefix within a segment. For example, `1.2-rc1` is interpreted as `1.2`. A suffix is not compared or preserved.

### Malformed Segments

Malformed segments do not cause an exception. If the numeric prefix cannot be parsed, the segment contributes zero. This makes the method resilient to unexpected agent input, but callers that require strict validation should validate the original string separately.

### Integer Range

Numeric segments are parsed with Java's `Integer.parseInt`. A numeric segment outside the `int` range is treated as zero because parsing raises `NumberFormatException`. The utility therefore provides a bounded integer comparison rather than arbitrary-precision version ordering.

### Ordering Semantics

The comparison is positional and lexicographic over normalized integers. It is not a complete implementation of Semantic Versioning: build metadata, prerelease precedence, and other semantic-version rules are not modeled.

## Runtime Characteristics

- **State:** Stateless.
- **Thread safety:** Safe for concurrent use because the class has no mutable shared state.
- **Persistence:** None.
- **I/O:** None.
- **Failure behavior:** Invalid segment parsing is converted to zero; the public method returns a boolean rather than propagating parsing errors.
- **Time complexity:** Linear in the number of dotted segments, `O(n)`, where `n` is the longer input's segment count.
- **Space complexity:** `O(n)` for the arrays created by splitting the two input strings.

## Integration Guidance

Use Agent Version when a caller needs a simple minimum-version gate for a client-reported agent version. Pass the raw reported version as `actual` and the configured compatibility floor as `min`.

Callers should keep the following responsibilities outside this module:

- Decide where the reported and required versions come from.
- Decide whether a missing configured minimum should be allowed.
- Validate or reject version formats when strict syntax is required.
- Present compatibility failures to users or operational tooling.
- Define any prerelease or build-metadata policy beyond numeric dotted comparison.

Because the utility is located in the machine-service area of `openframe-data-mongo-sync`, it can be used by machine-related services without coupling version checks to MongoDB repositories or persistence concerns.

## Source Location

The implementation is located at:

`openframe-data-mongo-sync/src/main/java/com/openframe/data/service/machine/AgentVersion.java`

The Agent Version module contains no child modules and no additional public components beyond the `AgentVersion` utility class.
