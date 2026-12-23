package com.openframe.data.repository.rmm;

import com.openframe.core.exception.InvalidCursorException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptMachineAssigned;
import com.openframe.data.document.rmm.schedule.ScheduleScriptTrigger;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.document.rmm.filter.ScriptScheduleQueryFilter;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * MongoTemplate-backed implementation of {@link CustomScriptScheduleRepository}.
 *
 * <p>Cursor pagination is a keyset over the active sort: plain {@code _id} when sorting by
 * {@code _id} (the default, descending), otherwise a compound {@code (sortField, _id)}
 * cursor — required because sort values repeat (many schedules share a {@code repeat}
 * interval) and an {@code _id}-only cursor would skip and duplicate rows across a tie
 * boundary. The comparison is flipped when paginating backward. All queries are
 * tenant-scoped. An invalid cursor is rejected with {@link InvalidCursorException}.
 */
@Repository
@RequiredArgsConstructor
public class CustomScriptScheduleRepositoryImpl implements CustomScriptScheduleRepository {

    private static final String FIELD_ID = "_id";
    private static final String FIELD_TENANT_ID = "tenantId";
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_SUPPORTED_PLATFORMS = "supportedPlatforms";
    private static final String FIELD_START_AT = "startAt";
    private static final String FIELD_CREATED_BY = "createdBy";
    private static final String FIELD_COUNT = "count";
    private static final String FIELD_REPEAT = "repeat";
    private static final String FIELD_DEVICE_COUNT = "deviceCount";
    private static final String FIELD_SCRIPT_SCHEDULE_ID = "scriptScheduleId";
    private static final String FIELD_MACHINE_ID = "machineId";
    private static final String FIELD_TRIGGER = "trigger";
    private static final String FIELD_TRIGGER_BUCKET = "_triggerBucket";
    private static final ScheduleScriptTrigger TRIGGER_LAST = ScheduleScriptTrigger.DEVICE_ONLINE;
    private static final String ASSIGNMENTS_COLLECTION = "script_schedules_machines_assigned";
    private static final String LOOKUP_ALIAS = "assignments";
    private static final String CURSOR_SEPARATOR = "|";

    private static final Set<String> SORTABLE_FIELDS =
            Set.of(FIELD_ID, FIELD_NAME, FIELD_START_AT, FIELD_REPEAT, FIELD_DEVICE_COUNT);

    private final MongoTemplate mongoTemplate;

    @Override
    public List<ScheduleScript> findPageForTenant(String tenantId,
                                                  ScriptScheduleQueryFilter filter,
                                                  String search,
                                                  String sortField,
                                                  Sort.Direction sortDirection,
                                                  String cursor,
                                                  boolean backward,
                                                  int limit) {
        Sort.Direction effectiveDir = backward ? flip(sortDirection) : sortDirection;

        if (FIELD_DEVICE_COUNT.equals(sortField)) {
            return findPageAggregatedByDeviceCount(tenantId, filter, search, effectiveDir, cursor, limit);
        }
        if (FIELD_START_AT.equals(sortField)) {
            return findPageAggregatedByStartAtTriggerLast(tenantId, filter, search, effectiveDir, backward, cursor, limit);
        }

        Criteria criteria = buildBaseCriteria(tenantId, filter, search);
        applyCursor(criteria, cursor, effectiveDir, sortField);

        Query query = new Query(criteria)
                .with(sortWithIdTiebreaker(effectiveDir, sortField))
                .limit(limit);

        return mongoTemplate.find(query, ScheduleScript.class);
    }

    private List<ScheduleScript> findPageAggregatedByDeviceCount(String tenantId,
                                                                 ScriptScheduleQueryFilter filter,
                                                                 String search,
                                                                 Sort.Direction effectiveDir,
                                                                 String cursor,
                                                                 int limit) {
        List<AggregationOperation> ops = new ArrayList<>();
        ops.add(Aggregation.match(buildBaseCriteria(tenantId, filter, search)));
        ops.add(deviceCountLookupStage(hiddenAssignedMachineIds(tenantId)));
        ops.add(deviceCountAddFieldsStage());
        appendDeviceCountCursor(ops, cursor, effectiveDir);
        ops.add(Aggregation.sort(Sort.by(
                new Sort.Order(effectiveDir, FIELD_DEVICE_COUNT),
                new Sort.Order(effectiveDir, FIELD_ID))));
        ops.add(Aggregation.limit(limit));

        AggregationResults<Document> results =
                mongoTemplate.aggregate(Aggregation.newAggregation(ops), "script_schedules", Document.class);
        return results.getMappedResults().stream().map(this::toSchedule).toList();
    }

