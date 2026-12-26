package com.openframe.data.pinot.repository;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.pinot.model.AuditEventColumn;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.cursor.KeysetCursor;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.bson.BsonArray;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static com.openframe.data.pinot.repository.PinotQueryBuilder.haveWordsStartingWith;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.isEqual;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.isIn;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.isNotIn;
import static com.openframe.data.pinot.repository.PinotQueryBuilder.isNull;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

@Repository
@ConditionalOnProperty(name = {"pinot.broker.url", "pinot.tables.audit-events.name"})
public class PinotClientAuditEventRepository extends AbstractPinotRepository implements PinotAuditEventRepository {

    private static final String ID = "id";
    private static final String OCCURRED_AT = "occurredAt";
    private static final String ACTION = "action";
    private static final String OUTCOME = "outcome";
    private static final String ACTOR_TYPE = "actorType";
    private static final String ACTOR_ID = "actorId";
    private static final String ACTOR_NAME = "actorName";
    private static final String ACTOR_EMAIL = "actorEmail";
    private static final String ON_BEHALF_OF_NAME = "onBehalfOfName";
    private static final String APPROVER_NAME = "approverName";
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
    private static final String REMOTE_SESSION_ID = "remoteSessionId";
    private static final String[] LIST_COLUMNS = {ID, OCCURRED_AT, ACTION, OUTCOME, "reason", ACTOR_TYPE, ACTOR_ID,
            ACTOR_NAME, ACTOR_EMAIL, "onBehalfOfId", ON_BEHALF_OF_NAME, "approverId", APPROVER_NAME, "originTool",
            "sourceIp", CORRELATION_ID, PARENT_EVENT_ID, ROOT_EVENT_ID, ORGANIZATION_ID, ORGANIZATION_NAME, DEVICE_ID,
            DEVICE_NAME, TARGET_TYPE, TARGET_ID, TARGET_NAME, REMOTE_SESSION_ID};
    private static final String[] DETAIL_COLUMNS = {"schemaVersion", "actorRoles", "userAgent", "sessionId",
            "tenantId", DETAILS, "changes"};
    private static final List<String> SEARCHED_PERSON_COLUMNS =
            List.of(ACTOR_NAME, ACTOR_EMAIL, ON_BEHALF_OF_NAME, APPROVER_NAME);
    private static final List<String> CHATTING =
            List.of(AuditAction.AI_DIALOG_CREATE.getName(), AuditAction.AI_MESSAGE_CREATE.getName());
    private static final String NOT_WRITTEN_TO_MINGO = "(" + isNotIn(ACTION, CHATTING)
            + " OR " + isIn(ACTOR_TYPE, List.of(AuditActorType.END_USER.name())) + ")";
    private static final List<String> FAILED_OR_REFUSED =
            List.of(AuditOutcome.FAILURE.name(), AuditOutcome.REFUSED.name());
    private static final int MAX_GROUPS = 10000;

    private final String auditEventsTable;

    public PinotClientAuditEventRepository(@Qualifier("pinotBrokerConnection") Connection pinotConnection,
                                           @Value("${pinot.tables.audit-events.name}") String auditEventsTable) {
        super(pinotConnection);
        this.auditEventsTable = auditEventsTable;
    }

