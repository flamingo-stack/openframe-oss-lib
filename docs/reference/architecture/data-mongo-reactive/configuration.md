# Configuration

The Configuration module is the reactive MongoDB integration point for the `data-mongo-reactive` library. It provides a Spring-managed configuration class that enables reactive MongoDB repository scanning for the library's repository package.

The module is intentionally small: it does not define connection properties, database clients, repository methods, or business services. Instead, it supplies the framework metadata required for Spring Data to discover and register reactive repositories.

## Module Scope

The Configuration module contains one core component:

- `MongoReactiveConfig` in `com.openframe.data.config`

The source file is `openframe-data-mongo-reactive/src/main/java/com/openframe/data/config/MongoReactiveConfig.java`.

At runtime, the class participates in Spring application-context initialization. Its annotations instruct Spring to:

1. Treat the class as a configuration source.
2. Scan `com.openframe.data.reactive.repository` and its subpackages for reactive MongoDB repositories.
3. Register the discovered repositories as Spring beans.

## Architecture Overview

The Configuration module sits between Spring's application-context bootstrap process and the reactive repository implementations in the `data-mongo-reactive` library.

```mermaid
flowchart TD
    ApplicationContext["Spring Application Context"] --> ConfigurationClass["MongoReactiveConfig"]
    ConfigurationClass --> RepositoryScan["Reactive MongoDB Repository Scan"]
    RepositoryScan --> RepositoryPackage["com.openframe.data.reactive.repository"]
    RepositoryPackage --> RepositoryBeans["Registered Reactive Repository Beans"]
    RepositoryBeans --> ApplicationServices["Application Services"]
```

`MongoReactiveConfig` does not directly call repositories. Its responsibility is declarative: it configures the component scan that makes repository interfaces available for dependency injection.

## Core Component

### Mongo Reactive Config

`MongoReactiveConfig` is a public, empty configuration class annotated with Spring framework metadata:

```java
package com.openframe.data.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.repository.config.EnableReactiveMongoRepositories;

@Configuration
@EnableReactiveMongoRepositories(basePackages = "com.openframe.data.reactive.repository")
public class MongoReactiveConfig {
}
```

#### Configuration Annotation

`@Configuration` identifies `MongoReactiveConfig` as a Spring configuration class. When the class is included in component scanning or imported by an application configuration, Spring processes its annotations during application-context startup.

The class has no methods or fields. The absence of imperative code is intentional: all behavior is supplied through Spring's configuration metadata.

#### Reactive Repository Enablement

`@EnableReactiveMongoRepositories` activates Spring Data MongoDB's reactive repository infrastructure. Its `basePackages` value limits repository discovery to:

```text
com.openframe.data.reactive.repository
```

The package restriction provides a clear ownership boundary. Repository interfaces located below this package can be discovered and registered; repository types outside it are not included by this annotation unless another configuration source enables them.

## Initialization Flow

The following flow describes what happens when an application includes this configuration class.

```mermaid
sequenceDiagram
    participant App as Application
    participant Spring as Spring Context
    participant Config as MongoReactiveConfig
    participant Scanner as Repository Scanner
    participant Factory as Reactive Repository Factory
    participant Beans as Repository Beans

    App->>Spring: Start application context
    Spring->>Config: Process configuration metadata
    Config->>Scanner: Scan configured base package
    Scanner->>Factory: Identify reactive repository interfaces
    Factory->>Beans: Create repository bean definitions
    Beans-->>Spring: Register repository beans
    Spring-->>App: Expose repositories for injection
```

## Repository Discovery Boundary

Repository discovery begins at `com.openframe.data.reactive.repository`. The scan includes repository interfaces in that package and its descendant packages, which supports the package organization represented by the `data-mongo-reactive` module.

The configuration does not enumerate individual repositories. This has two practical effects:

- New reactive repository interfaces placed under the configured package can participate in discovery without changing `MongoReactiveConfig`.
- Moving a repository outside the configured package can prevent discovery unless the scan configuration is updated or another configuration enables the new location.

## Runtime Data Flow

The Configuration module does not transform data or issue MongoDB operations itself. It enables the infrastructure through which application code can perform those operations reactively.