    /**
     * Assigned devices the caller cannot see. The {@code $lookup} below runs on the assignments, which carry no
     * customer, so for a caller limited to some customers the count (and the cursor that holds it) would include
     * other customers' devices (review: script-schedule counts). The machines are read through the customer filter;
     * for a caller who is not limited nothing is hidden and the pipeline is unchanged, assignments of removed devices
     * included.
     */
    private List<String> hiddenAssignedMachineIds(String tenantId) {
        if (!(mongoTemplate instanceof TenantAwareMongoTemplate scoped) || !scoped.limitsCustomers()) {
            return List.of();
        }
        Query assigned = new Query(Criteria.where(FIELD_TENANT_ID).is(tenantId));
        List<String> assignedIds = mongoTemplate.findDistinct(assigned, FIELD_MACHINE_ID, ASSIGNMENTS_COLLECTION, String.class);
        if (assignedIds.isEmpty()) {
            return List.of();
        }
        Set<String> visible = Set.copyOf(mongoTemplate.findDistinct(
                new Query(Criteria.where(FIELD_MACHINE_ID).in(assignedIds)), FIELD_MACHINE_ID, Machine.class, String.class));
        return assignedIds.stream().filter(machineId -> !visible.contains(machineId)).toList();
    }

    private static AggregationOperation deviceCountLookupStage(List<String> hiddenMachineIds) {
        List<Document> conditions = new ArrayList<>(List.of(
                new Document("$eq", List.of("$" + FIELD_TENANT_ID, "$$tenId")),
                new Document("$eq", List.of("$" + FIELD_SCRIPT_SCHEDULE_ID, "$$schedId"))));
        if (!hiddenMachineIds.isEmpty()) {
            conditions.add(new Document("$not", List.of(new Document("$in", List.of("$" + FIELD_MACHINE_ID, hiddenMachineIds)))));
        }
        Document lookup = new Document("$lookup", new Document()
                .append("from", ASSIGNMENTS_COLLECTION)
                .append("let", new Document("schedId", new Document("$toString", "$" + FIELD_ID))
                        .append("tenId", "$" + FIELD_TENANT_ID))
                .append("pipeline", List.of(new Document("$match", new Document("$expr", new Document("$and", conditions)))))
                .append("as", LOOKUP_ALIAS));
        return ctx -> lookup;
    }

    private static AggregationOperation deviceCountAddFieldsStage() {
        Document addFields = new Document("$addFields", new Document(FIELD_DEVICE_COUNT, new Document("$size", "$" + LOOKUP_ALIAS)));
        return ctx -> addFields;
    }

    private static void appendDeviceCountCursor(List<AggregationOperation> ops, String cursor, Sort.Direction effectiveDir) {
        if (isBlank(cursor)) {
            return;
        }
        int separator = cursor.lastIndexOf(CURSOR_SEPARATOR);
        if (separator < 0) {
            throw new InvalidCursorException();
        }
        ObjectId cursorId = parseObjectId(cursor.substring(separator + 1));
        int count;
        try {
            count = Integer.parseInt(cursor.substring(0, separator));
        } catch (NumberFormatException ex) {
            throw new InvalidCursorException(ex);
        }

        String cmp = effectiveDir == Sort.Direction.ASC ? "$gt" : "$lt";
        Document orExpr = new Document("$or", List.of(
                new Document(FIELD_DEVICE_COUNT, new Document(cmp, count)),
                new Document(FIELD_DEVICE_COUNT, count).append(FIELD_ID, new Document(cmp, cursorId))));
        ops.add(ctx -> new Document("$match", orExpr));
    }

