# Kafka Config

Kafka Config registers the Spring converter that translates Kafka header bytes into the domain `MessageType` enum.

Source: [KafkaConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/KafkaConfig.java)

## Conversion Contract

`messageTypeConverter()` returns a `Converter<byte[], MessageType>`. It decodes bytes as UTF-8, uppercases the decoded value, and calls `MessageType.valueOf`. A recognized value returns its enum constant. An unknown value logs a warning and returns `null` instead of propagating `IllegalArgumentException`.

```mermaid
flowchart TD
    Header["Kafka Header Bytes"] --> Decode["Decode As UTF-8"]
    Decode --> Normalize["Convert To Uppercase"]
    Normalize --> Resolve["Resolve MessageType"]
    Resolve --> Known{{"Known Value?"}}
    Known -->|"Yes"| Result["Return MessageType"]
    Known -->|"No"| Warn["Log Warning"]
    Warn --> Missing["Return null"]
```

## Input Semantics

- Case differences are normalized through `toUpperCase()`.
- Whitespace is not trimmed, so surrounding whitespace can make an otherwise valid name unknown.
- Empty input is unknown.
- The method does not explicitly handle a `null` source; callers should provide a non-null byte array.
- The converter does not define a default enum value, retry behavior, metric, or exception policy beyond its warning and `null` result.

Kafka Config only owns header interpretation. It does not configure listener factories, producers, consumers, SSL, topics, or event routing.
