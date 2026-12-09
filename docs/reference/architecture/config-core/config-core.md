# Config Core

Config Core is the Spring-based configuration-server integration for OpenFrame services. It enables Spring Cloud Config Server, exposes approved Logback configuration resources to services over HTTP, and repairs a persisted JGit cache before the embedded web server begins accepting requests.

The module is published as `com.openframe.oss:openframe-config-core` at version `7.3.41`. The OpenFrame OSS Tenant is recorded as a downstream Maven consumer of this library, using version `7.0.11` in the indexed ecosystem data.

## Responsibilities

Config Core has three focused responsibilities:

- **Config server activation:** registers Spring Cloud Config Server through `ConfigServerConfiguration`.
- **Logging configuration delivery:** serves allow-listed XML files below the `logging/` classpath directory through `LoggingConfigController`, rewriting classpath includes into URLs that resolve against the running server.
- **Git cache recovery:** repairs stale lock files and dirty working trees in the configured Spring Cloud Config Git cache through `ConfigGitCacheRepair`. If repair fails, it removes the cache so Spring Cloud Config can clone it again on a later request.

## Architecture Overview

Config Core is a small infrastructure module. Spring Boot discovers its configuration classes, while the controller is invoked by remote services that need a logging configuration. The cache repair runs during application startup and is conditional on the presence of the Spring Cloud Config Git base-directory property.

```mermaid
flowchart LR
    Application["Spring Boot Application"] --> Configuration["ConfigServerConfiguration"]
    Configuration --> ConfigServer["Spring Cloud Config Server"]
    Application --> CacheRepair["ConfigGitCacheRepair"]
    CacheRepair --> GitCache["Persistent JGit Cache"]
    GitCache --> Repository["Configuration Git Repository"]
    Service["Configuration Client"] --> Logging["LoggingConfigController"]
    Logging --> Resources["Classpath logging XML"]
    Logging --> Service
```

## Component Summary

