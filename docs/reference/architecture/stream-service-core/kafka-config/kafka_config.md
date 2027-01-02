# Kafka Config

The Kafka Config module is a small Spring configuration component in the Stream Service Core. It contributes a single conversion bean that translates Kafka header bytes into the platform's `MessageType` enum. The converter gives message listeners a typed representation of message-type headers while safely handling unknown values.

Source: [KafkaConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/KafkaConfig.java)

## Purpose

Kafka Config provides the header conversion boundary used by Kafka consumers in the Stream Service Core:

- Registers `KafkaConfig` as a Spring configuration class.
- Exposes `messageTypeConverter()` as a Spring bean.
- Decodes header bytes as UTF-8.
- Normalizes the decoded value to uppercase before resolving `MessageType`.
- Logs a warning and returns `null` when the header does not identify a known message type.

The class does not create Kafka producers or consumers, configure listener factories, or define topic properties. Those concerns are represented by imported Kafka and Spring types but are not implemented by this configuration class.

## Module Location And Scope

Kafka Config is a child of Stream Service Core and is grouped with the stream service's event-processing configuration. Its direct implementation consists of one configuration class and one bean-producing method.

```mermaid
flowchart TD
    StreamServiceCore["Stream Service Core"] --> KafkaConfig["Kafka Config"]
    KafkaConfig --> MessageTypeConverter["Message Type Converter"]
    MessageTypeConverter --> StreamListeners["Kafka Message Listeners"]
```

The surrounding Stream Service Core contains event deserializers, message handlers, event mapping, enrichment, and Kafka listener functionality. Kafka Config supports that runtime path by converting one piece of Kafka metadata; it does not own downstream event handling.

## Architecture Overview

`KafkaConfig` is discovered by Spring because it is annotated with `@Configuration`. Spring invokes the bean method during application-context creation and makes the resulting `Converter<byte[], MessageType>` available for injection or framework integration.

```mermaid
flowchart LR
    SpringContext["Spring Application Context"] --> KafkaConfig["KafkaConfig"]
    KafkaConfig --> ConverterBean["Converter<byte[], MessageType>"]
    ConverterBean --> KafkaHeader["Kafka Header Bytes"]
    ConverterBean --> MessageType["MessageType Enum"]
    ConverterBean --> WarningLog["Warning Log For Unknown Values"]
```

### Main Components

| Component | Responsibility |
| --- | --- |
| `KafkaConfig` | Declares the Spring configuration and conversion bean. |
| `messageTypeConverter()` | Creates the byte-array-to-`MessageType` converter. |
| Anonymous `Converter<byte[], MessageType>` | Performs decoding, normalization, enum lookup, and invalid-value handling. |
| `MessageType` | Defines the accepted message-type names. |
| SLF4J logger | Records unknown header values without interrupting conversion. |

## Conversion Flow

The conversion algorithm is intentionally linear:

1. Receive a `byte[]` source value.
2. Decode it with `StandardCharsets.UTF_8`.
3. Convert the resulting string to uppercase.
4. Resolve the value with `MessageType.valueOf(...)`.
5. Return the enum when resolution succeeds.
6. If enum resolution throws `IllegalArgumentException`, log the original string and return `null`.

```mermaid
flowchart TD
    Header["Kafka Header Byte Array"] --> Decode["Decode As UTF-8"]
    Decode --> Normalize["Normalize To Uppercase"]
    Normalize --> Resolve["Resolve MessageType"]
    Resolve --> Known{{"Known Message Type?"}}
    Known -->|"Yes"| ReturnEnum["Return MessageType"]
    Known -->|"No"| LogWarning["Log Unknown Header Value"]
    LogWarning --> ReturnNull["Return null"]
```

## Component Interaction

The converter is a boundary object between Kafka's byte-oriented metadata and application code that expects the domain enum. The Kafka framework or an application component supplies the raw header value; the converter owns only interpretation of that value.

```mermaid
sequenceDiagram
    participant Kafka as Kafka Consumer
    participant Spring as Spring Conversion Infrastructure
    participant Converter as Message Type Converter
    participant Enum as MessageType
    Kafka->>Spring: Supply header bytes
    Spring->>Converter: Call convert(source)
    Converter->>Converter: Decode bytes as UTF-8
    Converter->>Enum: Resolve normalized name
    alt Value is recognized
        Enum-->>Converter: Return enum constant
        Converter-->>Spring: Return MessageType
        Spring-->>Kafka: Continue with typed metadata
    else Value is unknown
        Enum-->>Converter: Throw IllegalArgumentException
        Converter-->>Converter: Log warning
        Converter-->>Spring: Return null
        Spring-->>Kafka: Continue with absent typed metadata
    end
```

