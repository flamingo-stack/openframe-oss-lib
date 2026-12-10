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

- At startup the service fetches the first token, retrying for up to 15 seconds, and fails to start if no usable one
  can be had, so a wrong setup shows at deploy.
- A background thread replaces the token from 5 minutes before it expires, so queries normally read the cached token
  and do not wait for the metadata server. If a refresh fails, the current token stays in use.
- A token is not sent in its last 60 seconds. If a query finds the token in that state, one query tries a refresh
  itself (bounded to 10 seconds) while the others wait for its outcome; all of them fail if it gives no usable token.
  The next such attempt starts no sooner than 5 seconds after that one ended.

When the setting is unset, no header is sent and the connection is built as before.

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
