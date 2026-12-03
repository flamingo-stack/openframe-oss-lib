# Logql Safety

The Logql Safety module provides the small, centralized escaping layer used when Java code constructs Grafana Loki LogQL from untrusted values. It is implemented by the `LogQl` utility class in the `openframe-data-loki` library.

The module has two deliberately separate responsibilities:

- `quote` creates a double-quoted LogQL string literal and applies Go-style string escaping.
- `regexLiteral` creates an RE2 pattern that matches the supplied value literally.

Keeping these operations explicit prevents user-controlled text from changing a LogQL stream selector or regular-expression expression. The implementation is stateless, has no external dependencies, and exposes only static methods.

## Module Location

| Item | Value |
|---|---|
| Package | `com.openframe.data.loki.client` |
| Class | `LogQl` |
| Source file | `openframe-data-loki/src/main/java/com/openframe/data/loki/client/LogQl.java` |
| Published library | `com.openframe.oss:openframe-data-loki` |
| Published version in this repository | `7.3.41` |

[View the LogQl source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-loki/src/main/java/com/openframe/data/loki/client/LogQl.java)

## Purpose And Security Boundary

LogQL contains several contexts with different parsing rules. A value inserted into a quoted string is not escaped in the same way as a value inserted into a regular expression. `LogQl` makes that distinction part of the calling API:

- Use `quote` when the value must be represented as one LogQL string literal.
- Use `regexLiteral` when the value is placed in a LogQL regular-expression operator and must be matched as text rather than interpreted as a pattern.
- When a regular-expression result is inserted into a quoted LogQL string, call both methods in this order: `quote(regexLiteral(value))`.

The class documentation identifies the primary threat: an unescaped quote can widen a stream selector and expose logs belonging to other tenants. The utility therefore belongs at the boundary where trusted query structure meets untrusted data.

## Architecture Overview

`LogQl` is a leaf utility in the Loki data-access area. It does not contact Loki, execute queries, manage configuration, or serialize domain objects. Callers assemble the surrounding LogQL and delegate only value encoding to this class.

```mermaid
flowchart LR
    Caller["Loki Query Builder"] -->|"untrusted value"| Safety["LogQl Safety"]
    Safety -->|"quote(value)"| StringLiteral["LogQL String Literal"]
    Safety -->|"regexLiteral(value)"| RegexPattern["Literal RE2 Pattern"]
    StringLiteral --> Query["Complete LogQL Query"]
    RegexPattern --> Query
    Query --> Loki["Loki Client or Data Access Flow"]
```

The module is intentionally narrower than a complete query builder. It does not validate the query grammar or determine whether a label name, operator, or selector is authorized. Those responsibilities remain with the caller and the surrounding Loki integration.

## Public API

### `quote(String value)`

`quote` returns a new string containing `value` between double-quote characters. It processes every UTF-16 character in the input and applies the following escapes:

| Input character or range | Output |
|---|---|
| Double quote | `\\"` |
| Backslash | `\\\\` |
| Line feed | `\\n` |
| Carriage return | `\\r` |
| Horizontal tab | `\\t` |
| Other control characters below U+0020 or DEL U+007F | `\\u` followed by four lowercase hexadecimal digits |
| All other characters | Preserved |

The method does not interpret or normalize the value. It preserves ordinary Unicode characters and only changes characters that have string-literal or control-character significance.

Example:

```java
String tenant = LogQl.quote(untrustedTenant);
String selector = "{tenant=" + tenant + "}";
```

For an input containing a quote, the quote becomes part of the literal value rather than terminating the literal and introducing new LogQL syntax.

### `regexLiteral(String value)`

`regexLiteral` returns an RE2-compatible pattern that matches the input text literally. It prefixes a backslash to each character in the following metacharacter set:

```text
\\ . + * ? ( ) | [ ] { } ^ $
```

Characters outside that set are copied unchanged. The returned value is a pattern, not a LogQL string literal. If the pattern is used inside a quoted LogQL value, it must be passed through `quote` afterward.

Example:

```java
String messagePattern = LogQl.quote(LogQl.regexLiteral(untrustedText));
String query = "{job=\"agent\"} |=~ " + messagePattern;
```

The exact surrounding operator and query syntax are controlled by the caller. The safety utility only makes the supplied value literal within the regular-expression context.

## Escaping Flow

The two methods address different parser layers. The common safe composition for a regex value embedded in a LogQL string is shown below.

```mermaid
flowchart TD
    Input["Untrusted Input"] --> Context{{"Which Query Context?"}}
    Context -->|"String literal"| Quote["quote(value)"]
    Context -->|"Regex pattern"| Regex["regexLiteral(value)"]
    Regex --> Embedded["Pattern Embedded In LogQL String"]
    Embedded --> QuoteRegex["quote(regexLiteral(value))"]
    Quote --> Selector["Safe LogQL Fragment"]
    QuoteRegex --> Selector
```

The order matters. `regexLiteral` protects regex metacharacters, while `quote` protects the LogQL string boundary. Reversing the order would quote the original value first and then potentially add regex escapes to the quote and backslash characters, producing a different pattern than intended.

## Component Interaction

The class is `final`, has a private constructor, and exposes no instance state. This makes it a pure utility boundary that can be used by any Loki query-building code without lifecycle management or dependency injection.

```mermaid
sequenceDiagram
    participant Builder as Loki Query Builder
    participant LogQl as LogQl
    participant Query as LogQL Query
    Builder->>LogQl: quote(labelValue)
    LogQl-->>Builder: quoted string literal
    Builder->>LogQl: regexLiteral(searchText)
    LogQl-->>Builder: escaped RE2 pattern
    Builder->>LogQl: quote(escaped pattern)
    LogQl-->>Builder: quoted pattern literal
    Builder->>Query: assemble trusted syntax and safe values
```

There is no runtime call from `LogQl` to Loki or to configuration components. The dependency direction is one-way: query-building code depends on this utility, while the utility depends only on the Java standard library.

## Processing Details

### String Literal Processing

The `quote` method allocates a `StringBuilder` with room for the original length plus the two surrounding quotes. It then scans `value.toCharArray()` once. Escaped characters append their escape sequence; all other characters append directly. The method appends the closing quote before returning.

This is a linear operation with time complexity O(n), where n is the number of UTF-16 code units in the input. Its output may be longer than the input because quotes, backslashes, and control characters expand to multiple characters.

### Regular Expression Processing

The `regexLiteral` method allocates a `StringBuilder` with capacity proportional to twice the input length, then scans the input once. It checks each character with `REGEX_METACHARACTERS.indexOf(c)`. A matching character receives one backslash before the original character; all other characters are copied unchanged.

This is also O(n) time. The output is at most twice the input length for the metacharacters handled by the method.

### Character Semantics

Both methods iterate over Java `char` values rather than Unicode code points. Consequently, supplementary characters represented by surrogate pairs are copied one `char` at a time, but neither method treats surrogate values as metacharacters or control characters. The original pair is therefore preserved in the returned Java string.

## Security Properties

The module provides the following guarantees when used in the correct parser context:

1. A value passed to `quote` cannot close its generated double-quoted literal using an unescaped double quote.
2. Backslashes in a value cannot introduce a different escape sequence because they are escaped first as data.
3. Newline, carriage-return, tab, and other selected control characters are represented as escape sequences rather than raw control characters.
4. Regex metacharacters passed to `regexLiteral` are treated as literal characters by the RE2 pattern engine.
5. The utility keeps string-literal escaping and regex escaping separate, making incorrect context mixing visible in code review.

The utility does not guarantee authorization, tenant correctness, or query safety for trusted syntax supplied by the caller. A caller can still construct an unsafe query by concatenating untrusted text outside these methods, using an untrusted label name, or placing an escaped value into a context with different syntax rules.

## Data And Control Flow

