package com.openframe.data.pinot.repository;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.pinot.model.AuditEventCountColumn;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventResultCounts;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.cursor.KeysetCursor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.bson.BsonArray;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.AI_DIALOG_CREATE;
import static com.openframe.data.document.audit.AuditAction.AI_MESSAGE_CREATE;
import static com.openframe.data.document.audit.AuditDetailKey.FROM_STATUS;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS_ID;
import static com.openframe.data.document.audit.AuditDetailKey.STATUS_KIND;
import static com.openframe.data.document.audit.AuditDetailKey.TO_STATUS;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.containAnyId;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.haveWholeWords;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.haveWordsStartingWith;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.isEqual;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.isIn;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.isNull;
import static java.util.Objects.requireNonNullElse;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Repository
@ConditionalOnProperty(name = {"pinot.broker.url", "pinot.tables.audit-events.name"})
public class PinotClientAuditEventRepository extends AbstractPinotRepository implements PinotAuditEventRepository {

    private static final String ID = "id";
    private static final String OCCURRED_AT = "occurredAt";
    private static final String ACTION = "action";
    private static final String OUTCOME = "outcome";
    private static final String REASON = "reason";
    private static final String ACTOR_TYPE = "actorType";
    private static final String ACTOR_ID = "actorId";
    private static final String ACTOR_NAME = "actorName";
    private static final String ACTOR_EMAIL = "actorEmail";
    private static final String ON_BEHALF_OF_ID = "onBehalfOfId";
    private static final String ON_BEHALF_OF_NAME = "onBehalfOfName";
    private static final String APPROVER_ID = "approverId";
    private static final String APPROVER_NAME = "approverName";
    private static final String SOURCE_IP = "sourceIp";
    private static final String CORRELATION_ID = "correlationId";
    private static final String PARENT_EVENT_ID = "parentEventId";
    private static final String ROOT_EVENT_ID = "rootEventId";
    private static final String ORGANIZATION_ID = "organizationId";
    private static final String ORGANIZATION_NAME = "organizationName";
    private static final String DEVICE_ID = "deviceId";
    private static final String DEVICE_NAME = "deviceName";
    private static final String TARGET_TYPE = "targetType";
    private static final String TARGET_ID = "targetId";
    private static final String TARGET_NAME = "targetName";
    private static final String DETAILS = "details";
    private static final String CHANGES = "changes";
    private static final String REMOTE_SESSION_ID = "remoteSessionId";
    private static final String[] MAIN_COLUMNS = {ID, OCCURRED_AT, ACTION, OUTCOME, REASON, ACTOR_TYPE, ACTOR_ID,
            ACTOR_NAME, ACTOR_EMAIL, ON_BEHALF_OF_ID, ON_BEHALF_OF_NAME, APPROVER_ID, APPROVER_NAME, "originTool",
            SOURCE_IP, CORRELATION_ID, PARENT_EVENT_ID, ROOT_EVENT_ID, ORGANIZATION_ID, ORGANIZATION_NAME, DEVICE_ID,
            DEVICE_NAME, TARGET_TYPE, TARGET_ID, TARGET_NAME, REMOTE_SESSION_ID};
    private static final String[] DETAIL_COLUMNS = {"schemaVersion", "actorRoles", "userAgent", "sessionId",
            "tenantId", DETAILS, CHANGES};
    private static final List<String> SEARCHED_PERSON_COLUMNS =
            List.of(ACTOR_NAME, ACTOR_EMAIL, ON_BEHALF_OF_NAME, APPROVER_NAME);
    /**
     * When a search is a person's name, their events are also found by their user id in these columns.
     */
    private static final List<String> USER_ID_COLUMNS = List.of(ACTOR_ID, ON_BEHALF_OF_ID, APPROVER_ID, TARGET_ID);
    private static final List<String> DETAILS_AND_CHANGES = List.of(DETAILS, CHANGES);
    private static final int MAX_DEVICES_SEARCHED_IN_DETAILS = 100;
    private static final List<String> FAILED_OR_REFUSED = List.of(AuditOutcome.FAILURE.name(), AuditOutcome.REFUSED.name());
    /**
     * Messages to the AI assistant have the word ADMIN in their details. Messages to customers have CLIENT.
     */
    private static final String MESSAGES_TO_ASSISTANT =
            isIn(ACTION, List.of(AI_DIALOG_CREATE.getName(), AI_MESSAGE_CREATE.getName())) + " AND "
                    + haveWholeWords(List.of(DETAILS), "ADMIN").getFirst();
    private static final int MAX_ROWS = 10000;

