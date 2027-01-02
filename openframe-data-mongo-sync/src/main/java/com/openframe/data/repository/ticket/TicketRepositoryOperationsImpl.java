package com.openframe.data.repository.ticket;

import com.mongodb.ReadPreference;
import com.openframe.core.exception.InvalidCursorException;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.document.ticket.filter.TicketActivityCriteria;
import com.openframe.data.document.ticket.filter.TicketActivityFilter;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.model.ClientOwnerCriteria;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.TenantAwareRepositorySupport;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.repository.ticket.publishing.TicketAggregateSpec;
import com.openframe.publishing.api.OutboxPublisher;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.BasicQuery;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@ConditionalOnProperty(name = "openframe.tenant-isolation.enabled", havingValue = "true")
public class TicketRepositoryOperationsImpl extends TenantAwareRepositorySupport implements TicketRepositoryOperations {

    private static final String SORT_DESC = "DESC";
    private static final String ID_FIELD = "_id";
    private static final String DEFAULT_SORT_FIELD = "_id";
    private static final String AND_OPERATOR = "$and";
    private static final String NO_SORT_VALUE = "";

    private static final String FIELD_STATUS_ID = "statusId";
    private static final String FIELD_STATUS_KIND = "statusKind";
    private static final String FIELD_TICKET_NUMBER = "ticketNumber";
    private static final String FIELD_ORGANIZATION_ID = "organizationId";
    private static final String FIELD_ASSIGNED_TO = "assignedTo";
    private static final String FIELD_DEVICE_ID = "deviceId";
    private static final String FIELD_CREATION_SOURCE = "creationSource";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_EXTERNAL_SYSTEM = "externalRef.system";
    private static final String FIELD_EXTERNAL_ID = "externalRef.externalId";
    private static final String FIELD_REQUESTER_ACCOUNT_ID = "requester.accountId";
    private static final String FIELD_REQUESTER_PROFILE_ID = "requesterPerson.profileId";
    private static final String FIELD_REQUESTER_NAME = "requesterPerson.name";
    private static final String FIELD_REQUESTER_PHONE = "requesterPerson.phone";
    private static final String FIELD_TITLE = "title";
    private static final String FIELD_DEVICE_HOSTNAME = "deviceHostname";
    private static final String FIELD_ORGANIZATION_NAME = "organizationName";
    private static final String FIELD_ASSIGNED_NAME = "assignedName";
    private static final String FIELD_RESOLVED_BY_ID = "resolvedById";
    private static final String FIELD_RESOLVED_BY_NAME = "resolvedByName";
    private static final String FIELD_CREATED_AT = "createdAt";
    private static final String FIELD_UPDATED_AT = "updatedAt";
    private static final String FIELD_RESOLVED_AT = "resolvedAt";
    private static final String FIELD_ORDER = "order";
    private static final String FIELD_LAST_ACTIVITY_AT = "lastActivityAt";
    private static final String FIELD_AWAITING_CLIENT_SINCE = "awaitingClientSince";
    private static final String FIELD_VERSION = "version";
    private static final String FIELD_DEDUP_KEY = "dedupKey";
    private static final String FIELD_DEDUP_KEY_ACTIVE = "dedupKeyActive";
    private static final String FIELD_REPEAT_COUNT = "repeatCount";
    private static final String FIELD_LAST_REPEAT_AT = "lastRepeatAt";
    private static final String FIELD_LAST_REPEAT_DIGEST = "lastRepeatDigest";
    private static final String FIELD_ESCALATED_BY_USER = "escalatedByUser";
    private static final String FIELD_HAS_PENDING_APPROVAL = "hasPendingApproval";

    private static final String CASE_INSENSITIVE = "i";

    private static final String AGG_COUNT = "count";
    private static final String AGG_RESOLUTION_TIME = "resolutionTime";
    private static final String AGG_AVG_RESOLUTION_TIME = "avgResolutionTime";

    private static final List<String> SORTABLE_FIELDS = List.of(
            ID_FIELD,
            FIELD_TICKET_NUMBER,
            FIELD_STATUS_KIND,
            FIELD_ORGANIZATION_NAME,
            FIELD_ASSIGNED_NAME,
            FIELD_DEVICE_HOSTNAME,
            FIELD_CREATED_AT,
            FIELD_UPDATED_AT,
            FIELD_RESOLVED_AT,
            FIELD_LAST_ACTIVITY_AT,
            FIELD_ORDER
    );

    // Present only while publishing is on: a title written here must reach the projections like a TicketRepository save.
    private final ObjectProvider<OutboxPublisher> outboxPublisher;
    private final ObjectProvider<TicketAggregateSpec> ticketSpec;

    public TicketRepositoryOperationsImpl(TenantAwareMongoTemplate mongoTemplate,
                                          ObjectProvider<OutboxPublisher> outboxPublisher,
                                          ObjectProvider<TicketAggregateSpec> ticketSpec) {
        super(mongoTemplate);
        this.outboxPublisher = outboxPublisher;
        this.ticketSpec = ticketSpec;
    }

