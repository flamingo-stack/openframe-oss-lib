# Config Core

Config Core is the Spring Boot configuration-server integration used by OpenFrame services that need to publish centralized application configuration. It combines Spring Cloud Config Server startup, defensive repair of a Git-backed configuration cache, and an HTTP endpoint for serving Logback XML resources with server-relative include URLs.

The module is published as `com.openframe.oss:openframe-config-core` at version `7.3.41`.

## Responsibilities

Config Core has three focused responsibilities:

- **Enable the configuration server:** `ConfigServerConfiguration` activates Spring Cloud Config Server through `@EnableConfigServer`.
- **Recover the Git cache before serving traffic:** `ConfigGitCacheRepair` removes stale JGit lock files, resets dirty working trees, and deletes an unrecoverable cache so Spring Cloud Config can clone it again.
- **Serve remote logging configuration:** `LoggingConfigController` exposes allow-listed Logback XML files from the classpath and rewrites classpath include references into URLs served by the same application.

## Architecture Overview

```mermaid
flowchart TD
    Application["OpenFrame Spring Boot Application"] --> ConfigServer["Spring Cloud Config Server"]
    Application --> LoggingController["Logging Config Controller"]
    Startup["Application Startup"] --> CacheRepair["Config Git Cache Repair"]
    CacheRepair --> GitCache["Git-backed Config Cache"]
    ConfigServer --> GitCache
    LoggingController --> LoggingResources["Classpath logging XML"]
    LoggingController --> RemoteService["Remote Service"]
```

`ConfigServerConfiguration` is the integration boundary. When the application starts, Spring creates the configuration-server infrastructure and also invokes `ConfigGitCacheRepair` if a Git base directory is configured. Once the application is accepting requests, clients can retrieve logging resources through `LoggingConfigController`.

## Component Map

| Component | Package | Role |
| --- | --- | --- |
| `ConfigServerConfiguration` | `com.openframe.config.core` | Registers Spring Cloud Config Server. |
| `ConfigGitCacheRepair` | `com.openframe.config.core` | Repairs or removes a damaged local Git cache during startup. |
| `LoggingConfigController` | `com.openframe.config.controller` | Serves safe Logback XML resources and rewrites their include URLs. |

Source files:

- [`ConfigServerConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/core/ConfigServerConfiguration.java)
- [`ConfigGitCacheRepair.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/core/ConfigGitCacheRepair.java)
- [`LoggingConfigController.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-config-core/src/main/java/com/openframe/config/controller/LoggingConfigController.java)

## Startup and Cache Recovery

`ConfigGitCacheRepair` is a configuration class enabled only when `spring.cloud.config.server.git.basedir` is present. Its constructor receives that property as a `Path`, making the configured cache directory the scope of all repair operations.

The repair lifecycle runs from a `@PostConstruct` method:

1. Resolve the configured directory's `.git` directory.
2. Return without changing anything when the directory is not a Git checkout.
3. Walk the Git directory and delete regular files ending in `.lock`.
4. Open the checkout with JGit and inspect its status.
5. If the checkout is dirty, perform a hard reset and force-clean untracked files and directories.
6. If any I/O, JGit, or runtime failure occurs, recursively delete the cache directory.
7. Let Spring Cloud Config recreate the repository on a later request after the cache has been wiped.

```mermaid
flowchart TD
    Start["Application startup"] --> Enabled{{"Git base directory configured?"}}
    Enabled -->|"No"| Skip["Configuration class is inactive"]
    Enabled -->|"Yes"| GitDir{{".git directory exists?"}}
    GitDir -->|"No"| Ready["Continue startup"]
    GitDir -->|"Yes"| Locks["Delete stale lock files"]
    Locks --> Status["Inspect Git status"]
    Status --> Clean{{"Working tree clean?"}}
    Clean -->|"Yes"| Ready
    Clean -->|"No"| Reset["Hard reset and force-clean"]
    Reset --> Ready
    Locks --> Failure{{"Repair fails?"}}
    Status --> Failure
    Reset --> Failure
    Failure -->|"Yes"| Wipe["Delete cache for re-clone"]
    Failure -->|"No"| Ready
    Wipe --> Ready
```

### Recovery Semantics

The repair is deliberately conservative at startup. A stale lock can prevent JGit from switching branches, while a partially completed checkout can leave the Config Server unusable. Resetting a dirty cache discards local changes because the directory is treated as a disposable checkout rather than an authoring workspace. If reset itself cannot be completed, deleting the cache gives Spring Cloud Config a clean re-clone path.

The component logs repairs and warnings but does not expose a repair endpoint. It runs before normal request processing, which reduces the chance that another request is using the checkout during repair.

## Logging Configuration Endpoint

`LoggingConfigController` is a REST controller mapped to `/logging`. It serves resources below the classpath directory `logging/` and returns XML media types.

### Request Flow

```mermaid
sequenceDiagram
    participant Service as "Config Client Service"
    participant Controller as "Logging Config Controller"
    participant Classpath as "Classpath logging resources"

    Service->>Controller: GET /logging/{filename}
    Controller->>Controller: Validate filename allow-list
    Controller->>Classpath: Resolve logging/{filename}
    Classpath-->>Controller: XML content
    Controller->>Controller: Rewrite classpath include URLs
    Controller-->>Service: XML response or 404
```

The filename must match the regular expression `[a-z0-9-]+\\.xml`. This permits lower-case letters, digits, and hyphens followed by the `.xml` extension. The controller also checks that the resource exists. Invalid names and missing resources receive `404 Not Found`, and the attempted filename is logged as a warning.

This allow-list prevents the path variable from being used to reach unrelated classpath resources such as `application.yml`. The resource is resolved only after the requested path has passed validation.

### Include URL Rewriting

Logging resources may contain the literal include prefix `resource="logging/`. Before returning the body, the controller replaces that prefix with a `url` include rooted at the current request context:

- Original form: `resource="logging/other.xml`
- Returned form: `url="<current-context>/logging/other.xml`

The URL is built with `ServletUriComponentsBuilder.fromContextPath(request)`, so a service loading the XML over HTTP resolves nested includes back to the Config Server rather than looking for them on its own classpath. The replacement preserves the remainder of the filename and XML content.

### Error Handling

Resource content is read as UTF-8. An `IOException` is converted to `UncheckedIOException` with the resource path in the message. This distinguishes an unavailable or unreadable classpath resource from the normal not-found path, which is intentionally represented as an HTTP 404.

## Configuration and Operational Considerations

### Required Configuration

The cache-repair component is conditional on the Spring Cloud Config Git base-directory property:

```yaml
spring:
  cloud:
    config:
      server:
        git:
          basedir: /var/lib/openframe/config-cache
```

When this property is absent, `ConfigServerConfiguration` still enables the Config Server, but `ConfigGitCacheRepair` is not registered.

### Resource Packaging

Logback resources must be packaged below `logging/` and use names accepted by the controller's allow-list. A resource with an uppercase character, an underscore, a different extension, or a nested path does not qualify for this endpoint.

### Security Boundaries

The endpoint's filename validation is a security boundary, not merely an input-format check. Do not broaden the pattern without reviewing whether the resulting path can expose configuration, credentials, or other classpath files. The controller also checks resource existence and does not expose arbitrary classpath locations.

The module itself does not define authentication or authorization. Applications embedding Config Core should apply their service-level security policy to `/logging` and to the broader Config Server surface.

## Dependency and Delivery Context

Config Core is one of the reusable Maven libraries in OpenFrame OSS Library. The repository publishes it as:

```text
com.openframe.oss:openframe-config-core:7.3.41
```

The generated ecosystem facts identify OpenFrame OSS Tenant as a downstream consumer of this artifact, pinned there at version `7.0.11`. The published library is therefore a shared runtime boundary: changes to endpoint behavior, startup repair semantics, or configuration annotations can affect consuming services even when the change is local to this module.

## Extension Guidance

When changing Config Core:

1. Preserve the separation between startup repair and request-time serving.
2. Treat the Git cache as disposable and avoid introducing behavior that writes configuration into it.
3. Keep logging-resource path validation restrictive.
4. Preserve UTF-8 decoding and server-relative include rewriting unless all consumers are migrated together.
5. Verify the embedded application's security configuration for both `/logging/**` and Spring Cloud Config endpoints.
6. Test clean caches, dirty caches, stale lock files, missing caches, unreadable resources, invalid filenames, missing filenames, and nested logging includes.

## Summary

Config Core is a small integration module with a high operational impact. `ConfigServerConfiguration` turns on centralized configuration delivery, `ConfigGitCacheRepair` makes Git-backed delivery resilient to interrupted pod shutdowns, and `LoggingConfigController` provides safe, remotely consumable Logback resources. Together, these components establish the configuration server's startup, recovery, and logging-resource behavior without duplicating service-specific configuration logic.
