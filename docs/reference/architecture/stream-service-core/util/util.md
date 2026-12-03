# Util

The Util module provides a small, focused utility boundary for the Stream Service Core. Its current implementation contains `TimestampParser`, a defensive parser for timestamps emitted by integrated tools through Debezium change-data-capture (CDC). The parser converts ISO 8601 text into epoch milliseconds while allowing malformed input to be represented as an empty result instead of interrupting event processing.

## Module Scope

The module is located in the `com.openframe.stream.util` package and currently contains one public utility class:

| Component | Responsibility |
| --- | --- |
| `TimestampParser` | Parse Debezium-normalized ISO 8601 timestamps into epoch milliseconds. |

The class is stateless, cannot be instantiated, and exposes one static operation: `parseIso8601(String timestamp)`.

## Architecture Overview

Util sits at the boundary between external event data and stream-processing logic. Upstream deserializers and handlers can pass timestamp text to the parser, while downstream enrichment, mapping, or persistence logic can consume the normalized epoch-millisecond value.

```mermaid
flowchart LR
    ExternalData["Integrated Tool Timestamp"] --> Debezium["Debezium CDC"]
    Debezium --> EventPipeline["Stream Event Pipeline"]
    EventPipeline --> TimestampParser["TimestampParser"]
    TimestampParser --> ParsedTime["Optional Epoch Milliseconds"]
    TimestampParser --> InvalidTime["Empty Optional and Warning"]
    ParsedTime --> Downstream["Event Enrichment or Handling"]
    InvalidTime --> Downstream
```

The utility deliberately does not own event routing, retry behavior, persistence, or timestamp correction. Those concerns remain with the stream-processing components that call it.

## Component Design

### TimestampParser

`TimestampParser` is declared as a `final` class with a private Lombok-generated constructor. This establishes utility-class semantics:

- Callers use the static `parseIso8601` method.
- No instance state is retained between calls.
- No dependency injection or lifecycle management is required.
- The class cannot be subclassed.

The parser delegates ISO 8601 interpretation to `java.time.Instant.parse`, which provides the canonical Java representation for an absolute instant. A successful parse is converted with `Instant.toEpochMilli()`.

```mermaid
classDiagram
    class TimestampParser {
        <<utility>>
        +parseIso8601(String timestamp) Optional~Long~
        -TimestampParser()
    }

    class Instant {
        +parse(String timestamp) Instant
        +toEpochMilli() long
    }

    TimestampParser ..> Instant : parses and normalizes
```

## Timestamp Parsing Flow

The method follows a single success-or-failure flow:

1. Receive a timestamp string.
2. Ask `Instant.parse` to interpret it as ISO 8601 text.
3. On success, convert the instant to epoch milliseconds and return `Optional.of(...)`.
4. If Java raises `DateTimeParseException`, log a warning containing the input and return `Optional.empty()`.

```mermaid
flowchart TD
    Start["Receive Timestamp String"] --> Parse["Call Instant.parse"]
    Parse --> Valid{{"Valid ISO 8601 Timestamp?"}}
    Valid -->|"Yes"| Convert["Convert to Epoch Milliseconds"]
    Convert --> Present["Return Optional.of(Long)"]
    Valid -->|"No"| Warn["Log Warning with Timestamp"]
    Warn --> Empty["Return Optional.empty()"]
```

## API Contract

### `parseIso8601`

```java
public static Optional<Long> parseIso8601(String timestamp)
```

| Aspect | Behavior |
| --- | --- |
| Input | A string expected to contain an ISO 8601 timestamp accepted by `Instant.parse`. |
| Successful result | `Optional<Long>` containing epoch milliseconds from the parsed instant. |
| Invalid timestamp result | `Optional.empty()`. |
| Failure handling | Catches `DateTimeParseException` and emits a warning through SLF4J. |
| Side effects | Logging only; the method does not mutate application state. |
| Thread safety | Stateless and safe for concurrent calls, subject to the behavior of the underlying Java time API and logger. |

A present value means the input was successfully interpreted as an instant. An empty value means the timestamp could not be parsed and should be handled according to the caller's event-processing policy.

## Data Flow Through the Stream Pipeline

The parser is intended to normalize timestamp text at the point where event data becomes application data. It does not deserialize the full event and does not decide whether an event should be discarded.

```mermaid
sequenceDiagram
    participant Source as Integrated Tool
    participant Cdc as Debezium CDC
    participant Pipeline as Stream Pipeline
    participant Parser as TimestampParser
    participant Handler as Event Handler

    Source->>Cdc: Emit database change with timestamp
    Cdc->>Pipeline: Deliver ISO 8601 timestamp text
    Pipeline->>Parser: Call parseIso8601(timestamp)
    alt Timestamp is valid
        Parser-->>Pipeline: Optional containing epoch milliseconds
        Pipeline->>Handler: Continue normalized event processing
    else Timestamp is invalid
        Parser-->>Pipeline: Empty Optional
        Parser->>Parser: Log warning
        Pipeline->>Handler: Apply caller-specific missing-time policy
    end
```

## Error Handling And Observability

The parser treats an invalid timestamp as recoverable input failure. Instead of propagating `DateTimeParseException`, it records a warning and returns an empty optional. This keeps the utility independent from the caller's policy for incomplete or malformed event data.

The warning includes the original timestamp and the exception, which supports diagnosis of upstream formatting issues. Consumers should still decide whether an empty result means to:

- omit an optional timestamp,
- route the event to a validation or dead-letter path,
- use a separately defined fallback, or
- reject the event at a higher processing layer.

The utility itself does not provide a fallback time. In particular, it does not substitute the current time, because doing so could conceal data-quality problems and alter event semantics.

## Dependencies And Boundaries

The implementation relies on three categories of dependencies:

| Dependency | Use |
| --- | --- |
| Java `Instant` | ISO 8601 parsing and epoch-millisecond conversion. |
| Java `Optional` | Explicit representation of a missing parse result. |
| Lombok and SLF4J | Private constructor generation, logging support, and warning emission. |

The module has no persistence, network, Kafka, NATS, or Debezium runtime integration of its own. Debezium supplies the normalized timestamp format described by the class documentation; the parser only consumes the resulting string.

## Operational Considerations

### Input Format

The accepted format is determined by `Instant.parse`, not by a custom formatter. Callers should provide an ISO 8601 representation of an absolute instant, including the required offset or UTC designator expected by Java's instant parser.

### Missing And Invalid Values

Callers must handle `Optional.empty()` explicitly. Treating an empty result as epoch zero or silently replacing it with the current time would change the meaning of the source event.

### Logging

Invalid values produce warning-level logs. If malformed data can occur at high volume, operators should monitor the warning rate and investigate the producing integration rather than using the parser as a data-repair mechanism.

### Concurrency

`TimestampParser` stores no mutable state. Multiple stream records can invoke the static method concurrently without coordinating through the utility.

## Testing Guidance

Tests for the Util module should verify the observable contract rather than implementation details. The most important cases are:

- a valid UTC ISO 8601 timestamp returns the expected epoch milliseconds;
- a valid timestamp with an explicit offset is normalized to the same instant;
- malformed text returns an empty optional;
- an invalid value does not escape as `DateTimeParseException`;
- invalid input emits a warning through the configured logging backend;
- repeated and concurrent calls do not share state.

Boundary cases should include empty input and timestamp text that is date-like but does not identify a parseable instant. The expected result for those cases is an empty optional unless the underlying `Instant.parse` accepts the value.

## Source Reference

The implementation is available in [`TimestampParser.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/util/TimestampParser.java).