    @Override
    public Query buildTicketQuery(TicketQueryFilter filter, String search,
                                   List<String> restrictToTicketIds, ClientOwnerScope ownerScope) {
        Query query = new Query();

        if (filter != null) {
            addCriteriaIfNotEmpty(query, FIELD_TICKET_NUMBER, filter.getTicketNumbers());
            addCriteriaIfNotEmpty(query, FIELD_STATUS_ID, filter.getStatusIds());
            addCriteriaIfNotEmpty(query, FIELD_STATUS_KIND, filter.getStatusKinds());
            addCriteriaIfNotEmpty(query, FIELD_ORGANIZATION_ID, filter.getOrganizationIds());
            applyAssignees(query, filter.getAssigneeIds(), filter.getUnassigned());
            addCriteriaIfNotEmpty(query, FIELD_DEVICE_ID, filter.getDeviceIds());
            addCriteriaIfNotEmpty(query, FIELD_REQUESTER_PROFILE_ID, filter.getRequesterIds());
            addCriteriaIfNotEmpty(query, FIELD_CREATION_SOURCE, filter.getCreationSources());
            addCriteriaIfNotEmpty(query, FIELD_TYPE, typesWithLegacy(filter.getTypes()));
            applyFlag(query, FIELD_ESCALATED_BY_USER, filter.getEscalatedByUser());
            applyFlag(query, FIELD_HAS_PENDING_APPROVAL, filter.getHasPendingApproval());
            applyExternalRef(query, filter);
            Optional.ofNullable(filter.getDedupKey())
                    .ifPresent(dedupKey -> query.addCriteria(Criteria.where(FIELD_DEDUP_KEY).is(dedupKey)));
        }

        applyIdRestriction(query, restrictToTicketIds);

        Optional<Criteria> visibleUnion = applyOwnerScope(query, ownerScope);
        applyCreatedAtRange(query, createdAtFrom(filter, ownerScope), filter == null ? null : filter.getCreatedAtTo());
        Optional<Criteria> activity = activityCriteria(filter);
        Optional<Criteria> updatedFrom = updatedFromCriteria(filter);
        Optional<Criteria> searchText = searchCriteria(search);
        List<Criteria> keyless = Stream.of(visibleUnion, activity, updatedFrom, searchText)
                .flatMap(Optional::stream)
                .toList();
        boolean hasVisibleUnion = visibleUnion.isPresent();
        applyKeylessCriteria(query, keyless, hasVisibleUnion);
        return query;
    }

    private void applyKeylessCriteria(Query query, List<Criteria> keyless, boolean hasVisibleUnion) {
        if (keyless.isEmpty()) {
            return;
        }
        Criteria combined = keyless.size() == 1 && !hasVisibleUnion
                ? keyless.getFirst()
                : new Criteria().andOperator(keyless);
        query.addCriteria(combined);
    }

    private static Instant createdAtFrom(TicketQueryFilter filter, ClientOwnerScope ownerScope) {
        Instant from = filter == null ? null : filter.getCreatedAtFrom();
        Instant cutOff = hasDeviceBranchOnly(ownerScope) ? ownerScope.getOrganizationAssignedAt() : null;
        if (from == null || cutOff == null) {
            return from == null ? cutOff : from;
        }
        return from.isAfter(cutOff) ? from : cutOff;
    }

    // A null snapshot (written before the backfill) stays visible: $in with null matches a missing field too.
    // The owner/email $or is wrapped in $and because the search clause already owns the top-level $or key.
    private Optional<Criteria> applyOwnerScope(Query query, ClientOwnerScope ownerScope) {
        if (ownerScope == null) {
            return Optional.empty();
        }
        if (hasDeviceBranchOnly(ownerScope)) {
            Criteria ownerCriteria = ownerCriteria(ownerScope);
            query.addCriteria(ownerCriteria);
            return Optional.empty();
        }
        List<Criteria> visibleBranches = visibleBranches(ownerScope);
        Criteria visibleUnion = new Criteria().orOperator(visibleBranches);
        return Optional.of(visibleUnion);
    }

    private static boolean hasDeviceBranchOnly(ClientOwnerScope ownerScope) {
        return ownerScope != null
                && ownerScope.getRequesterAccountIds().isEmpty()
                && !ClientOwnerCriteria.hasPersonBranch(ownerScope);
    }

    private static Criteria ownerCriteria(ClientOwnerScope ownerScope) {
        return ClientOwnerCriteria.deviceBranch(ownerScope);
    }

    private static List<Criteria> visibleBranches(ClientOwnerScope ownerScope) {
        List<Criteria> branches = new ArrayList<>();
        if (ClientOwnerCriteria.hasPersonBranch(ownerScope)) {
            Criteria personBranch = ClientOwnerCriteria.personBranch(ownerScope);
            branches.add(personBranch);
        }
        Criteria deviceBranch = ClientOwnerCriteria.deviceBranchSinceAssignment(ownerScope);
        branches.add(deviceBranch);
        Set<String> requesterAccountIds = ownerScope.getRequesterAccountIds();
        if (!requesterAccountIds.isEmpty()) {
            Criteria emailBranch = linkedRequesterEmailCriteria(requesterAccountIds);
            branches.add(emailBranch);
        }
        return branches;
    }