    private List<ScheduleScript> findPageAggregatedByStartAtTriggerLast(String tenantId,
                                                                        ScriptScheduleQueryFilter filter,
                                                                        String search,
                                                                        Sort.Direction effectiveDir,
                                                                        boolean backward,
                                                                        String cursor,
                                                                        int limit) {
        Sort.Direction bucketDir = backward ? Sort.Direction.DESC : Sort.Direction.ASC;

        List<AggregationOperation> ops = new ArrayList<>();
        ops.add(Aggregation.match(buildBaseCriteria(tenantId, filter, search)));
        ops.add(triggerBucketAddFieldsStage());
        appendStartAtTriggerCursor(ops, cursor, effectiveDir, bucketDir);
        ops.add(Aggregation.sort(Sort.by(
                new Sort.Order(bucketDir, FIELD_TRIGGER_BUCKET),
                new Sort.Order(effectiveDir, FIELD_START_AT),
                new Sort.Order(effectiveDir, FIELD_ID))));
        ops.add(Aggregation.limit(limit));

        AggregationResults<Document> results =
                mongoTemplate.aggregate(Aggregation.newAggregation(ops), "script_schedules", Document.class);
        return results.getMappedResults().stream().map(this::toSchedule).toList();
    }

    private static AggregationOperation triggerBucketAddFieldsStage() {
        Document bucket = new Document("$cond", List.of(
                new Document("$eq", List.of("$" + FIELD_TRIGGER, TRIGGER_LAST.name())), 1, 0));
        Document addFields = new Document("$addFields", new Document(FIELD_TRIGGER_BUCKET, bucket));
        return ctx -> addFields;
    }

    private static void appendStartAtTriggerCursor(List<AggregationOperation> ops, String cursor,
                                                   Sort.Direction effectiveDir, Sort.Direction bucketDir) {
        if (isBlank(cursor)) {
            return;
        }
        String[] parts = cursor.split("\\" + CURSOR_SEPARATOR);
        if (parts.length != 3) {
            throw new InvalidCursorException();
        }
        ObjectId cursorId = parseObjectId(parts[2]);
        int bucket;
        Date startAt;   // null = the row's startAt was null; the whole bucket is null (DEVICE_ONLINE has no startAt)
        try {
            bucket = Integer.parseInt(parts[0]);
            startAt = parts[1].isEmpty() ? null : new Date(Long.parseLong(parts[1]));
        } catch (NumberFormatException ex) {
            throw new InvalidCursorException(ex);
        }

        String cmp = effectiveDir == Sort.Direction.ASC ? "$gt" : "$lt";
        String bucketCmp = bucketDir == Sort.Direction.ASC ? "$gt" : "$lt";
        boolean ascending = effectiveDir == Sort.Direction.ASC;

        List<Document> arms = new ArrayList<>();
        // Cross-bucket: everything past this bucket in bucket order (e.g. the whole DEVICE_ONLINE tail).
        arms.add(new Document(FIELD_TRIGGER_BUCKET, new Document(bucketCmp, bucket)));
        if (startAt == null) {
            // Cursor sits in this bucket's null group: continue it by _id...
            arms.add(new Document(FIELD_TRIGGER_BUCKET, bucket).append(FIELD_START_AT, null)
                    .append(FIELD_ID, new Document(cmp, cursorId)));
            if (ascending) {
                arms.add(new Document(FIELD_TRIGGER_BUCKET, bucket).append(FIELD_START_AT, new Document("$ne", null)));
            }
        } else {
            arms.add(new Document(FIELD_TRIGGER_BUCKET, bucket).append(FIELD_START_AT, new Document(cmp, startAt)));
            arms.add(new Document(FIELD_TRIGGER_BUCKET, bucket).append(FIELD_START_AT, startAt)
                    .append(FIELD_ID, new Document(cmp, cursorId)));
            if (!ascending) {
                arms.add(new Document(FIELD_TRIGGER_BUCKET, bucket).append(FIELD_START_AT, null));
            }
        }
        ops.add(ctx -> new Document("$match", new Document("$or", arms)));
    }

    private ScheduleScript toSchedule(Document doc) {
        return mongoTemplate.getConverter().read(ScheduleScript.class, doc);
    }