    private final String auditEventsTable;

    /**
     * @param onlySent true: it was only sent to the PC, and we don't know yet if it worked.
     */
    private record ResultCount(String outcome, int count, boolean onlySent) {
    }

    private record StatusChangeCount(String statusChange, int count) {
    }

    public PinotClientAuditEventRepository(@Qualifier("pinotBrokerConnection") Connection pinotConnection,
                                           @Value("${pinot.tables.audit-events.name}") String auditEventsTable) {
        super(pinotConnection);
        this.auditEventsTable = auditEventsTable;
    }

    @Override
    public List<AuditEventProjection> findEvents(AuditEventQueryFilter filter, String sortDirection,
                                                 KeysetCursor position, int limit) {
        PinotQueryBuilder queryBuilder = filtered(filter)
                .select(MAIN_COLUMNS);
        if (filter.isWithDetails()) {
            queryBuilder.select(DETAILS);
        }
        if (filter.isWithChanges()) {
            queryBuilder.select(CHANGES);
        }
        if (position != null) {
            long occurredAt = position.instantValue().toEpochMilli();
            queryBuilder.whereKeysetAfter(OCCURRED_AT, occurredAt, ID, position.id(), sortDirection);
        }
        String query = queryBuilder
                .orderBySortInput(OCCURRED_AT, sortDirection, ID)
                .limit(limit)
                .build();
        return executeQuery(query, this::projectionMapper);
    }

    @Override
    public List<AuditEventProjection> findEventsByIds(String tenantId, List<String> ids, Instant from) {
        String query = eventsVisibleToTenant(tenantId, from, null)
                .select(MAIN_COLUMNS)
                .select(DETAIL_COLUMNS)
                .whereIn(ID, ids)
                .limit(ids.size())
                .build();
        return executeQuery(query, this::projectionMapper);
    }

    @Override
    public List<AuditEventProjection> findDeviceResults(AuditEventQueryFilter filter) {
        String query = filtered(filter)
                .select(PARENT_EVENT_ID, DEVICE_ID, TARGET_ID, OCCURRED_AT)
                .limit(MAX_ROWS)
                .build();
        return executeQuery(query, this::projectionMapper);
    }

    @Override
    public int countEvents(AuditEventQueryFilter filter) {
        String query = filtered(filter)
                .selectCountAll()
                .limit(1)
                .build();
        return executeCountQuery(query);
    }

    @Override
    public Map<String, Integer> countEventsBy(AuditEventCountColumn column, AuditEventQueryFilter filter) {
        String query = countPerValueQuery(column.getColumnName(), filtered(filter));
        return executeKeyCountQuery(query);
    }

    @Override
    public Map<String, Integer> countStatusChanges(AuditEventQueryFilter filter) {
        String query = filtered(filter)
                .select(ACTION, CHANGES, DETAILS)
                .selectCount()
                .groupBy(ACTION, CHANGES, DETAILS)
                .limit(MAX_ROWS)
                .build();
        List<StatusChangeCount> counts =
                executeQuery(query, resultSet -> rowIndex -> statusChangeCountOf(resultSet, rowIndex));
        return counts.stream()
                .collect(Collectors.toMap(StatusChangeCount::statusChange, StatusChangeCount::count, Integer::sum));
    }