    private static Criteria linkedRequesterEmailCriteria(Set<String> requesterAccountIds) {
        return Criteria.where(FIELD_CREATION_SOURCE).is(TicketCreationSource.EMAIL)
                .and(FIELD_REQUESTER_ACCOUNT_ID).in(requesterAccountIds);
    }


    // Messages stamp only lastActivityAt (updatedAt means "the ticket itself changed"), so either one counts.
    private static Optional<Criteria> updatedFromCriteria(TicketQueryFilter filter) {
        Instant from = filter == null ? null : filter.getUpdatedFrom();
        if (from == null) {
            return Optional.empty();
        }
        return Optional.of(new Criteria().orOperator(
                Criteria.where(FIELD_UPDATED_AT).gte(from),
                Criteria.where(FIELD_LAST_ACTIVITY_AT).gte(from)));
    }

    private void applyExternalRef(Query query, TicketQueryFilter filter) {
        if (hasExternalRef(filter)) {
            query.addCriteria(Criteria.where(FIELD_EXTERNAL_SYSTEM).is(filter.getExternalSystem())
                    .and(FIELD_EXTERNAL_ID).is(filter.getExternalId()));
        }
    }

    private static boolean hasExternalRef(TicketQueryFilter filter) {
        return filter.getExternalSystem() != null && filter.getExternalId() != null;
    }

    // Inactivity auto-escalations and older tickets carry no value, and the field means false then.
    // A false filter also keeps tickets that never carried the flag.
    private void applyFlag(Query query, String field, Boolean wanted) {
        if (wanted == null) {
            return;
        }
        Criteria criteria = wanted
                ? Criteria.where(field).is(true)
                : Criteria.where(field).ne(true);
        query.addCriteria(criteria);
    }

    private Optional<Criteria> searchCriteria(String search) {
        if (!hasText(search)) {
            return Optional.empty();
        }
        String searchTrimmed = search.trim();
        List<Criteria> alternatives = buildTextAlternatives(searchTrimmed);
        Optional<Integer> ticketNumber = parseTicketNumber(searchTrimmed);
        ticketNumber.map(number -> Criteria.where(FIELD_TICKET_NUMBER).is(number))
                .ifPresent(alternatives::add);

        Criteria searchCriteria = new Criteria().orOperator(alternatives);
        return Optional.of(searchCriteria);
    }

    private List<Criteria> buildTextAlternatives(String searchTrimmed) {
        String quoted = Pattern.quote(searchTrimmed);
        List<Criteria> alternatives = new ArrayList<>();
        alternatives.add(Criteria.where(FIELD_TITLE).regex(quoted, CASE_INSENSITIVE));
        alternatives.add(Criteria.where(FIELD_DEVICE_HOSTNAME).regex(quoted, CASE_INSENSITIVE));
        alternatives.add(Criteria.where(FIELD_ORGANIZATION_NAME).regex(quoted, CASE_INSENSITIVE));
        alternatives.add(Criteria.where(FIELD_ASSIGNED_NAME).regex(quoted, CASE_INSENSITIVE));
        return alternatives;
    }