## API And Bean Contract

### `messageTypeConverter()`

- **Visibility:** `public`
- **Bean annotation:** `@Bean`
- **Return type:** `Converter<byte[], MessageType>`
- **Input:** UTF-8 encoded bytes representing a message-type name
- **Successful result:** Matching `MessageType` enum constant
- **Unknown-value result:** `null`
- **Invalid-value logging:** Warning containing the original decoded header value

The method returns an anonymous converter rather than a separately named class. This keeps the conversion policy local to the configuration boundary and avoids introducing another public component.

## Input Semantics

The implementation uses `MessageType.valueOf(stringValue.toUpperCase())`. Consequently:

- Lowercase or mixed-case names can resolve when their uppercase form matches an enum constant.
- Leading or trailing whitespace is not removed. A value such as `" event "` is therefore treated as unknown unless the enum itself contains that exact normalized form.
- Empty input is treated as unknown.
- Invalid UTF-8 bytes are decoded using Java's standard UTF-8 replacement behavior before enum lookup; the converter does not perform explicit byte validation.
- A `null` source is not explicitly handled by the method. Callers should provide a non-null header byte array.

These behaviors follow directly from the implementation and should be preserved or deliberately revised if the header contract changes.

## Error Handling And Observability

Unknown message-type values are non-fatal. The converter catches `IllegalArgumentException`, writes a warning through the Lombok-generated SLF4J logger, and returns `null`.

This behavior has two operational effects:

1. A malformed or newly introduced header value does not fail conversion by propagating the enum lookup exception.
2. The warning provides the original decoded value for diagnosis.

The implementation does not retry, throw a custom exception, emit a metric, or replace an unknown value with a default enum constant. Consumers should therefore define how a `null` converted value is handled downstream.

## Dependency Relationships

The class has the following direct code-level dependencies:

```mermaid
flowchart LR
    KafkaConfig["KafkaConfig"] --> SpringConfiguration["Spring Configuration Annotations"]
    KafkaConfig --> Converter["Spring Converter<byte[], MessageType>"]
    KafkaConfig --> MessageType["MessageType"]
    KafkaConfig --> Logger["SLF4J Logger Via Lombok"]
    KafkaConfig --> Utf8["Java UTF-8 Charset"]
```

The source also imports Kafka producer, consumer, listener-factory, SSL, and provider types. Those imports are not used by the shown implementation, so they do not create runtime behavior in this class. In particular, Kafka Config should not be documented as owning producer creation, consumer-factory construction, SSL-bundle setup, or listener-container configuration.

## Runtime Lifecycle

```mermaid
stateDiagram-v2
    [*] --> ConfigurationDiscovery
    ConfigurationDiscovery --> BeanCreation: Spring finds KafkaConfig
    BeanCreation --> Ready: messageTypeConverter bean registered
    Ready --> ConversionRequested: Kafka metadata requires conversion
    ConversionRequested --> TypedValue: Known enum name
    ConversionRequested --> UnknownValue: Unknown enum name
    UnknownValue --> Ready: Warning logged and null returned
    TypedValue --> Ready: MessageType returned
```

The converter object is created during application-context initialization and reused whenever the surrounding conversion mechanism invokes it. The class itself does not maintain mutable state, caches, or connection resources.

## Testing Considerations

Tests for Kafka Config should focus on the observable converter contract:

- A correctly encoded, uppercase enum name returns the expected `MessageType`.
- A lowercase or mixed-case name resolves when its uppercase form is a valid enum constant.
- An unknown name returns `null`.
- An unknown name produces a warning without throwing an exception.
- Empty input returns `null`.
- Values with surrounding whitespace remain unknown unless whitespace handling is intentionally added.
- The Spring context exposes the converter as a bean.

A test should use actual `MessageType` constants rather than assuming names that are not visible in this module's source. This keeps the test aligned with the enum definition supplied by the data model.

## Maintenance Guidance

When changing this module:

- Preserve UTF-8 decoding unless the Kafka header contract changes.
- Decide explicitly whether trimming, locale-independent uppercasing, or null-input handling is required; each would change current behavior.
- Keep unknown values observable through logs or add a deliberate alternative such as metrics or a domain exception.
- Check downstream listener and event-deserializer behavior before changing the `null` fallback.
- Avoid adding Kafka infrastructure configuration here unless the class becomes the intentional owner of that infrastructure.

Kafka Config is deliberately narrow: its reliable responsibility is translating Kafka header bytes into an optional `MessageType` value at the Spring integration boundary.