    private static StatusChangeCount statusChangeCountOf(ResultSet resultSet, int rowIndex) {
        String action = resultSet.getString(rowIndex, 0);
        Document changes = documentOf(resultSet.getString(rowIndex, 1));
        Document details = documentOf(resultSet.getString(rowIndex, 2));
        int count = (int) resultSet.getLong(rowIndex, 3);
        String statuses = changes.containsKey(STATUS_ID.getKey())
                ? ticketStatusesOf(changes, details)
                : statusesOf(changes);
        return new StatusChangeCount(action + ": " + statuses, count);
    }

    private static Document documentOf(String json) {
        return PINOT_NULL.equals(json) ? new Document() : Document.parse(json);
    }

    private static String ticketStatusesOf(Document changes, Document details) {
        Document kind = changes.get(STATUS_KIND.getKey(), new Document());
        String before = ticketStatusOf(kind.getString("before"), details.getString(FROM_STATUS.getKey()));
        String after = ticketStatusOf(kind.getString("after"), details.getString(TO_STATUS.getKey()));
        return before + " to " + after;
    }

    private static String ticketStatusOf(String kind, String name) {
        String custom = TicketStatusKind.CUSTOM.name();
        boolean isCustom = kind == null || custom.equals(kind);
        return isCustom ? requireNonNullElse(name, custom) : kind;
    }

    private static String statusesOf(Document changes) {
        Document status = changes.get(STATUS.getKey(), Document.class);
        return status == null ? "other" : status.get("before") + " to " + status.get("after");
    }

    @Override
    public AuditEventResultCounts countResultsByOutcome(AuditEventQueryFilter filter) {
        String query = filtered(filter)
                .whereNotEquals(ACTION, AuditAction.SOFTWARE_AUTO_UPDATE_DISABLE.getName())
                .select(OUTCOME, ACTION)
                .selectCount()
                .groupBy(OUTCOME, ACTION)
                .limit(MAX_ROWS)
                .build();
        List<ResultCount> counts = executeQuery(query, resultSet -> rowIndex -> resultCountOf(resultSet, rowIndex));
        int sent = counts.stream().filter(ResultCount::onlySent).mapToInt(ResultCount::count).sum();
        Map<String, Integer> outcomes = counts.stream()
                .filter(Predicate.not(ResultCount::onlySent))
                .collect(Collectors.toMap(ResultCount::outcome, ResultCount::count, Integer::sum));
        return new AuditEventResultCounts(outcomes, sent);
    }

    private static ResultCount resultCountOf(ResultSet resultSet, int rowIndex) {
        String outcome = resultSet.getString(rowIndex, 0);
        String action = resultSet.getString(rowIndex, 1);
        int count = (int) resultSet.getLong(rowIndex, 2);
        boolean onlySent = AuditOutcome.SUCCESS.name().equals(outcome) && AuditAction.SENT_TO_DEVICES.contains(action);
        return new ResultCount(outcome, count, onlySent);
    }

    @Override
    public Set<String> findDevicesWithResult(AuditEventQueryFilter filter) {
        List<String> resultOrFailure =
                List.of(isIn(ACTION, AuditAction.DEVICE_RESULTS), isIn(OUTCOME, FAILED_OR_REFUSED));
        PinotQueryBuilder queryBuilder = filtered(filter).whereAny(resultOrFailure);
        String query = countPerValueQuery(DEVICE_ID, queryBuilder);
        return executeKeyCountQuery(query).keySet();
    }

    private static String countPerValueQuery(String column, PinotQueryBuilder queryBuilder) {
        return queryBuilder
                .select(column)
                .selectCount()
                .groupBy(column)
                .orderByCountDesc()
                .limit(MAX_ROWS)
                .build();
    }

    private PinotQueryBuilder eventsVisibleToTenant(String tenantId, Instant from, Instant to) {
        return new PinotQueryBuilder(auditEventsTable, tenantId)
                .whereTimestampRange(OCCURRED_AT, from, to)
                .whereNotIn(ACTION, AuditAction.ACTIONS_HIDDEN_FROM_TENANT);
    }