    private Optional<Integer> parseTicketNumber(String searchTrimmed) {
        if (!hasOnlyDigits(searchTrimmed)) {
            return Optional.empty();
        }
        try {
            Integer ticketNumber = Integer.valueOf(searchTrimmed);
            return Optional.of(ticketNumber);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private boolean hasOnlyDigits(String value) {
        if (value.isEmpty()) {
            return false;
        }
        return value.chars().allMatch(Character::isDigit);
    }

    // Tickets stored before the type existed carry no value and are support requests.
    private static List<TicketType> typesWithLegacy(List<TicketType> types) {
        if (!hasSupportRequestType(types)) {
            return types;
        }
        List<TicketType> withLegacy = new ArrayList<>(types);
        withLegacy.add(null);
        return withLegacy;
    }

    private static boolean hasSupportRequestType(List<TicketType> types) {
        return types != null && types.contains(TicketType.SUPPORT_REQUEST);
    }

    /**
     * Keeps tickets assigned to one of {@code assigneeIds} and, when {@code unassigned} is true, those with no assignee
     * too: $in with null matches a stored null and a missing field alike.
     */
    private void applyAssignees(Query query, List<String> assigneeIds, Boolean unassigned) {
        if (!Boolean.TRUE.equals(unassigned)) {
            addCriteriaIfNotEmpty(query, FIELD_ASSIGNED_TO, assigneeIds);
            return;
        }
        List<String> assigneesOrNone = new ArrayList<>();
        assigneesOrNone.add(null);
        if (assigneeIds != null) {
            assigneesOrNone.addAll(assigneeIds);
        }
        query.addCriteria(Criteria.where(FIELD_ASSIGNED_TO).in(assigneesOrNone));
    }

    private void addCriteriaIfNotEmpty(Query query, String field, List<?> values) {
        if (values != null && !values.isEmpty()) {
            query.addCriteria(Criteria.where(field).in(values));
        }
    }

    private void applyCreatedAtRange(Query query, Instant from, Instant to) {
        if (from == null && to == null) {
            return;
        }
        Criteria criteria = Criteria.where(FIELD_CREATED_AT);
        if (from != null) {
            criteria = criteria.gte(from);
        }
        if (to != null) {
            criteria = criteria.lt(to);
        }
        query.addCriteria(criteria);
    }

    private Optional<Criteria> activityCriteria(TicketQueryFilter filter) {
        TicketActivityCriteria activity = filter == null ? null : filter.getActivity();
        if (activity == null || activity.isEmpty()) {
            return Optional.empty();
        }
        List<Criteria> clauses = new ArrayList<>();
        if (activity.has(TicketActivityFilter.STALE)) {
            clauses.addAll(thresholdClauses(activity, true));
        }
        if (activity.has(TicketActivityFilter.ACTIVE)) {
            clauses.addAll(thresholdClauses(activity, false));
        }
        if (activity.has(TicketActivityFilter.AWAITING_EXTERNAL)) {
            clauses.add(Criteria.where(FIELD_AWAITING_CLIENT_SINCE).ne(null));
        }
        if (clauses.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Criteria().orOperator(clauses.toArray(new Criteria[0])));
    }

    private List<Criteria> thresholdClauses(TicketActivityCriteria activity, boolean stale) {
        List<Criteria> clauses = new ArrayList<>();
        Map<String, Instant> byStatus = activity.staleCutoffByStatusId();

        if (byStatus != null && !byStatus.isEmpty()) {
            Map<Instant, List<String>> statusesByCutoff = new LinkedHashMap<>();
            byStatus.forEach((statusId, cutoff) ->
                    statusesByCutoff.computeIfAbsent(cutoff, key -> new ArrayList<>()).add(statusId));
            statusesByCutoff.forEach((cutoff, statusIds) -> clauses.add(new Criteria().andOperator(
                    Criteria.where(FIELD_STATUS_ID).in(statusIds),
                    activityCutoffCriteria(cutoff, stale))));
        }

        Instant fallback = activity.defaultStaleCutoff();
        if (fallback != null) {
            Criteria unmappedStatus = byStatus == null || byStatus.isEmpty()
                    ? new Criteria()
                    : Criteria.where(FIELD_STATUS_ID).nin(byStatus.keySet());
            clauses.add(new Criteria().andOperator(unmappedStatus, activityCutoffCriteria(fallback, stale)));
        }
        return clauses;
    }

    private Criteria activityCutoffCriteria(Instant cutoff, boolean stale) {
        Criteria onActivity = stale
                ? Criteria.where(FIELD_LAST_ACTIVITY_AT).lt(cutoff)
                : Criteria.where(FIELD_LAST_ACTIVITY_AT).gte(cutoff);
        Criteria onCreatedAt = new Criteria().andOperator(
                Criteria.where(FIELD_LAST_ACTIVITY_AT).is(null),
                stale ? Criteria.where(FIELD_CREATED_AT).lt(cutoff) : Criteria.where(FIELD_CREATED_AT).gte(cutoff));
        return new Criteria().orOperator(onActivity, onCreatedAt);
    }

    @Override
    public List<Ticket> findTicketsWithCursor(Query query, CursorPosition position, boolean backward, int limit,
                                              String sortField, String sortDirection) {
        Sort.Direction direction = directionOf(sortDirection);
        boolean fetchDescending = direction.isDescending() != backward;
        Query pageQuery = keysetAnchor(position, sortField, direction)
                .map(anchor -> keysetCriteria(anchor, fetchDescending))
                .map(pastAnchor -> withCursorBound(query, pastAnchor))
                .orElse(query);
        Sort sort = sortWithIdTieBreak(sortField, fetchDescending);
        pageQuery.limit(limit);
        pageQuery.with(sort);

        return mongoTemplate.find(pageQuery, Ticket.class);
    }

    @Override
    public KeysetCursor keysetCursor(Ticket ticket, String sortField, String sortDirection) {
        Sort.Direction direction = directionOf(sortDirection);
        return keysetOf(ticket, sortField, direction);
    }

    private static Sort.Direction directionOf(String sortDirection) {
        return SORT_DESC.equalsIgnoreCase(sortDirection) ? Sort.Direction.DESC : Sort.Direction.ASC;
    }

    private static Sort sortWithIdTieBreak(String sortField, boolean fetchDescending) {
        Sort.Direction fetchDirection = fetchDescending ? Sort.Direction.DESC : Sort.Direction.ASC;
        Sort byId = Sort.by(fetchDirection, ID_FIELD);
        if (ID_FIELD.equals(sortField)) {
            return byId;
        }
        return Sort.by(fetchDirection, sortField).and(byId);
    }

    // Not addCriteria: a second criterion per key ('_id' from tags, '$or' from search) throws.
    private Query withCursorBound(Query base, Criteria cursorCriteria) {
        Document baseQuery = base.getQueryObject();
        Document merged = new Document(baseQuery);
        List<Object> conjuncts = new ArrayList<>();
        Object existing = merged.get(AND_OPERATOR);
        if (existing instanceof List<?> existingConjuncts) {
            conjuncts.addAll(existingConjuncts);
        }
        Document cursorBound = cursorCriteria.getCriteriaObject();
        conjuncts.add(cursorBound);
        merged.put(AND_OPERATOR, conjuncts);
        Document fields = base.getFieldsObject();
        return new BasicQuery(merged, fields);
    }

    private Optional<KeysetCursor> keysetAnchor(CursorPosition position, String sortField, Sort.Direction direction) {
        return switch (position) {
            case CursorPosition.None _ -> Optional.empty();
            case KeysetCursor keyset -> {
                keyset.requireSort(sortField, direction);
                yield Optional.of(keyset);
            }
            case CursorPosition.RowId rowId -> {
                KeysetCursor anchor = rowAnchor(rowId.id(), sortField, direction);
                yield Optional.of(anchor);
            }
            case CursorPosition.Unrecognised _ -> throw new InvalidCursorException();
        };
    }

    private KeysetCursor rowAnchor(String rowId, String sortField, Sort.Direction direction) {
        if (ID_FIELD.equals(sortField)) {
            return idAnchor(rowId, direction);
        }
        return cursorRow(rowId)
                .map(row -> keysetOf(row, sortField, direction))
                .orElseGet(() -> missingRowAnchor(rowId, sortField, direction));
    }

    private static KeysetCursor idAnchor(String rowId, Sort.Direction direction) {
        return new KeysetCursor(ID_FIELD, direction, NO_SORT_VALUE, rowId);
    }

    private static KeysetCursor missingRowAnchor(String rowId, String sortField, Sort.Direction direction) {
        if (FIELD_CREATED_AT.equals(sortField)) {
            return idAnchor(rowId, direction);
        }
        throw new InvalidCursorException();
    }

    private Optional<Ticket> cursorRow(String rowId) {
        ObjectId id = cursorObjectId(rowId);
        Criteria byId = Criteria.where(ID_FIELD).is(id);
        Query query = new Query(byId);
        Ticket row = mongoTemplate.findOne(query, Ticket.class);
        return Optional.ofNullable(row);
    }

    private static KeysetCursor keysetOf(Ticket ticket, String sortField, Sort.Direction direction) {
        String id = ticket.getId();
        return switch (sortField) {
            case FIELD_TICKET_NUMBER -> {
                String ticketNumber = Objects.toString(ticket.getTicketNumber(), NO_SORT_VALUE);
                yield new KeysetCursor(sortField, direction, ticketNumber, id);
            }
            case FIELD_STATUS_KIND -> {
                String statusKind = ticket.getStatusKind() != null ? ticket.getStatusKind().name() : null;
                yield KeysetCursor.ofString(sortField, direction, statusKind, id);
            }
            case FIELD_ORGANIZATION_NAME -> KeysetCursor.ofString(sortField, direction, ticket.getOrganizationName(), id);
            case FIELD_ASSIGNED_NAME -> KeysetCursor.ofString(sortField, direction, ticket.getAssignedName(), id);
            case FIELD_DEVICE_HOSTNAME -> KeysetCursor.ofString(sortField, direction, ticket.getDeviceHostname(), id);
            case FIELD_ORDER -> KeysetCursor.ofString(sortField, direction, ticket.getOrder(), id);
            case FIELD_CREATED_AT -> KeysetCursor.ofInstant(sortField, direction, ticket.getCreatedAt(), id);
            case FIELD_UPDATED_AT -> KeysetCursor.ofInstant(sortField, direction, ticket.getUpdatedAt(), id);
            case FIELD_RESOLVED_AT -> KeysetCursor.ofInstant(sortField, direction, ticket.getResolvedAt(), id);
            case FIELD_LAST_ACTIVITY_AT -> KeysetCursor.ofInstant(sortField, direction, ticket.getLastActivityAt(), id);
            default -> new KeysetCursor(sortField, direction, NO_SORT_VALUE, id);
        };
    }

    private static Criteria keysetCriteria(KeysetCursor cursor, boolean fetchDescending) {
        String sortField = cursor.sortField();
        ObjectId cursorId = cursorObjectId(cursor.id());
        if (ID_FIELD.equals(sortField)) {
            Criteria id = Criteria.where(ID_FIELD);
            return pastId(id, cursorId, fetchDescending);
        }
        Object sortValue = sortValue(cursor, sortField);
        if (sortValue == null) {
            return nullGroupKeyset(sortField, cursorId, fetchDescending);
        }
        return valueKeyset(sortField, sortValue, cursorId, fetchDescending);
    }

    private static Object sortValue(KeysetCursor cursor, String sortField) {
        return switch (sortField) {
            case FIELD_TICKET_NUMBER -> ticketNumberValue(cursor);
            case FIELD_CREATED_AT, FIELD_UPDATED_AT, FIELD_RESOLVED_AT, FIELD_LAST_ACTIVITY_AT -> cursor.instantValue();
            default -> cursor.stringValue();
        };
    }

    private static Integer ticketNumberValue(KeysetCursor cursor) {
        if (cursor.hasNullValue()) {
            return null;
        }
        try {
            return Integer.valueOf(cursor.rawValue());
        } catch (NumberFormatException e) {
            throw new InvalidCursorException(e);
        }
    }

    private static Criteria nullGroupKeyset(String sortField, ObjectId cursorId, boolean fetchDescending) {
        Criteria idInsideNullGroup = Criteria.where(sortField).is(null).and(ID_FIELD);
        Criteria restOfNullGroup = pastId(idInsideNullGroup, cursorId, fetchDescending);
        if (fetchDescending) {
            return restOfNullGroup;
        }
        Criteria everyValue = Criteria.where(sortField).ne(null);
        return new Criteria().orOperator(restOfNullGroup, everyValue);
    }

    private static Criteria valueKeyset(String sortField, Object sortValue, ObjectId cursorId, boolean fetchDescending) {
        Criteria value = Criteria.where(sortField);
        Criteria pastValue = fetchDescending ? value.lt(sortValue) : value.gt(sortValue);
        Criteria idInsideSameValue = Criteria.where(sortField).is(sortValue).and(ID_FIELD);
        Criteria sameValuePastId = pastId(idInsideSameValue, cursorId, fetchDescending);
        if (fetchDescending) {
            Criteria nullGroup = Criteria.where(sortField).is(null);
            return new Criteria().orOperator(pastValue, sameValuePastId, nullGroup);
        }
        return new Criteria().orOperator(pastValue, sameValuePastId);
    }

    private static Criteria pastId(Criteria id, ObjectId cursorId, boolean fetchDescending) {
        return fetchDescending ? id.lt(cursorId) : id.gt(cursorId);
    }

    private static ObjectId cursorObjectId(String value) {
        if (!ObjectId.isValid(value)) {
            throw new InvalidCursorException();
        }
        return new ObjectId(value);
    }

    @Override
    public long countTickets(Query query) {
        return mongoTemplate.count(query, Ticket.class);
    }

    @Override
    public Map<TicketStatusKind, Long> countTicketsByStatusKind() {
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(tenantCriteria()),
                Aggregation.group(FIELD_STATUS_KIND).count().as(AGG_COUNT),
                Aggregation.project(AGG_COUNT).and(ID_FIELD).as(FIELD_STATUS_KIND)
        );

        AggregationResults<Document> results = mongoTemplate.aggregate(
                aggregation, Ticket.class, Document.class);

        Map<TicketStatusKind, Long> kindCounts = new EnumMap<>(TicketStatusKind.class);
        for (Document doc : results.getMappedResults()) {
            String kindStr = doc.getString(FIELD_STATUS_KIND);
            if (kindStr != null) {
                try {
                    TicketStatusKind kind = TicketStatusKind.valueOf(kindStr);
                    kindCounts.put(kind, doc.getInteger(AGG_COUNT).longValue());
                } catch (IllegalArgumentException e) {
                    log.warn("Unknown ticket status kind: {}", kindStr);
                }
            }
        }

        return kindCounts;
    }

    @Override
    public Map<String, Long> countTicketsByStatusId() {
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(tenantCriteria()),
                Aggregation.group(FIELD_STATUS_ID).count().as(AGG_COUNT),
                Aggregation.project(AGG_COUNT).and(ID_FIELD).as(FIELD_STATUS_ID)
        );

        AggregationResults<Document> results = mongoTemplate.aggregate(
                aggregation, Ticket.class, Document.class);

        Map<String, Long> statusCounts = new HashMap<>();
        for (Document doc : results.getMappedResults()) {
            String statusId = doc.getString(FIELD_STATUS_ID);
            if (statusId != null) {
                statusCounts.put(statusId, doc.getInteger(AGG_COUNT).longValue());
            }
        }

        return statusCounts;
    }