    @Override
    public List<AuditEventProjection> findEvents(AuditEventQueryFilter filter, String sortDirection,
                                                 KeysetCursor position, int limit) {
        PinotQueryBuilder queryBuilder = filtered(filter)
                .select(LIST_COLUMNS);
        if (filter.isWithDetails()) {
            queryBuilder.select(DETAILS);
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
    public Optional<AuditEventProjection> findEvent(String tenantId, String id, Instant from) {
        String query = shownToTenant(tenantId, from, null)
                .select(LIST_COLUMNS)
                .select(DETAIL_COLUMNS)
                .where(isEqual(ID, id))
                .limit(1)
                .build();
        return executeQuery(query, this::projectionMapper).stream().findFirst();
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
    public Map<String, Integer> countEventsBy(AuditEventColumn column, AuditEventQueryFilter filter) {
        String query = countPerValueQuery(column.getColumnName(), filtered(filter));
        return executeKeyCountQuery(query);
    }

    @Override
    public Map<String, Integer> countChildren(String tenantId, List<String> parentEventIds, Instant from) {
        PinotQueryBuilder queryBuilder = shownToTenant(tenantId, from, null)
                .whereIn(PARENT_EVENT_ID, parentEventIds);
        String query = countPerValueQuery(PARENT_EVENT_ID, queryBuilder);
        return executeKeyCountQuery(query);
    }

    @Override
    public Map<String, Integer> countFailedInChains(String tenantId, List<String> rootEventIds, Instant from) {
        PinotQueryBuilder queryBuilder = shownToTenant(tenantId, from, null)
                .whereIn(ROOT_EVENT_ID, rootEventIds)
                .whereIn(OUTCOME, FAILED_OR_REFUSED);
        String query = countPerValueQuery(ROOT_EVENT_ID, queryBuilder);
        return executeKeyCountQuery(query);
    }

    private static String countPerValueQuery(String column, PinotQueryBuilder queryBuilder) {
        return queryBuilder
                .select(column)
                .selectCount()
                .groupBy(column)
                .orderByCountDesc()
                .limit(MAX_GROUPS)
                .build();
    }

    private PinotQueryBuilder shownToTenant(String tenantId, Instant from, Instant to) {
        return new PinotQueryBuilder(auditEventsTable, tenantId)
                .whereTimestampRange(OCCURRED_AT, from, to)
                .whereNotIn(ACTION, AuditAction.NAMES_HIDDEN_FROM_TENANT);
    }

    private PinotQueryBuilder filtered(AuditEventQueryFilter filter) {
        PinotQueryBuilder queryBuilder = shownToTenant(filter.getTenantId(), filter.getOccurredFrom(),
                filter.getOccurredTo())
                .whereIn(ACTOR_TYPE, filter.getActorTypes())
                .whereIn(ACTION, filter.getActions())
                .whereIn(OUTCOME, filter.getOutcomes());
        filterNullable(queryBuilder, ACTOR_ID, filter.getActorIds());
        filterNullable(queryBuilder, TARGET_TYPE, filter.getTargetTypes());
        filterNullable(queryBuilder, TARGET_ID, filter.getTargetIds());
        filterNullable(queryBuilder, DEVICE_ID, filter.getDeviceIds());
        filterNullable(queryBuilder, CORRELATION_ID, filter.getCorrelationId());
        filterNullable(queryBuilder, PARENT_EVENT_ID, filter.getParentEventId());
        filterNullable(queryBuilder, ROOT_EVENT_ID, filter.getRootEventId());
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

    private static void filterNullable(PinotQueryBuilder queryBuilder, String column, String value) {
        if (hasText(value)) {
            queryBuilder.where(isEqual(column, value));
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
        List<String> targetNameConditions = haveWordsStartingWith(List.of(TARGET_NAME), text);
        conditions.addAll(search.isWithoutMingoChatTitles()
                ? notWrittenToMingo(targetNameConditions)
                : targetNameConditions);
        conditions.add(isEqual(ID, text));
        conditions.add(isEqual(CORRELATION_ID, text));
        if (!isEmpty(search.getDeviceIds())) {
            conditions.add(isIn(DEVICE_ID, search.getDeviceIds()));
        }
        return conditions;
    }

    private static List<String> notWrittenToMingo(List<String> conditions) {
        return conditions.stream().map(condition -> "(" + condition + " AND " + NOT_WRITTEN_TO_MINGO + ")").toList();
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
                    .reason(text.apply("reason"))
                    .actorType(text.apply(ACTOR_TYPE))
                    .actorId(text.apply(ACTOR_ID))
                    .actorName(text.apply(ACTOR_NAME))
                    .actorEmail(text.apply(ACTOR_EMAIL))
                    .actorRoles(valuesOf(text.apply("actorRoles")))
                    .onBehalfOfId(text.apply("onBehalfOfId"))
                    .onBehalfOfName(text.apply(ON_BEHALF_OF_NAME))
                    .approverId(text.apply("approverId"))
                    .approverName(text.apply(APPROVER_NAME))
                    .originTool(text.apply("originTool"))
                    .sourceIp(text.apply("sourceIp"))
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
                    .changes(text.apply("changes"))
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