```mermaid
flowchart TD
    Start["Receive Untrusted Value"] --> Select["Select Target LogQL Context"]
    Select --> StringPath["String Context"]
    Select --> RegexPath["Regex Context"]
    StringPath --> StringEscape["Escape Quotes, Backslashes, and Controls"]
    StringEscape --> Wrap["Add Opening and Closing Quotes"]
    RegexPath --> RegexEscape["Prefix Regex Metacharacters"]
    RegexEscape --> RegexString{{"Placed Inside A LogQL String?"}}
    RegexString -->|"Yes"| WrapPattern["Apply quote to Pattern"]
    RegexString -->|"No"| RawPattern["Use Pattern In Regex Context"]
    Wrap --> QueryFragment["Safe Query Fragment"]
    WrapPattern --> QueryFragment
    RawPattern --> QueryFragment
    QueryFragment --> Assemble["Assemble Query With Trusted Syntax"]
```

The decision point is the responsibility of the caller because only the caller knows how the value will be consumed. `LogQl` supplies the encoding operation but does not infer the target context.

## Usage Guidance

### Recommended Usage

```java
String stream = "{tenant=" + LogQl.quote(tenantId) + "}";
String filter = " |~ " + LogQl.quote(LogQl.regexLiteral(searchText));
String query = stream + filter;
```

Use the smallest method that matches the destination context. If a value is a label value or ordinary string argument, use `quote`. If it is a regex pattern that must match literally, use `regexLiteral`; if that pattern itself is transported as a LogQL string literal, compose both methods.

### Unsafe Usage Patterns

```java
String unsafeSelector = "{tenant=\"" + tenantId + "\"}";
String unsafeRegex = " |~ \"" + searchText + "\"";
```

These examples allow input to affect LogQL delimiters or regex operators. They bypass the module's security boundary and can change query meaning.

Do not apply `regexLiteral` to a value when the caller intentionally accepts a user-authored regular expression. That would change the feature from regex search to literal search. Conversely, do not accept a user-authored pattern when the product requirement is exact text matching.

## Error And Edge-Case Behavior

- `null` is not supported. Both methods dereference `value` immediately through `value.length()` or `value.toCharArray()`, so callers must validate or default null values before invoking them.
- An empty string is supported. `quote(\"\")` returns a pair of double quotes, and `regexLiteral(\"\")` returns an empty pattern.
- A value consisting only of regex metacharacters is escaped character by character.
- Ordinary spaces and Unicode characters are preserved by both methods.
- Control characters are escaped by `quote`; `regexLiteral` does not perform string-literal escaping because it returns a regex pattern rather than a quoted LogQL literal.

## Testing Considerations

Tests for this module should verify both output contracts independently and should include:

- Empty input and ordinary alphanumeric input.
- Quotes and backslashes for `quote`.
- Newline, carriage return, tab, DEL, and other low control characters for `quote`.
- Every character in the regex metacharacter set for `regexLiteral`.
- Values containing both regex metacharacters and quote or backslash characters.
- Composition using `quote(regexLiteral(value))`.
- Null handling at the caller boundary, confirming that callers do not pass null unexpectedly.
- Query-level behavior showing that values containing selector delimiters remain one value and cannot add another selector expression.

A useful test strategy is to compare the generated output with the expected escaped representation and, separately, to execute representative queries against a controlled Loki test environment. String-level tests confirm encoding; query-level tests confirm that the target parser interprets the encoding as intended.

## Operational Impact

`LogQl` performs local string transformation only. It has no network, filesystem, clock, configuration, logging, or persistence behavior. Its operational impact is therefore limited to CPU and allocation proportional to the input length. The main operational risk is misuse by a caller that concatenates untrusted data outside the utility or applies the wrong escaping method for the destination context.

## Maintenance Notes

Changes to the metacharacter set or escape rules are compatibility-sensitive. They can alter generated queries and may affect tenant isolation, search semantics, or interoperability with Loki and RE2. Any change should be reviewed against the target LogQL and RE2 grammar and accompanied by focused unit tests for both individual methods and composed query fragments.

The class should remain a narrow utility. Query construction, Loki connection management, configuration, and domain-specific log-event handling belong in their respective components rather than in the Logql Safety module.