    private int computeDeviceCount(ScheduleScript schedule) {
        Query q = new Query(Criteria.where(FIELD_TENANT_ID).is(schedule.getTenantId())
                .and(FIELD_SCRIPT_SCHEDULE_ID).is(schedule.getId()));
        return Math.toIntExact(mongoTemplate.count(q, ScheduleScriptMachineAssigned.class));
    }

    @Override
    public long countForTenant(String tenantId, ScriptScheduleQueryFilter filter, String search) {
        Query query = new Query(buildBaseCriteria(tenantId, filter, search));
        return mongoTemplate.count(query, ScheduleScript.class);
    }

    /**
     * Build the shared tenant + filter + search predicate (no cursor, no sort,
     * no limit) used by both the page fetch and the count.
     */
    private Criteria buildBaseCriteria(String tenantId, ScriptScheduleQueryFilter filter, String search) {
        Criteria criteria = Criteria.where(FIELD_TENANT_ID).is(tenantId);
        applyStatusFilter(criteria, filter);
        applyPlatformsFilter(criteria, filter);
        applyCreatedByFilter(criteria, filter);
        applyStartAtRangeFilter(criteria, filter);
        applySearch(criteria, search);
        return criteria;
    }

    @Override
    public Map<String, Integer> platformFacet(String tenantId, ScriptScheduleQueryFilter filter) {
        return facetCounts(facetCriteria(tenantId, filter, FIELD_SUPPORTED_PLATFORMS), FIELD_SUPPORTED_PLATFORMS, true);
    }

    @Override
    public Map<String, Integer> authorFacet(String tenantId, ScriptScheduleQueryFilter filter) {
        return facetCounts(facetCriteria(tenantId, filter, FIELD_CREATED_BY), FIELD_CREATED_BY, false);
    }

    /**
     * Tenant + filter predicate for a facet query: the same constraints as the
     * list (incl. the default DELETED-exclusion), EXCEPT the facet's own field
     * is dropped — so its dropdown still offers every switchable value.
     */
    private Criteria facetCriteria(String tenantId, ScriptScheduleQueryFilter filter, String excludeField) {
        Criteria criteria = Criteria.where(FIELD_TENANT_ID).is(tenantId);
        applyStatusFilter(criteria, filter);
        if (!FIELD_SUPPORTED_PLATFORMS.equals(excludeField)) {
            applyPlatformsFilter(criteria, filter);
        }
        if (!FIELD_CREATED_BY.equals(excludeField)) {
            applyCreatedByFilter(criteria, filter);
        }
        applyStartAtRangeFilter(criteria, filter);
        return criteria;
    }

