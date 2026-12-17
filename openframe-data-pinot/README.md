# OpenFrame Data Pinot

Apache Pinot integration for OpenFrame services providing real-time analytics queries on log and device events.

## Features

- Dual connection support: broker (queries) and controller (metadata)
- Fluent query builder with SQL injection protection
- Cursor-based pagination for large result sets
- Full-text search via Pinot TEXT_MATCH
- Filter option discovery (tool types, event types, severities, organizations, date ranges)

## Configuration

```yaml
pinot:
  broker:
    url: http://localhost:8000
  controller:
    url: http://localhost:9000
```

### Broker authentication (optional)

```yaml
pinot:
  broker:
    auth:
      audience: pinot-dev
```

When `pinot.broker.auth.audience` is set, every broker request carries `Authorization: Bearer <token>`, a Google ID token
for the pod's Workload Identity service account with that audience, fetched from the metadata server.

- At startup the service fetches the first token, retrying for up to 15 seconds (`pinot.broker.auth.startup-timeout`), and
  fails to start if no usable one can be had, so a wrong setup shows at deploy.
- One background thread makes every token fetch. It looks at the clock at least once a minute, so a clock step or
  a suspended node cannot make it miss an expiry, and replaces the token from 5 minutes before it expires, so queries
  read the cached token and never wait for the metadata server. If a refresh fails, the current token stays in use.
- In a token's last minute the background thread checks for a new one every 2 seconds, once more at the moment
  it expires, and every 2 seconds for 10 seconds after that. One exception: after a check that failed, the next one
  before expiry is 15 seconds later, or at the expiry if that comes first.
- An expired token is never sent. A query that finds the token expired fails at once and asks the background thread
  for a refresh; the queries after it use the new token. The first such request after an expiry is served at once,
  later ones no sooner than 5 seconds after the previous attempt ended.

When the setting is unset or blank, no header is sent and the connection is built as before. One INFO line at startup says
whether authentication is on, and for which audience.

The service must run one version of `google-auth-library-oauth2-http` and `google-auth-library-credentials`: when they
differ, the first use of Google credentials fails with `NoClassDefFoundError: com/google/auth/CredentialTypeForMetrics`.
This module brings both at the same version, but Cloud Storage and KMS clients ask for others, so import
`com.google.auth:google-auth-library-bom` in the service's own POM, at the version of this repository's root POM. Versions
before 1.48.0 can also print the token when `com.google.api.client` logs at DEBUG.

## Key Components

### Auto-Configuration

- **PinotConfig** - Creates two Pinot connections (broker and controller) using Apache Pinot `ConnectionFactory`.

### Query Layer

- **PinotQueryBuilder** - Fluent SQL builder for Pinot queries with:
  - Parameterized `select`, `where`, `orderBy`, `groupBy`, `limit` clauses
  - Specialized filters: `whereEquals()`, `whereIn()`, `whereDateRange()`, `whereTextSearch()`, `whereCursor()`
  - Date range conversion (LocalDate to epoch millis with timezone)
  - SQL injection protection via value escaping
  - Limit validation (1-10,000 records)
  - Where the broker runs the OpenFrame access-control plugin, a tenant may use only the functions on its allow-list
    and filters that compare a column with constants. A query with a new function or another kind of filter needs a
    change in the plugin (`openframe-saas-shared`, `openframe/plugins/openframe-saas-pinot-auth`) first.
- **PinotQueryException** - Custom exception for query construction and execution errors.

### Repositories

- **PinotLogRepository** / **PinotClientLogRepository** - Query logs with date range, tool types, event types, severities, organization IDs, cursor-based pagination, and sorting. Supports full-text search.
- **PinotDeviceRepository** / **PinotClientDeviceRepository** - Query device analytics data from Pinot.

### Data Model

- **PinotEventEntity** - Entity representing Pinot event records.
- **LogProjection** - DTO for log query results.
- **OrganizationOption** - DTO for organization filter options.

## Usage

Add the dependency to your service POM:

```xml
<dependency>
    <groupId>com.openframe.oss</groupId>
    <artifactId>openframe-data-pinot</artifactId>
</dependency>
```

### Querying Logs

```java
@Service
public class LogQueryService {

    private final PinotLogRepository pinotLogRepository;

    public LogQueryService(PinotLogRepository pinotLogRepository) {
        this.pinotLogRepository = pinotLogRepository;
    }

    public List<LogProjection> queryLogs(LocalDate from, LocalDate to) {
        return pinotLogRepository.findLogs(
            from, to,
            null,   // toolTypes
            null,   // eventTypes
            null,   // severities
            null,   // organizationIds
            null,   // deviceId
            null,   // cursor
            50,     // limit
            "event_timestamp", // sortField
            "DESC"  // sortDirection
        );
    }
}
```