    private PinotQueryBuilder filtered(AuditEventQueryFilter filter) {
        PinotQueryBuilder queryBuilder = eventsVisibleToTenant(filter.getTenantId(), filter.getOccurredFrom(),
                filter.getOccurredTo())
                .whereIn(ACTOR_TYPE, filter.getActorTypes())
                .whereIn(ACTION, filter.getActions())
                .whereIn(OUTCOME, filter.getOutcomes())
                .whereNotEquals(TARGET_ID, filter.getExcludedTargetId());
        filterNullable(queryBuilder, ACTOR_ID, filter.getActorIds());
        filterNullable(queryBuilder, TARGET_TYPE, filter.getTargetTypes());
        filterNullable(queryBuilder, TARGET_ID, filter.getTargetIds());
        if (!isEmpty(filter.getDeviceIds())) {
            queryBuilder.whereAny(deviceConditions(filter.getDeviceIds()));
        }
        if (hasText(filter.getCorrelationId())) {
            queryBuilder.where(isEqual(CORRELATION_ID, filter.getCorrelationId()));
        }
        filterNullable(queryBuilder, PARENT_EVENT_ID, filter.getParentEventIds());
        filterNullable(queryBuilder, ROOT_EVENT_ID, filter.getRootEventIds());
        if (filter.isTopLevelOnly()) {
            queryBuilder.whereNull(PARENT_EVENT_ID);
        }
        filterRemoteSessions(queryBuilder, filter.getRemoteSessionIds());
        filterOrganizations(queryBuilder, filter);
        if (filter.getSearch() != null) {
            queryBuilder.whereAny(searchConditions(filter.getSearch()));
        }
        return queryBuilder;
    }

    private static void filterNullable(PinotQueryBuilder queryBuilder, String column, List<String> values) {
        if (!isEmpty(values)) {
            queryBuilder.where(isIn(column, values));
        }
    }

    private static void filterRemoteSessions(PinotQueryBuilder queryBuilder, List<String> remoteSessionIds) {
        if (isEmpty(remoteSessionIds)) {
            return;
        }
        queryBuilder.whereAny(List.of(isIn(REMOTE_SESSION_ID, remoteSessionIds), isIn(TARGET_ID, remoteSessionIds)));
    }

    private static void filterOrganizations(PinotQueryBuilder queryBuilder, AuditEventQueryFilter filter) {
        List<String> organizationIds = filter.getOrganizationIds();
        if (!filter.isWithoutOrganization()) {
            filterNullable(queryBuilder, ORGANIZATION_ID, organizationIds);
            return;
        }
        if (isEmpty(organizationIds)) {
            queryBuilder.whereNull(ORGANIZATION_ID);
            return;
        }
        queryBuilder.whereAny(List.of(isIn(ORGANIZATION_ID, organizationIds), isNull(ORGANIZATION_ID)));
    }

    private static List<String> searchConditions(AuditEventSearch search) {
        String text = search.getText();
        List<String> conditions = new ArrayList<>(haveWordsStartingWith(SEARCHED_PERSON_COLUMNS, text));
        conditions.addAll(nameAndDetailsConditions(search));
        conditions.addAll(haveWholeWords(List.of(REASON), text));
        conditions.add(isEqual(ID, text));
        conditions.add(isEqual(CORRELATION_ID, text));
        conditions.add(isEqual(TARGET_ID, text));
        conditions.add(isEqual(DEVICE_NAME, text));
        conditions.add(isEqual(SOURCE_IP, text));
        if (!isEmpty(search.getDeviceIds())) {
            conditions.addAll(deviceConditions(search.getDeviceIds()));
        }
        if (!isEmpty(search.getUserIds())) {
            USER_ID_COLUMNS.forEach(column -> conditions.add(isIn(column, search.getUserIds())));
        }
        return conditions;
    }