| Component | Role | Lifecycle |
| --- | --- | --- |
| [`ConfigServerConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/core/ConfigServerConfiguration.java) | Enables Spring Cloud Config Server for the host application. | Spring configuration startup |
| [`ConfigGitCacheRepair`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/core/ConfigGitCacheRepair.java) | Removes stale Git locks, resets dirty state, and wipes unrecoverable caches. | `@PostConstruct`, before request handling |
| [`LoggingConfigController`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/controller/LoggingConfigController.java) | Serves approved Logback XML resources and rewrites remote include URLs. | HTTP request handling |

## Configuration Server Activation

`ConfigServerConfiguration` is a Spring `@Configuration` class with `@EnableConfigServer`. Importing the `openframe-config-core` artifact into a Spring Boot application therefore contributes the Config Server infrastructure without requiring each host application to repeat the enabling annotation.

The class contains no application-specific routes or state. Repository selection, labels, Git credentials, and other Spring Cloud Config settings remain the responsibility of the host application's configuration.

## Git Cache Repair

`ConfigGitCacheRepair` protects applications that use a persistent volume for the Spring Cloud Config Git working copy. A pod can stop during a JGit branch switch, leaving either lock files or a partially checked-out working tree. The repair runs once during bean initialization:

1. Read the path from `spring.cloud.config.server.git.basedir`.
2. Return immediately when the path does not contain a `.git` directory. This allows a first-use clone to proceed normally.
3. Walk the Git directory and delete regular files whose names end in `.lock`.
4. Open the repository with JGit and inspect its status.
5. If the working tree is dirty, perform a hard reset and force-clean untracked files and directories.
6. If an I/O error, JGit error, or runtime failure prevents repair, delete the entire cache directory.
7. Let Spring Cloud Config recreate the repository on a subsequent request after the cache has been removed.

```mermaid
flowchart TD
    Start["Application Startup"] --> Property["Read Git Base Directory"]
    Property --> GitDir{{".git Directory Exists?"}}
    GitDir -->|"No"| Ready["Continue Startup"]
    GitDir -->|"Yes"| Locks["Delete Stale Lock Files"]
    Locks --> Status["Inspect JGit Status"]
    Status --> Clean{{"Working Tree Clean?"}}
    Clean -->|"Yes"| Ready
    Clean -->|"No"| Reset["Hard Reset and Force Clean"]
    Reset --> Ready
    Locks --> Failure{{"Repair Fails?"}}
    Status --> Failure
    Reset --> Failure
    Failure -->|"Yes"| Wipe["Delete Cache Directory"]
    Failure -->|"No"| Ready
    Wipe --> Reclone["Spring Cloud Config Recreates Cache"]
```

### Startup And Failure Behavior

The repair is enabled only when `spring.cloud.config.server.git.basedir` is set. Because the method is annotated with `@PostConstruct`, repair happens during application initialization rather than in the request path. This is important for eliminating stale locks before Spring Cloud Config attempts to use the clone.

A successful repair preserves the existing cache. A failed repair uses a fail-safe recovery strategy: the cache is removed recursively, and the next Config Server operation can perform a clean clone. Failure to remove the cache is surfaced as an unchecked I/O failure, so the application does not silently continue with a known-unusable cache.

The implementation currently catches `RuntimeException` together with I/O and JGit failures. This makes recovery broad and resilient, but it can also turn an unrelated runtime defect during repair into a cache wipe. Maintainers should treat changes to this error boundary as operationally significant.

## Logging Configuration Delivery

`LoggingConfigController` exposes the `/logging` route. Its resource lookup and response behavior are intentionally narrow:

- The requested file is resolved below the classpath `logging/` directory.
- The filename must match `[a-z0-9-]+\.xml`.
- A file that does not match the allow-list or does not exist returns HTTP `404 Not Found`.
- A valid file is read as UTF-8 and returned with the `application/xml` media type.
- The controller replaces `resource="logging/` include prefixes with `url="<request-context>/logging/`, allowing a remote service to resolve nested includes through the Config Server rather than its own classpath.

The allow-list prevents the path variable from being used to request unrelated classpath resources such as application configuration files. The controller also relies on `ClassPathResource` for resource lookup rather than constructing filesystem paths directly.

### Logging Request Flow

```mermaid
sequenceDiagram
    participant Client as "Configuration Client"
    participant Controller as "LoggingConfigController"
    participant Classpath as "Classpath Resource"

    Client->>Controller: GET /logging/{filename}
    Controller->>Controller: Validate filename pattern
    Controller->>Classpath: Check logging/{filename}
    alt Invalid name or missing resource
        Classpath-->>Controller: Not available
        Controller-->>Client: 404 Not Found
    else Valid XML resource
        Classpath-->>Controller: UTF-8 content
        Controller->>Controller: Rewrite nested include URLs
        Controller-->>Client: 200 application/xml
    end
```

### URL Rewriting Semantics

The rewritten include URL is built from the incoming request's context path and the controller's `/logging/` path. This preserves deployments behind a servlet context path while keeping the resource filename available to the client. Only the exact `resource="logging/` prefix is rewritten; other XML content is returned unchanged.

A resource that contains no matching include prefix is still served normally. If the resource cannot be read after it has been found, the controller throws an `UncheckedIOException`, allowing the host application's normal exception handling and observability mechanisms to process the failure.

## Runtime Integration

The module participates in a larger OpenFrame service in two ways:

1. **Configuration bootstrap:** a host application adds the library and obtains a Config Server through Spring Boot auto-discovery and `@EnableConfigServer`.
2. **Operational configuration retrieval:** services request logging XML through `/logging/{filename}`. The returned content can reference additional logging resources on the same Config Server.

Config Core does not define persistence, authentication, Git repository credentials, or service-specific configuration keys beyond consuming the Spring Cloud Config Git base-directory property. Those concerns belong to the host application and its deployment environment.

## Operational Considerations

- Mount the configured Git base directory on storage that supports recursive file operations and deletion.
- Treat the cache directory as disposable. Its source of truth is the configured Git repository, not the local working copy.
- Include only intended Logback XML resources in the classpath `logging/` directory.
- Use lower-case letters, digits, and hyphens in logging filenames so they satisfy the controller's allow-list.
- Verify the externally reachable context path when clients consume nested logging includes.
- Monitor startup logs for stale-lock deletion, dirty-cache resets, and cache wipes. These messages indicate recovery activity and may reveal unstable pod termination or storage behavior.

## Data And Security Boundaries

Config Core handles two classes of input:

- **HTTP filename input:** constrained by a strict XML filename pattern before classpath lookup.
- **Deployment configuration:** the Git base directory is supplied through Spring property binding and is used for local cache repair.

The logging endpoint is a resource delivery endpoint, not a general classpath browser. Authentication and authorization are not implemented by these three classes; deployments that expose configuration endpoints should apply the host application's network and security controls.

## Source Components

- [Config Server Configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/core/ConfigServerConfiguration.java)
- [Config Git Cache Repair](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/core/ConfigGitCacheRepair.java)
- [Logging Config Controller](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/controller/LoggingConfigController.java)