    @Override
    public long getTotalCount() {
        return mongoTemplate.count(new Query(tenantCriteria()), Ticket.class);
    }

    @Override
    public Optional<Long> getAverageResolutionTimeMs() {
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(tenantCriteria()
                        .and(FIELD_RESOLVED_AT).ne(null)
                        .and(FIELD_CREATED_AT).ne(null)),
                Aggregation.project()
                        .andExpression(FIELD_RESOLVED_AT + " - " + FIELD_CREATED_AT).as(AGG_RESOLUTION_TIME),
                Aggregation.group().avg(AGG_RESOLUTION_TIME).as(AGG_AVG_RESOLUTION_TIME)
        );

        AggregationResults<Document> results = mongoTemplate.aggregate(
                aggregation, Ticket.class, Document.class);

        Document result = results.getUniqueMappedResult();
        if (result != null && result.get(AGG_AVG_RESOLUTION_TIME) != null) {
            Number avg = (Number) result.get(AGG_AVG_RESOLUTION_TIME);
            return Optional.of(avg.longValue());
        }

        return Optional.empty();
    }

    @Override
    public List<Ticket> findAuditFieldsByStatusId(String statusId) {
        Query query = new Query(Criteria.where(FIELD_STATUS_ID).is(statusId))
                .withReadPreference(ReadPreference.primary());
        query.fields().include(FIELD_TITLE, FIELD_TICKET_NUMBER, FIELD_ORGANIZATION_ID, FIELD_DEVICE_ID, FIELD_STATUS_ID,
                FIELD_STATUS_KIND);
        return mongoTemplate.find(query, Ticket.class);
    }

    @Override
    public int reassignTicketsToStatus(String fromStatusId, String toStatusId, TicketStatusKind toKind) {
        Query query = new Query(Criteria.where(FIELD_STATUS_ID).is(fromStatusId));
        long modifiedCount = mongoTemplate.updateMulti(query, statusUpdate(toStatusId, toKind), Ticket.class)
                .getModifiedCount();
        log.info("Reassigned {} tickets to statusId {} (kind {})", modifiedCount, toStatusId, toKind);
        return (int) modifiedCount;
    }

    @Override
    public Optional<Ticket> moveFromStatus(String ticketId, String fromStatusId, String toStatusId,
                                           TicketStatusKind toKind) {
        Query query = new Query(Criteria.where(ID_FIELD).is(ticketId).and(FIELD_STATUS_ID).is(fromStatusId));
        query.fields().include(FIELD_TITLE, FIELD_TICKET_NUMBER, FIELD_ORGANIZATION_ID, FIELD_DEVICE_ID, FIELD_STATUS_ID,
                FIELD_STATUS_KIND);
        return Optional.ofNullable(mongoTemplate.findAndModify(query, statusUpdate(toStatusId, toKind), Ticket.class));
    }

    private static Update statusUpdate(String toStatusId, TicketStatusKind toKind) {
        return new Update()
                .set(FIELD_STATUS_ID, toStatusId)
                .set(FIELD_STATUS_KIND, toKind)
                .set(FIELD_UPDATED_AT, Instant.now());
    }

    @Override
    public void updatePendingApproval(String ticketId, boolean pending) {
        Query query = new Query(Criteria.where(ID_FIELD).is(ticketId));
        // $inc by 0 keeps the version: the flag is derived on every save, so it must not make a concurrent save of the ticket conflict.
        Update update = new Update().set(FIELD_HAS_PENDING_APPROVAL, pending).inc(FIELD_VERSION, 0);
        mongoTemplate.updateFirst(query, update, Ticket.class);
    }

    @Override
    public void updateTitle(String ticketId, String title) {
        Query query = new Query(Criteria.where(ID_FIELD).is(ticketId));
        Update update = new Update()
                .set(FIELD_TITLE, title)
                .set(FIELD_UPDATED_AT, Instant.now());

        FindAndModifyOptions returnNew = FindAndModifyOptions.options().returnNew(true);
        Supplier<Ticket> write = () -> mongoTemplate.findAndModify(query, update, returnNew, Ticket.class);
        OutboxPublisher publisher = outboxPublisher.getIfAvailable();
        TicketAggregateSpec spec = ticketSpec.getIfAvailable();
        if (publisher == null || spec == null) {
            write.get();
            return;
        }
        try {
            publisher.publishChanged(spec, write);
        } catch (OptimisticLockingFailureException conflict) {
            // A ticket save committed during the transaction; the title is a plain $set, so writing it again is safe.
            log.info("Title write of ticket {} met a concurrent save, writing it again", ticketId);
            publisher.publishChanged(spec, write);
        }
    }

    @Override
    public long updateAssignedName(String assignedTo, String assignedName) {
        return updateCopiedField(FIELD_ASSIGNED_TO, assignedTo, FIELD_ASSIGNED_NAME, assignedName);
    }

    @Override
    public long updateResolvedByName(String resolvedById, String resolvedByName) {
        return updateCopiedField(FIELD_RESOLVED_BY_ID, resolvedById, FIELD_RESOLVED_BY_NAME, resolvedByName);
    }

    @Override
    public long updateOrganizationName(String organizationId, String organizationName) {
        return updateCopiedField(FIELD_ORGANIZATION_ID, organizationId, FIELD_ORGANIZATION_NAME, organizationName);
    }

    @Override
    public long updateDeviceHostname(String deviceId, String deviceHostname) {
        return updateCopiedField(FIELD_DEVICE_ID, deviceId, FIELD_DEVICE_HOSTNAME, deviceHostname);
    }

    @Override
    public long moveRequester(Collection<String> fromProfileIds, String toProfileId) {
        Update moved = new Update().set(FIELD_REQUESTER_PROFILE_ID, toProfileId);
        return updateTicketsOfRequesters(fromProfileIds, moved);
    }

    @Override
    public long keepRemovedRequester(Collection<String> profileIds, String name, String phone) {
        Update kept = new Update().set(FIELD_REQUESTER_NAME, name);
        if (phone == null) {
            kept.unset(FIELD_REQUESTER_PHONE);
        } else {
            kept.set(FIELD_REQUESTER_PHONE, phone);
        }
        return updateTicketsOfRequesters(profileIds, kept);
    }

    @Override
    public long moveOwnerPerson(Collection<String> fromProfileIds, String toProfileId) {
        if (fromProfileIds == null || fromProfileIds.isEmpty()) {
            return 0;
        }
        Criteria ofOwnerPersons = Criteria.where(ClientOwnerCriteria.OWNER_PERSON_ID).in(fromProfileIds);
        Query ofOwners = new Query(ofOwnerPersons);
        Update moved = new Update().set(ClientOwnerCriteria.OWNER_PERSON_ID, toProfileId);
        return mongoTemplate.updateMulti(ofOwners, moved, Ticket.class).getModifiedCount();
    }

    @Override
    public long countByRequesters(Collection<String> profileIds) {
        Query ofRequesters = ticketsOfRequesters(profileIds);
        return mongoTemplate.count(ofRequesters, Ticket.class);
    }

    private long updateTicketsOfRequesters(Collection<String> profileIds, Update update) {
        Query ofRequesters = ticketsOfRequesters(profileIds);
        return mongoTemplate.updateMulti(ofRequesters, update, Ticket.class).getModifiedCount();
    }

    private static Query ticketsOfRequesters(Collection<String> profileIds) {
        Criteria ofRequesters = Criteria.where(FIELD_REQUESTER_PROFILE_ID).in(profileIds);
        return new Query(ofRequesters);
    }

    // Passing Ticket.class makes Spring add $inc on @Version, so a stale copy of a renamed ticket fails to save.
    private long updateCopiedField(String sourceField, String sourceId, String copyField, String value) {
        Criteria outdatedCopies = Criteria.where(sourceField).is(sourceId).and(copyField).ne(value);
        Query query = new Query(outdatedCopies);
        Update update = new Update().set(copyField, value);
        return mongoTemplate.updateMulti(query, update, Ticket.class).getModifiedCount();
    }

    /**
     * Stamps activity with a targeted update. Never a full save: the document carries
     * {@code @LastModifiedDate updatedAt}, which clients read as "the status moved", and saving the
     * whole ticket on every message would silently redefine that field.
     */
    @Override
    public Optional<Ticket> updateLastActivityAt(String ticketId, Instant lastActivityAt) {
        Query query = new Query(Criteria.where(ID_FIELD).is(ticketId));
        Update update = new Update().set(FIELD_LAST_ACTIVITY_AT, lastActivityAt);
        return stamp(query, update);
    }

    /**
     * Stamps activity and marks the ticket as waiting on the client in one write.
     * {@code awaitingSince} of null clears the wait — the client has answered.
     */
    @Override
    public Optional<Ticket> updateActivityAndAwaiting(String ticketId, Instant lastActivityAt, Instant awaitingSince) {
        Query query = new Query(Criteria.where(ID_FIELD).is(ticketId));
        Update update = new Update().set(FIELD_LAST_ACTIVITY_AT, lastActivityAt);
        if (awaitingSince == null) {
            update.unset(FIELD_AWAITING_CLIENT_SINCE);
        } else {
            update.set(FIELD_AWAITING_CLIENT_SINCE, awaitingSince);
        }
        return stamp(query, update);
    }

    private Optional<Ticket> stamp(Query query, Update update) {
        // $inc by 0 stops Spring from adding its own +1, so a chat message never conflicts with a user edit.
        update.inc(FIELD_VERSION, 0);
        FindAndModifyOptions options = FindAndModifyOptions.options().returnNew(true);
        return Optional.ofNullable(mongoTemplate.findAndModify(query, update, options, Ticket.class));
    }

    // Like a chat message, a repeat keeps the version, so an alert storm never makes a technician's save conflict.
    @Override
    public Optional<Ticket> recordRepeat(String dedupKey, Instant at) {
        Update update = new Update()
                .inc(FIELD_REPEAT_COUNT, 1)
                .set(FIELD_LAST_REPEAT_AT, at)
                .set(FIELD_LAST_ACTIVITY_AT, at);
        return stamp(new Query(openDedupKeyHolder(dedupKey)), update);
    }

    @Override
    public boolean isDedupKeyHeldByAnotherOpenTicket(String dedupKey, String ticketId) {
        return mongoTemplate.exists(new Query(openDedupKeyHolder(dedupKey).and(ID_FIELD).ne(ticketId)), Ticket.class);
    }

    @Override
    public boolean updateLastRepeatDigest(String ticketId, String expectedDigest, String digest) {
        Query query = new Query(Criteria.where(ID_FIELD).is(ticketId).and(FIELD_LAST_REPEAT_DIGEST).is(expectedDigest));
        Update update = new Update().set(FIELD_LAST_REPEAT_DIGEST, digest).inc(FIELD_VERSION, 0);
        return mongoTemplate.updateFirst(query, update, Ticket.class).getModifiedCount() == 1;
    }

    // The tickets the tenant_open_dedup_key index covers.
    private static Criteria openDedupKeyHolder(String dedupKey) {
        return Criteria.where(FIELD_DEDUP_KEY).is(dedupKey)
                .and(FIELD_DEDUP_KEY_ACTIVE).is(true)
                .and(FIELD_STATUS_KIND).in(TicketStatusKind.OPEN_KINDS);
    }

    @Override
    public boolean isSortableField(String field) {
        return field != null && SORTABLE_FIELDS.contains(field.trim());
    }

    @Override
    public String getDefaultSortField() {
        return DEFAULT_SORT_FIELD;
    }
}