    private static List<String> nameAndDetailsConditions(AuditEventSearch search) {
        String text = search.getText();
        List<String> nameConditions = haveWordsStartingWith(List.of(TARGET_NAME), text);
        List<String> detailsConditions = haveWholeWords(DETAILS_AND_CHANGES, text);
        List<String> conditions = Stream.of(nameConditions, detailsConditions).flatMap(Collection::stream).toList();
        if (!search.isWithoutMessagesToAssistant()) {
            return conditions;
        }
        return conditions.stream()
                .map(condition -> "(" + condition + " AND NOT (" + MESSAGES_TO_ASSISTANT + "))")
                .toList();
    }

    private static List<String> deviceConditions(List<String> deviceIds) {
        List<String> conditions = new ArrayList<>();
        conditions.add(isIn(DEVICE_ID, deviceIds));
        if (deviceIds.size() <= MAX_DEVICES_SEARCHED_IN_DETAILS) {
            conditions.addAll(containAnyId(DETAILS_AND_CHANGES, deviceIds));
        } else {
            log.info("Audit events of {} devices: details and changes are not searched, the limit is {} devices",
                    deviceIds.size(), MAX_DEVICES_SEARCHED_IN_DETAILS);
        }
        return conditions;
    }

    private Function<Integer, AuditEventProjection> projectionMapper(ResultSet resultSet) {
        Map<String, Integer> columnIndexes = buildColumnIndexMap(resultSet);
        return rowIndex -> {
            Function<String, String> text = column -> readNullableString(resultSet, rowIndex, columnIndexes, column);
            long occurredAt = resultSet.getLong(rowIndex, columnIndexes.get(OCCURRED_AT));
            return AuditEventProjection.builder()
                    .id(text.apply(ID))
                    .schemaVersion(text.apply("schemaVersion"))
                    .occurredAt(Instant.ofEpochMilli(occurredAt))
                    .action(text.apply(ACTION))
                    .outcome(text.apply(OUTCOME))
                    .reason(text.apply(REASON))
                    .actorType(text.apply(ACTOR_TYPE))
                    .actorId(text.apply(ACTOR_ID))
                    .actorName(text.apply(ACTOR_NAME))
                    .actorEmail(text.apply(ACTOR_EMAIL))
                    .actorRoles(valuesOf(text.apply("actorRoles")))
                    .onBehalfOfId(text.apply(ON_BEHALF_OF_ID))
                    .onBehalfOfName(text.apply(ON_BEHALF_OF_NAME))
                    .approverId(text.apply(APPROVER_ID))
                    .approverName(text.apply(APPROVER_NAME))
                    .originTool(text.apply("originTool"))
                    .sourceIp(text.apply(SOURCE_IP))
                    .userAgent(text.apply("userAgent"))
                    .sessionId(text.apply("sessionId"))
                    .remoteSessionId(text.apply(REMOTE_SESSION_ID))
                    .correlationId(text.apply(CORRELATION_ID))
                    .parentEventId(text.apply(PARENT_EVENT_ID))
                    .rootEventId(text.apply(ROOT_EVENT_ID))
                    .tenantId(text.apply("tenantId"))
                    .organizationId(text.apply(ORGANIZATION_ID))
                    .organizationName(text.apply(ORGANIZATION_NAME))
                    .deviceId(text.apply(DEVICE_ID))
                    .deviceName(text.apply(DEVICE_NAME))
                    .targetType(text.apply(TARGET_TYPE))
                    .targetId(text.apply(TARGET_ID))
                    .targetName(text.apply(TARGET_NAME))
                    .details(text.apply(DETAILS))
                    .changes(text.apply(CHANGES))
                    .build();
        };
    }

    private static List<String> valuesOf(String multiValue) {
        if (multiValue == null) {
            return List.of();
        }
        return BsonArray.parse(multiValue).stream()
                .map(value -> value.asString().getValue())
                .filter(value -> !PINOT_NULL.equals(value))
                .toList();
    }
}