    /** {@code match → [unwind] → group(field).count()} → {value → count}; null values are dropped. */
    private Map<String, Integer> facetCounts(Criteria match, String groupField, boolean unwind) {
        List<AggregationOperation> ops = new ArrayList<>();
        ops.add(Aggregation.match(match));
        if (unwind) {
            ops.add(Aggregation.unwind(groupField));
        }
        ops.add(Aggregation.group(groupField).count().as(FIELD_COUNT));
        AggregationResults<Document> results =
                mongoTemplate.aggregate(Aggregation.newAggregation(ops), ScheduleScript.class, Document.class);

        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Document doc : results.getMappedResults()) {
            Object value = doc.get(FIELD_ID);
            if (value == null) {
                continue;
            }
            counts.put(value.toString(), ((Number) doc.get(FIELD_COUNT)).intValue());
        }
        return counts;
    }

    @Override
    public boolean isSortableField(String field) {
        return field != null && SORTABLE_FIELDS.contains(field);
    }

    @Override
    public String getDefaultSortField() {
        return FIELD_ID;
    }

    private static void applyStatusFilter(Criteria criteria, ScriptScheduleQueryFilter filter) {
        if (filter != null && filter.getStatuses() != null && !filter.getStatuses().isEmpty()) {
            criteria.and(FIELD_STATUS).in(filter.getStatuses());
        } else {
            // Default: hide soft-deleted schedules ({@code $ne} also covers legacy null status).
            criteria.and(FIELD_STATUS).ne(ScriptStatus.DELETED);
        }
    }

    private static void applyPlatformsFilter(Criteria criteria, ScriptScheduleQueryFilter filter) {
        if (filter != null && filter.getSupportedPlatforms() != null && !filter.getSupportedPlatforms().isEmpty()) {
            criteria.and(FIELD_SUPPORTED_PLATFORMS).in(filter.getSupportedPlatforms());
        }
    }

    private static void applyCreatedByFilter(Criteria criteria, ScriptScheduleQueryFilter filter) {
        if (filter != null && filter.getCreatedByIds() != null && !filter.getCreatedByIds().isEmpty()) {
            criteria.and(FIELD_CREATED_BY).in(filter.getCreatedByIds());
        }
    }

    private static void applyStartAtRangeFilter(Criteria criteria, ScriptScheduleQueryFilter filter) {
        if (filter == null) {
            return;
        }
        // startAt is null for DEVICE_ONLINE schedules, so a startAt range naturally excludes
        // them — a value window can't match a schedule that has no start.
        applyRange(criteria, FIELD_START_AT, filter.getStartAtFrom(), filter.getStartAtTo());
    }

    private static void applyRange(Criteria criteria, String field, Instant from, Instant to) {
        if (from == null && to == null) {
            return;
        }
        Criteria range = criteria.and(field);
        if (from != null) {
            range.gte(from);
        }
        if (to != null) {
            range.lte(to);
        }
    }

    private static void applySearch(Criteria criteria, String search) {
        if (isBlank(search)) {
            return;
        }
        criteria.and(FIELD_NAME).regex(Pattern.quote(search.trim()), "i");
    }

    /**
     * Keyset predicate matching the active sort. {@code effectiveDir} already folds in
     * backward paging (forward+DESC and backward+ASC both walk "downward"), so the
     * comparison operator follows it directly.
     */
    private static void applyCursor(Criteria criteria, String cursor, Sort.Direction effectiveDir, String sortField) {
        if (isBlank(cursor)) {
            return;
        }
        if (FIELD_ID.equals(sortField)) {
            applyIdCursor(criteria, cursor, effectiveDir);
            return;
        }
        applyCompoundCursor(criteria, cursor, effectiveDir, sortField);
    }

    private static void applyIdCursor(Criteria criteria, String cursor, Sort.Direction effectiveDir) {
        ObjectId cursorId = parseObjectId(cursor);
        if (effectiveDir == Sort.Direction.DESC) {
            criteria.and(FIELD_ID).lt(cursorId);
        } else {
            criteria.and(FIELD_ID).gt(cursorId);
        }
    }

    /**
     * Compound keyset over {@code (sortField, _id)} — the only correct way to page a sort
     * whose values repeat (a handful of distinct {@code repeat} intervals across the whole
     * list). Sorting on the value alone with an {@code _id}-only cursor silently skips and
     * repeats rows across a tie boundary.
     *
     * <p>Nulls need explicit handling: MongoDB's range operators never match {@code null}
     * (a number-bracket {@code $lt} skips it), while BSON ordering puts null <b>before</b>
     * numbers. So ASC must additionally sweep in every non-null row once the null group is
     * exhausted, and DESC must append the null tail that sorts after every value.
     */
    private static void applyCompoundCursor(Criteria criteria, String cursor,
                                            Sort.Direction effectiveDir, String sortField) {
        int separator = cursor.lastIndexOf(CURSOR_SEPARATOR);
        if (separator < 0) {
            throw new InvalidCursorException();
        }
        ObjectId cursorId = parseObjectId(cursor.substring(separator + 1));

        Object value;
        try {
            value = parseSortValue(cursor.substring(0, separator), sortField);
        } catch (RuntimeException ex) {
            throw new InvalidCursorException(ex);
        }

        boolean ascending = effectiveDir == Sort.Direction.ASC;
        List<Document> or = new ArrayList<>();

        if (value == null) {
            // Cursor sits inside the null group: continue it by _id...
            or.add(tieBreak(sortField, null, cursorId, ascending));
            if (ascending) {
                // ...and, ascending, everything non-null still lies ahead.
                or.add(Criteria.where(sortField).ne(null).getCriteriaObject());
            }
        } else {
            or.add(ascending
                    ? Criteria.where(sortField).gt(value).getCriteriaObject()
                    : Criteria.where(sortField).lt(value).getCriteriaObject());
            or.add(tieBreak(sortField, value, cursorId, ascending));
            if (!ascending) {
                // Descending, the null tail sorts after every value — none of it seen yet.
                or.add(Criteria.where(sortField).is(null).getCriteriaObject());
            }
        }

        // $or as an explicit key: a second keyless criteria would clash with the base
        // filter's chained predicate (MongoDB Query rejects it). Mirrors CustomOrganizationRepositoryImpl.
        criteria.and("$or").is(or);
    }

    /** {@code {sortField: value, _id: {$gt|$lt: cursorId}}} — same sort value, next id. */
    private static Document tieBreak(String sortField, Object value, ObjectId cursorId, boolean ascending) {
        Criteria sameValue = Criteria.where(sortField).is(value);
        return (ascending ? sameValue.and(FIELD_ID).gt(cursorId) : sameValue.and(FIELD_ID).lt(cursorId))
                .getCriteriaObject();
    }

    private static ObjectId parseObjectId(String raw) {
        try {
            return new ObjectId(raw);
        } catch (IllegalArgumentException ex) {
            throw new InvalidCursorException(ex);
        }
    }

    /** Empty means "the row's sort value was null" (see {@link #encodeSortValue}). */
    private static Object parseSortValue(String raw, String sortField) {
        if (raw.isEmpty()) {
            return null;
        }
        return switch (sortField) {
            case FIELD_REPEAT -> Long.parseLong(raw);
            default -> raw;
        };
    }

    @Override
    public String encodeCursor(ScheduleScript schedule, String sortField) {
        if (schedule == null) {
            return null;
        }
        if (FIELD_ID.equals(sortField)) {
            return schedule.getId();
        }
        if (FIELD_START_AT.equals(sortField)) {
            // bucket|millis|id — millis empty when startAt is null (the whole DEVICE_ONLINE bucket).
            Instant startAt = schedule.getStartAt();
            String millis = startAt == null ? "" : String.valueOf(startAt.toEpochMilli());
            return triggerBucket(schedule) + CURSOR_SEPARATOR + millis + CURSOR_SEPARATOR + schedule.getId();
        }
        return encodeSortValue(schedule, sortField) + CURSOR_SEPARATOR + schedule.getId();
    }

    private static int triggerBucket(ScheduleScript schedule) {
        return schedule.getTrigger() == TRIGGER_LAST ? 1 : 0;
    }

    /**
     * Sort value as a string, empty for null. Parsed back by {@link #parseSortValue}; the
     * separator is located from the right, so a value containing it (a schedule name) is
     * still split correctly against the fixed-length ObjectId.
     */
    private String encodeSortValue(ScheduleScript schedule, String sortField) {
        Object value = switch (sortField) {
            case FIELD_NAME -> schedule.getName();
            case FIELD_REPEAT -> schedule.getRepeat();
            case FIELD_DEVICE_COUNT -> computeDeviceCount(schedule);
            default -> null;
        };
        return value == null ? "" : String.valueOf(value);
    }

    private static Sort.Direction flip(Sort.Direction direction) {
        return direction == Sort.Direction.ASC ? Sort.Direction.DESC : Sort.Direction.ASC;
    }

    /**
     * Sort by the requested field with {@code _id} as a tie-breaker, so rows sharing a
     * sort value (very common for {@code repeat} — a handful of distinct intervals across
     * the whole list) come back in a stable, repeatable order instead of Mongo's arbitrary
     * one. Redundant when already sorting by {@code _id}.
     *
     * <p>Applies to the plain-query sorts (name / repeat); the startAt and deviceCount sorts run
     * through their own aggregation keyset instead.
     */
    private static Sort sortWithIdTiebreaker(Sort.Direction direction, String sortField) {
        if (FIELD_ID.equals(sortField)) {
            return Sort.by(direction, FIELD_ID);
        }
        return Sort.by(direction, sortField).and(Sort.by(direction, FIELD_ID));
    }
}