```mermaid
flowchart LR
    Caller["Application Caller"] --> Service["Application Service"]
    Service --> Repository["Reactive Repository Bean"]
    Repository --> ReactiveTemplate["Spring Data Reactive MongoDB Infrastructure"]
    ReactiveTemplate --> MongoDB["MongoDB"]
    MongoDB --> ReactiveTemplate
    ReactiveTemplate --> Repository
    Repository --> Service
    Service --> Caller

    Config["MongoReactiveConfig"] -.-> Repository
    Config -.-> ReactiveTemplate
```

The dashed relationships represent configuration influence rather than request-time invocation. `MongoReactiveConfig` establishes the repository infrastructure before application services use it.

## Configuration Responsibilities

### Responsibilities Provided

The module provides the following framework-level behavior:

- Declares a Spring configuration class.
- Enables reactive MongoDB repository support.
- Defines the base package used for repository scanning.
- Makes discovered repository implementations available as Spring-managed beans.

### Responsibilities Not Provided

The component does not show evidence of handling any of the following concerns:

- MongoDB connection URI or credentials.
- Reactive MongoDB client construction.
- Database name selection.
- Repository query methods.
- Domain mapping definitions.
- Transactions or retry policies.
- Service-level validation or business logic.
- Logging, metrics, or error translation.

Those concerns must be supplied by the consuming application or by other modules in the runtime composition.

## Integration With the Library

The Configuration module is a child module of `data-mongo-reactive`. It complements the reactive repository components in that module by registering them with Spring's application context. It is therefore infrastructure glue rather than a standalone application feature.

A consuming service typically needs to ensure that:

1. The `openframe-data-mongo-reactive` library is on the runtime classpath.
2. `MongoReactiveConfig` is included through component scanning or explicit configuration import.
3. Spring Data MongoDB reactive dependencies are available.
4. MongoDB client and connection settings are configured by the application.
5. Repository interfaces are located under `com.openframe.data.reactive.repository` or are enabled by separate configuration.

The exact application bootstrap mechanism is not defined by this component, so the consuming service remains responsible for including the configuration class in its context.

## Dependency Relationships

The source imports two framework annotations:

| Dependency | Role |
| --- | --- |
| Spring Context `@Configuration` | Marks the class as a Spring configuration source. |
| Spring Data MongoDB `@EnableReactiveMongoRepositories` | Activates reactive repository scanning and registration. |

The annotation-based design keeps the module coupled to Spring's configuration model and Spring Data MongoDB's reactive repository infrastructure. It does not introduce a custom abstraction around repository discovery.

## Operational Considerations

### Startup Behavior

Repository discovery occurs during Spring application-context initialization. A repository package or dependency problem is therefore likely to surface during startup rather than on the first repository call.

### Package Changes

The configured package is a functional contract. When repository interfaces are moved, added, or reorganized, verify that their final package remains below `com.openframe.data.reactive.repository`.

### Reactive Usage

Enabling reactive repositories makes repository operations available through Spring Data's reactive model. Consumers should preserve non-blocking execution and avoid introducing blocking MongoDB access into reactive request or event-processing paths.

### Configuration Composition

`MongoReactiveConfig` is empty by design and can be composed with application-specific configuration. Connection and client configuration should remain in the application's configuration layer unless another library component explicitly owns those settings.

## Maintenance Guidance

When changing this module, preserve the following invariants unless the repository design intentionally changes:

- Keep `MongoReactiveConfig` discoverable as a Spring configuration class.
- Keep reactive repository enablement aligned with the repository package layout.
- Avoid adding business logic to the configuration class.
- Avoid narrowing or widening repository scanning without checking all consumers of `data-mongo-reactive`.
- Verify application startup and repository bean creation after package or dependency changes.

## Summary

The Configuration module is the Spring integration boundary for reactive MongoDB repositories. Its single component, `MongoReactiveConfig`, enables scanning of `com.openframe.data.reactive.repository` and delegates repository implementation, connection management, and data access behavior to Spring Data MongoDB and the consuming application. This focused design keeps repository discovery centralized while leaving runtime database configuration and business behavior outside the module.
