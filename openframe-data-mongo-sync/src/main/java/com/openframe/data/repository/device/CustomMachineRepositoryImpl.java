package com.openframe.data.repository.device;

import com.openframe.core.exception.InvalidCursorException;
import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DirectorySource;
import com.openframe.data.document.device.DirectoryUserLink;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.device.filter.DeviceFacetDimension;
import com.openframe.data.document.device.filter.MachineQueryFilter;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.aggregation.AggregationUpdate;
import org.springframework.data.mongodb.core.aggregation.ArithmeticOperators;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.aggregation.MatchOperation;
import org.springframework.data.mongodb.core.query.BasicQuery;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.util.Assert;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;
import java.util.stream.Collector;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.openframe.data.service.machine.MachineFields.FLEET_HOST_FACTS;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toMap;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

/** Queries machines and performs field-level writes for inventory and software scheduling. */
public class CustomMachineRepositoryImpl implements CustomMachineRepository {

    private static final String SORT_DESC = "DESC";
    private static final String ID_FIELD = "_id";
    private static final String OS_TYPE_FIELD = "osType";
    private static final String MACHINE_ID_FIELD = "machineId";
    private static final String LAST_SEEN_FIELD = "lastSeen";
    private static final String HOST_FACTS_CHECKED_AT_FIELD = "hostFactsCheckedAt";
    private static final String UPDATED_AT_FIELD = "updatedAt";
    private static final String LOCK_FIELD = "lock";
    private static final String LOCK_REQUEST_ID_FIELD = "lock.requestId";
    private static final String LOCK_STATE_FIELD = "lock.state";
    private static final String LOCK_REQUESTED_AT_FIELD = "lock.requestedAt";
    private static final String LOCK_LOCKED_AT_FIELD = "lock.lockedAt";
    private static final String WIPE_FIELD = "wipe";
    private static final String WIPE_REQUEST_ID_FIELD = "wipe.requestId";
    private static final String WIPE_STATE_FIELD = "wipe.state";
    private static final String WIPE_REQUESTED_AT_FIELD = "wipe.requestedAt";
    private static final String WIPE_WIPED_AT_FIELD = "wipe.wipedAt";
    private static final String WIPE_ERROR_FIELD = "wipe.error";
    private static final String VERSION_FIELD = "version";
    private static final String STATUS_FIELD = "status";
    private static final String TELEMETRY_STATUS_FIELD = "telemetryStatus";
    private static final String CONNECTIVITY_SORT_FIELD = "connectivity";
    private static final String AGENT_VERSION_KEY_FIELD = "agentVersionKey";
    private static final String CLIENT_OUTDATED_SORT_FIELD = "clientOutdated";
    private static final String TYPE_FIELD = "type";
    private static final String ORGANIZATION_ID_FIELD = "organizationId";
    private static final String PACKAGE_MANAGERS_FIELD = "packageManagers";
    private static final String DIRECTORY_SOURCES_FIELD = "directorySources";
    private static final String DIRECTORY_USER_LINK_FIELD = "directoryUserLink";
    private static final String COUNT_FIELD = "count";
    private static final String BUCKET_FIELD = "_availableBucket";
    private static final String BUCKET_SORT_FIELD = "bucket";
    private static final int UNASSIGNED_BUCKET_OFFSET = 2;
    private static final int NOT_ONLINE_BUCKET_OFFSET = 1;
    private static final String NO_SORT_VALUE = "";
    private static final String ONLINE_STATUS = "ONLINE";
    private static final String CURSOR_SEPARATOR = "|";
    private static final String HOSTNAME_FLAG_PREFIX = "h";
    private static final String NICKNAME_FLAG_PREFIX = "n";
    private static final List<String> HOSTNAME_FIELDS = List.of("hostname");
    private static final List<String> VISIBLE_NAME_FIELDS = List.of("nickname", "displayName");

    private static final List<String> SORTABLE_FIELDS = List.of(
            "_id",
            "hostname",
            "displayName",
            "nickname",
            "status",
            "connectivity",
            "clientOutdated",
            "lastSeen"
    );
    private static final String DEFAULT_SORT_FIELD = "_id";
    // The order a DESC status sort returns (the frontends send DESC meaning "online first"); ASC is its exact reverse.
    static final List<String> STATUS_DESC_ORDER = List.of("MANAGED", "ONLINE", "OFFLINE", "PENDING", "WIPED", "PENDING_DELETION");
    private static final String STATUS_RANK_FIELD = "_statusRank";
    private static final int UNKNOWN_STATUS_RANK = 0;
    // "connectivity" sorts on telemetryStatus; DESC means online first, like the status sort.
    private static final String CONNECTIVITY_RANK_FIELD = "_connectivityRank";
    private static final int ONLINE_RANK = 1;
    private static final int NOT_ONLINE_RANK = 0;
    // "clientOutdated" sorts on agentVersionKey against the threshold; DESC means outdated first.
    private static final String CLIENT_OUTDATED_RANK_FIELD = "_clientOutdatedRank";
    private static final int OUTDATED_RANK = 1;
    private static final int NOT_OUTDATED_RANK = 0;
    private static final Map<String, String> RANK_FIELDS = Map.of(
            STATUS_FIELD, STATUS_RANK_FIELD,
            CONNECTIVITY_SORT_FIELD, CONNECTIVITY_RANK_FIELD,
            CLIENT_OUTDATED_SORT_FIELD, CLIENT_OUTDATED_RANK_FIELD);
    private static final String OUTDATED_FACET_VALUE = "true";
    private static final String NOT_OUTDATED_FACET_VALUE = "false";

    private static final String TENANT_ID_FIELD = "tenantId";

    private final MongoTemplate mongoTemplate;
    private final ClientVersionThreshold clientVersionThreshold;

    public CustomMachineRepositoryImpl(MongoTemplate mongoTemplate, ClientVersionThreshold clientVersionThreshold) {
        this.mongoTemplate = mongoTemplate;
        this.clientVersionThreshold = clientVersionThreshold;
    }

    @Override
    public List<Machine> findMachines(String tenantId, MachineQueryFilter filter) {
        Assert.hasText(tenantId, "tenantId must not be blank");
        Query query = buildTenantQuery(tenantId, filter, "");
        return mongoTemplate.find(query, Machine.class);
    }

    @Override
    public List<Machine> findMachinesAfter(String tenantId, MachineQueryFilter filter, String afterMachineId, int limit) {
        Assert.hasText(tenantId, "tenantId must not be blank");
        Assert.isTrue(limit > 0, "limit must be positive");
        Query query = buildTenantQuery(tenantId, filter, "");
        Query page = machineIdPage(query, afterMachineId, limit);
        return mongoTemplate.find(page, Machine.class);
    }

    @Override
    public MachineNameMatches findMatchingNames(String tenantId, MachineQueryFilter filter) {
        Assert.hasText(tenantId, "tenantId must not be blank");
        if (filter == null) {
            return emptyNameMatches();
        }
        List<String> hostnames = filter.getHostnames();
        List<String> nicknames = filter.getNicknames();
        boolean noExactNames = isEmpty(hostnames) && isEmpty(nicknames);
        if (noExactNames) {
            return emptyNameMatches();
        }
        List<String> requestedHostnames = namesOrEmpty(hostnames);
        List<String> requestedNicknames = namesOrEmpty(nicknames);
        Query query = buildTenantQuery(tenantId, filter, "");
        Aggregation aggregation = matchingNamesAggregation(query, requestedHostnames, requestedNicknames);
        AggregationResults<Document> results = mongoTemplate.aggregate(aggregation, Machine.class, Document.class);
        return results.getMappedResults().stream().findFirst()
                .map(flags -> matchingNames(flags, requestedHostnames, requestedNicknames))
                .orElseGet(this::emptyNameMatches);
    }

    private Query machineIdPage(Query query, String afterMachineId, int limit) {
        Query page = query;
        if (hasText(afterMachineId)) {
            Document predicate = query.getQueryObject();
            Document cursor = new Document(MACHINE_ID_FIELD, new Document("$gt", afterMachineId));
            List<Document> conditions = List.of(predicate, cursor);
            Document combined = new Document("$and", conditions);
            page = new BasicQuery(combined);
        }
        Sort order = Sort.by(Sort.Direction.ASC, MACHINE_ID_FIELD);
        page.with(order);
        return page.limit(limit);
    }

    private Aggregation matchingNamesAggregation(Query query, List<String> hostnames, List<String> nicknames) {
        Document predicate = query.getQueryObject();
        List<Document> predicates = List.of(predicate);
        Criteria scoped = Criteria.where("$and").is(predicates);
        MatchOperation match = Aggregation.match(scoped);
        Document group = matchingNameGroup(hostnames, nicknames);
        AggregationOperation existenceFlags = context -> group;
        return Aggregation.newAggregation(match, existenceFlags);
    }

    private Document matchingNameGroup(List<String> hostnames, List<String> nicknames) {
        Stream<Map.Entry<String, Object>> hosts = nameFlags(HOSTNAME_FLAG_PREFIX, hostnames, HOSTNAME_FIELDS);
        Stream<Map.Entry<String, Object>> aliases = nameFlags(NICKNAME_FLAG_PREFIX, nicknames, VISIBLE_NAME_FIELDS);
        Collector<Map.Entry<String, Object>, ?, Map<String, Object>> byFlag = toMap(
                Map.Entry::getKey, Map.Entry::getValue, (first, duplicate) -> first, LinkedHashMap::new);
        Map<String, Object> flags = Stream.concat(hosts, aliases).collect(byFlag);
        Document group = new Document(ID_FIELD, null);
        group.putAll(flags);
        return new Document("$group", group);
    }

    private Stream<Map.Entry<String, Object>> nameFlags(String prefix, List<String> names, List<String> fields) {
        int count = names.size();
        return IntStream.range(0, count).mapToObj(index -> nameFlag(prefix, names, fields, index));
    }

    private Map.Entry<String, Object> nameFlag(String prefix, List<String> names, List<String> fields, int index) {
        String name = names.get(index);
        String quoted = Pattern.quote(name);
        String regex = "\\A" + quoted + "\\z";
        List<Document> matches = fields.stream().map(field -> regexMatch(field, regex)).toList();
        Document anyField = new Document("$or", matches);
        Document exists = new Document("$max", anyField);
        return Map.entry(prefix + index, exists);
    }

    private Document regexMatch(String field, String regex) {
        List<String> nullableField = List.of("$" + field, "");
        Document input = new Document("$ifNull", nullableField);
        Document arguments = new Document("input", input).append("regex", regex).append("options", "i");
        return new Document("$regexMatch", arguments);
    }

    private MachineNameMatches matchingNames(Document flags, List<String> hostnames, List<String> nicknames) {
        List<String> matchingHosts = matchingRequestedNames(flags, HOSTNAME_FLAG_PREFIX, hostnames);
        List<String> matchingNicknames = matchingRequestedNames(flags, NICKNAME_FLAG_PREFIX, nicknames);
        return new MachineNameMatches(matchingHosts, matchingNicknames);
    }

    private List<String> matchingRequestedNames(Document flags, String prefix, List<String> names) {
        int count = names.size();
        return IntStream.range(0, count).filter(index -> isNameMatched(flags, prefix, index))
                .mapToObj(names::get).toList();
    }

    private boolean isNameMatched(Document flags, String prefix, int index) {
        String key = prefix + index;
        Object matched = flags.get(key);
        return Boolean.TRUE.equals(matched);
    }

    private List<String> namesOrEmpty(List<String> names) {
        return names == null ? List.of() : names;
    }

    private MachineNameMatches emptyNameMatches() {
        List<String> empty = List.of();
        return new MachineNameMatches(empty, empty);
    }

    private static Query withTenant(String tenantId, Query query) {
        return query.addCriteria(Criteria.where(TENANT_ID_FIELD).is(tenantId));
    }

    private Optional<KeysetCursor> keysetAnchor(String tenantId, CursorPosition position,
                                                String sortField, Sort.Direction direction) {
        return switch (position) {
            case CursorPosition.None _ -> Optional.empty();
            case KeysetCursor keyset -> {
                keyset.requireSort(sortField, direction);
                yield Optional.of(keyset);
            }
            case CursorPosition.RowId rowId -> {
                KeysetCursor anchor = rowAnchor(tenantId, rowId.id(), sortField, direction);
                yield Optional.of(anchor);
            }
            case CursorPosition.Unrecognised _ -> throw new InvalidCursorException();
        };
    }

    private KeysetCursor rowAnchor(String tenantId, String rowId, String sortField, Sort.Direction direction) {
        if (ID_FIELD.equals(sortField)) {
            return new KeysetCursor(ID_FIELD, direction, NO_SORT_VALUE, rowId);
        }
        Machine row = cursorRow(tenantId, rowId);
        return keysetCursor(row, sortField, direction);
    }

    private Machine cursorRow(String tenantId, String rowId) {
        ObjectId id = cursorObjectId(rowId);
        Criteria byId = Criteria.where(ID_FIELD).is(id);
        Query query = withTenant(tenantId, new Query(byId));
        Machine row = mongoTemplate.findOne(query, Machine.class);
        return Optional.ofNullable(row).orElseThrow(InvalidCursorException::new);
    }

    private KeysetCursor keysetCursor(Machine machine, String sortField, Sort.Direction direction) {
        String id = machine.getId();
        return switch (sortField) {
            case "hostname" -> KeysetCursor.ofString(sortField, direction, machine.getHostname(), id);
            case "displayName" -> KeysetCursor.ofString(sortField, direction, machine.getDisplayName(), id);
            case "nickname" -> KeysetCursor.ofString(sortField, direction, machine.getNickname(), id);
            case LAST_SEEN_FIELD -> KeysetCursor.ofInstant(sortField, direction, machine.getLastSeen(), id);
            case STATUS_FIELD -> rankCursor(machine, sortField, direction, CustomMachineRepositoryImpl::statusRankOf);
            case CONNECTIVITY_SORT_FIELD ->
                    rankCursor(machine, sortField, direction, CustomMachineRepositoryImpl::connectivityRankOf);
            case CLIENT_OUTDATED_SORT_FIELD -> rankCursor(machine, sortField, direction, this::clientOutdatedRankOf);
            default -> new KeysetCursor(sortField, direction, NO_SORT_VALUE, id);
        };
    }

    private static KeysetCursor rankCursor(Machine machine, String sortField, Sort.Direction direction,
                                           ToIntFunction<Machine> rankOf) {
        int rank = rankOf.applyAsInt(machine);
        String rawValue = Integer.toString(rank);
        return new KeysetCursor(sortField, direction, rawValue, machine.getId());
    }

    private static Sort.Direction directionOf(String sortDirection) {
        return SORT_DESC.equalsIgnoreCase(sortDirection) ? Sort.Direction.DESC : Sort.Direction.ASC;
    }

    private static int cursorInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new InvalidCursorException(e);
        }
    }

    private static ObjectId cursorObjectId(String value) {
        if (!ObjectId.isValid(value)) {
            throw new InvalidCursorException();
        }
        return new ObjectId(value);
    }

    private List<Machine> findMachinesByField(Query query, int limit, String sortField, boolean fetchDescending) {
        Sort.Direction fetchDirection = fetchDescending ? Sort.Direction.DESC : Sort.Direction.ASC;
        query.limit(limit);

        if (ID_FIELD.equals(sortField)) {
            query.with(Sort.by(fetchDirection, ID_FIELD));
        } else {
            query.with(Sort.by(
                Sort.Order.by(sortField).with(fetchDirection),
                Sort.Order.by(ID_FIELD).with(fetchDirection)
            ));
        }

        return mongoTemplate.find(query, Machine.class);
    }

    private List<Machine> findMachinesByRank(Query query, List<AggregationOperation> cursorStages, int limit,
                                             String sortField, boolean fetchDescending) {
        String rankField = RANK_FIELDS.get(sortField);
        int direction = fetchDescending ? -1 : 1;
        Document predicate = query.getQueryObject();
        Document sort = new Document(rankField, direction).append(ID_FIELD, direction);

        List<AggregationOperation> ops = new ArrayList<>();
        // tenantId is already inside the predicate (withTenant) — aggregate() bypasses the template's auto-scope.
        ops.add(ctx -> new Document("$match", predicate));
        ops.add(rankAddFieldsStage(sortField));
        ops.addAll(cursorStages);
        ops.add(ctx -> new Document("$sort", sort));
        ops.add(Aggregation.limit(limit));

        Aggregation aggregation = Aggregation.newAggregation(ops);
        AggregationResults<Document> results = mongoTemplate.aggregate(aggregation, Machine.class, Document.class);
        List<Document> rows = results.getMappedResults();
        return rows.stream()
                .map(this::readMachine)
                .toList();
    }

    private AggregationOperation rankAddFieldsStage(String sortField) {
        return switch (sortField) {
            case STATUS_FIELD -> statusRankAddFieldsStage();
            case CONNECTIVITY_SORT_FIELD -> connectivityRankAddFieldsStage();
            default -> clientOutdatedRankAddFieldsStage();
        };
    }

    private Machine readMachine(Document row) {
        return mongoTemplate.getConverter().read(Machine.class, row);
    }

    private static AggregationOperation statusRankAddFieldsStage() {
        String statusRef = "$" + STATUS_FIELD;
        Document known = new Document("$in", List.of(statusRef, STATUS_DESC_ORDER));
        Document index = new Document("$indexOfArray", List.of(STATUS_DESC_ORDER, statusRef));
        int topRank = STATUS_DESC_ORDER.size();
        Document knownRank = new Document("$subtract", List.of(topRank, index));
        Document rank = new Document("$cond", List.of(known, knownRank, UNKNOWN_STATUS_RANK));
        Document addFields = new Document("$addFields", new Document(STATUS_RANK_FIELD, rank));
        return ctx -> addFields;
    }

    private static AggregationOperation connectivityRankAddFieldsStage() {
        Document online = new Document("$eq", List.of("$" + TELEMETRY_STATUS_FIELD, ONLINE_STATUS));
        Document rank = new Document("$cond", List.of(online, ONLINE_RANK, NOT_ONLINE_RANK));
        Document addFields = new Document("$addFields", new Document(CONNECTIVITY_RANK_FIELD, rank));
        return ctx -> addFields;
    }

    private AggregationOperation clientOutdatedRankAddFieldsStage() {
        String keyRef = "$" + AGENT_VERSION_KEY_FIELD;
        long thresholdKey = clientVersionThreshold.getMinSupportedKey();
        Document known = new Document("$isNumber", keyRef);
        Document belowThreshold = new Document("$lt", List.of(keyRef, thresholdKey));
        Document outdated = new Document("$and", List.of(known, belowThreshold));
        Document rank = new Document("$cond", List.of(outdated, OUTDATED_RANK, NOT_OUTDATED_RANK));
        Document addFields = new Document("$addFields", new Document(CLIENT_OUTDATED_RANK_FIELD, rank));
        return ctx -> addFields;
    }

    private static AggregationOperation rankCursorStage(KeysetCursor cursor, String sortField, boolean fetchDescending) {
        String rankField = RANK_FIELDS.get(sortField);
        int rank = cursorInt(cursor.rawValue());
        ObjectId cursorId = cursorObjectId(cursor.id());
        String pastOperator = fetchDescending ? "$lt" : "$gt";
        Document pastId = new Document(pastOperator, cursorId);
        Document pastRank = new Document(rankField, new Document(pastOperator, rank));
        Document sameRankPastId = new Document(rankField, rank).append(ID_FIELD, pastId);
        Document match = new Document("$match", new Document("$or", List.of(pastRank, sameRankPastId)));
        return ctx -> match;
    }

    private static int statusRankOf(Machine machine) {
        return statusRank(machine.getStatus());
    }

    static int statusRank(DeviceStatus status) {
        if (status == null) {
            return UNKNOWN_STATUS_RANK;
        }
        int index = STATUS_DESC_ORDER.indexOf(status.name());
        return index < 0 ? UNKNOWN_STATUS_RANK : STATUS_DESC_ORDER.size() - index;
    }

    private static int connectivityRankOf(Machine machine) {
        return connectivityRank(machine.getTelemetryStatus());
    }

    static int connectivityRank(TelemetryStatus telemetryStatus) {
        return telemetryStatus == TelemetryStatus.ONLINE ? ONLINE_RANK : NOT_ONLINE_RANK;
    }

    private int clientOutdatedRankOf(Machine machine) {
        Long agentVersionKey = machine.getAgentVersionKey();
        return clientVersionThreshold.isOutdated(agentVersionKey) ? OUTDATED_RANK : NOT_OUTDATED_RANK;
    }

    private List<Machine> findAvailableForScheduleWithCursor(Query baseQuery, Collection<String> assignedMachineIds,
                                                            CursorPosition position, boolean backward, int limit) {
        List<String> assigned = assignedMachineIds == null ? List.of() : new ArrayList<>(assignedMachineIds);
        Optional<AggregationOperation> cursorStage = bucketCursorStage(position, backward);
        int direction = backward ? -1 : 1;

        List<AggregationOperation> ops = new ArrayList<>();
        // $match: the tenant + platform/filter/search predicate already assembled in the Query
        // (tenantId is added by the caller via withTenant(...) — aggregate() bypasses the
        // wrapping template's auto-scope, so we can't rely on that here).
        ops.add(ctx -> new Document("$match", baseQuery.getQueryObject()));
        // $addFields: bucket 0..3 = (assigned ? 0 : 2) + (telemetryStatus ONLINE ? 0 : 1).
        ops.add(bucketAddFieldsStage(assigned));
        // Keyset cursor over (bucket, _id), then the matching sort.
        cursorStage.ifPresent(ops::add);
        ops.add(ctx -> new Document("$sort", new Document(BUCKET_FIELD, direction).append(ID_FIELD, direction)));
        ops.add(Aggregation.limit(limit));

        AggregationResults<Document> results =
                mongoTemplate.aggregate(Aggregation.newAggregation(ops), Machine.class, Document.class);
        return results.getMappedResults().stream()
                .map(d -> mongoTemplate.getConverter().read(Machine.class, d))
                .toList();
    }

    private static AggregationOperation bucketAddFieldsStage(List<String> assignedMachineIds) {
        Document assignedRank = new Document("$cond", List.of(
                new Document("$in", List.of("$" + MACHINE_ID_FIELD, assignedMachineIds)), 0, UNASSIGNED_BUCKET_OFFSET));
        Document connectivityRank = new Document("$cond", List.of(
                new Document("$eq", List.of("$" + TELEMETRY_STATUS_FIELD, ONLINE_STATUS)), 0, NOT_ONLINE_BUCKET_OFFSET));
        Document bucket = new Document("$add", List.of(assignedRank, connectivityRank));
        Document addFields = new Document("$addFields", new Document(BUCKET_FIELD, bucket));
        return ctx -> addFields;
    }

    private static Optional<AggregationOperation> bucketCursorStage(CursorPosition position, boolean backward) {
        return switch (position) {
            case CursorPosition.None _ -> Optional.empty();
            case KeysetCursor keyset -> {
                keyset.requireSort(BUCKET_SORT_FIELD, Sort.Direction.ASC);
                AggregationOperation stage = bucketCursorStage(keyset.rawValue(), keyset.id(), backward);
                yield Optional.of(stage);
            }
            case CursorPosition.Unrecognised olderFormat -> {
                AggregationOperation stage = olderBucketCursorStage(olderFormat.decoded(), backward);
                yield Optional.of(stage);
            }
            case CursorPosition.RowId _ -> throw new InvalidCursorException();
        };
    }

    private static AggregationOperation olderBucketCursorStage(String cursor, boolean backward) {
        int separator = cursor.lastIndexOf(CURSOR_SEPARATOR);
        if (separator < 0) {
            throw new InvalidCursorException();
        }
        String bucketValue = cursor.substring(0, separator);
        String idValue = cursor.substring(separator + 1);
        return bucketCursorStage(bucketValue, idValue, backward);
    }

    private static AggregationOperation bucketCursorStage(String bucketValue, String idValue, boolean backward) {
        int bucket = cursorInt(bucketValue);
        ObjectId cursorId = cursorObjectId(idValue);
        String pastOperator = backward ? "$lt" : "$gt";
        Document orExpr = new Document("$or", List.of(
                new Document(BUCKET_FIELD, new Document(pastOperator, bucket)),
                new Document(BUCKET_FIELD, bucket).append(ID_FIELD, new Document(pastOperator, cursorId))));
        return ctx -> new Document("$match", orExpr);
    }

    private static void applyCursorCriteria(Query query, KeysetCursor cursor, String sortField, boolean fetchDescending) {
        ObjectId cursorId = cursorObjectId(cursor.id());
        if (ID_FIELD.equals(sortField)) {
            query.addCriteria(fetchDescending ?
                Criteria.where(ID_FIELD).lt(cursorId) :
                Criteria.where(ID_FIELD).gt(cursorId));
            return;
        }

        Object cursorSortValue = LAST_SEEN_FIELD.equals(sortField) ? cursor.instantValue() : cursor.stringValue();
        if (cursorSortValue == null) {
            if (fetchDescending) {
                // Trailing null group: only the remaining null rows, ordered by _id descending.
                query.addCriteria(Criteria.where(sortField).is(null).and(ID_FIELD).lt(cursorId));
            } else {
                // Leading null group: remaining null rows (by _id), then EVERY non-null row.
                addOrCriteria(query,
                        Criteria.where(sortField).is(null).and(ID_FIELD).gt(cursorId),
                        Criteria.where(sortField).ne(null)
                );
            }
            return;
        }

        Criteria pastSortValue = fetchDescending ?
            Criteria.where(sortField).lt(cursorSortValue) :
            Criteria.where(sortField).gt(cursorSortValue);

        Criteria sameSortValuePastId = fetchDescending ?
            Criteria.where(sortField).is(cursorSortValue).and(ID_FIELD).lt(cursorId) :
            Criteria.where(sortField).is(cursorSortValue).and(ID_FIELD).gt(cursorId);

        if (fetchDescending) {
            // Descending: null-valued rows sort AFTER every non-null value, so they belong on the
            // pages that follow a non-null cursor — include them or the trailing nulls are dropped.
            addOrCriteria(query,
                    pastSortValue,
                    sameSortValuePastId,
                    Criteria.where(sortField).is(null)
            );
        } else {
            addOrCriteria(query,
                    pastSortValue,
                    sameSortValuePastId
            );
        }
    }

    /**
     * Adds a top-level {@code $or} to the query. The base device query already occupies the
     * single null-key slot with its {@code $and}, and {@link Query#addCriteria} rejects a
     * second key-less criteria — so the alternatives are pre-serialised under an explicit
     * {@code $or} key instead of {@code new Criteria().orOperator(...)}.
     */
    private static void addOrCriteria(Query query, Criteria... alternatives) {
        List<Document> branches = Stream.of(alternatives)
                .map(Criteria::getCriteriaObject)
                .toList();
        query.addCriteria(Criteria.where("$or").is(branches));
    }

    @Override
    public long countMachines(String tenantId, MachineQueryFilter filter, String search) {
        Query query = buildTenantQuery(tenantId, filter, search);
        return mongoTemplate.count(query, Machine.class);
    }

    @Override
    public List<String> findMachineIds(String tenantId, MachineQueryFilter filter, String search) {
        Query query = buildTenantQuery(tenantId, filter, search);
        return mongoTemplate.findDistinct(query, MACHINE_ID_FIELD, Machine.class, String.class);
    }

    @Override
    public List<String> findMachineIdsByName(String tenantId, String name) {
        Criteria named = namePatternCriteria(Pattern.quote(name));
        Query query = withTenant(tenantId, new Query(named));
        query.fields().include(MACHINE_ID_FIELD);
        return mongoTemplate.find(query, Machine.class).stream()
                .map(Machine::getMachineId)
                .toList();
    }

    @Override
    public List<Machine> findMachinesWithCursor(String tenantId, MachineQueryFilter filter, String search,
                                                CursorPosition position, boolean backward, int limit,
                                                String sortField, String sortDirection) {
        Sort.Direction direction = directionOf(sortDirection);
        Optional<KeysetCursor> anchor = keysetAnchor(tenantId, position, sortField, direction);
        boolean fetchDescending = direction.isDescending() != backward;
        Query query = buildTenantQuery(tenantId, filter, search);
        if (RANK_FIELDS.containsKey(sortField)) {
            List<AggregationOperation> cursorStages = anchor.stream()
                    .map(cursor -> rankCursorStage(cursor, sortField, fetchDescending))
                    .toList();
            return findMachinesByRank(query, cursorStages, limit, sortField, fetchDescending);
        }
        anchor.ifPresent(cursor -> applyCursorCriteria(query, cursor, sortField, fetchDescending));
        return findMachinesByField(query, limit, sortField, fetchDescending);
    }

    @Override
    public List<Machine> findAvailableForScheduleWithCursor(String tenantId, MachineQueryFilter filter, String search,
                                                            Collection<String> assignedMachineIds,
                                                            CursorPosition position, boolean backward, int limit) {
        Query query = buildTenantQuery(tenantId, filter, search);
        return findAvailableForScheduleWithCursor(query, assignedMachineIds, position, backward, limit);
    }

    @Override
    public KeysetCursor keysetCursor(Machine machine, String sortField, String sortDirection) {
        Sort.Direction direction = directionOf(sortDirection);
        return keysetCursor(machine, sortField, direction);
    }

    @Override
    public KeysetCursor availableForScheduleKeysetCursor(Machine machine, Collection<String> assignedMachineIds) {
        boolean assigned = assignedMachineIds != null && assignedMachineIds.contains(machine.getMachineId());
        boolean online = machine.getTelemetryStatus() == TelemetryStatus.ONLINE;
        int bucket = (assigned ? 0 : UNASSIGNED_BUCKET_OFFSET) + (online ? 0 : NOT_ONLINE_BUCKET_OFFSET);
        String rawValue = Integer.toString(bucket);
        return new KeysetCursor(BUCKET_SORT_FIELD, Sort.Direction.ASC, rawValue, machine.getId());
    }

    @Override
    public Map<String, Integer> facet(String tenantId, MachineQueryFilter filter, String search,
                                      DeviceFacetDimension dimension) {
        if (dimension == DeviceFacetDimension.CLIENT_OUTDATED) {
            return clientOutdatedFacet(tenantId, filter, search);
        }
        String field = dimension.fieldName();
        Query query = buildTenantQuery(tenantId, filter, search, field);
        Aggregation agg = Aggregation.newAggregation(
                ctx -> new Document("$match", query.getQueryObject()),
                Aggregation.group(field).count().as(COUNT_FIELD));
        AggregationResults<Document> results =
                mongoTemplate.aggregate(agg, Machine.class, Document.class);

        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Document doc : results.getMappedResults()) {
            Object id = doc.get(ID_FIELD);
            if (id == null) {
                // Rows with a null group key (e.g. a device with no organizationId) are not an option.
                continue;
            }
            counts.put(id.toString(), ((Number) doc.get(COUNT_FIELD)).intValue());
        }
        return counts;
    }

    // Both buckets always, zero counts included: the banner reads the "true" count under the list's other filters
    private Map<String, Integer> clientOutdatedFacet(String tenantId, MachineQueryFilter filter, String search) {
        Query base = buildTenantQuery(tenantId, filter, search, AGENT_VERSION_KEY_FIELD);
        int outdated = countClientOutdated(base, true);
        int notOutdated = countClientOutdated(base, false);
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put(OUTDATED_FACET_VALUE, outdated);
        counts.put(NOT_OUTDATED_FACET_VALUE, notOutdated);
        return counts;
    }

    private int countClientOutdated(Query base, boolean outdated) {
        Document predicate = base.getQueryObject();
        Criteria clientOutdated = clientOutdatedCriteria(outdated);
        Document bucket = clientOutdated.getCriteriaObject();
        List<Document> conditions = List.of(predicate, bucket);
        Document combined = new Document("$and", conditions);
        Query query = new BasicQuery(combined);
        long count = mongoTemplate.count(query, Machine.class);
        return Math.toIntExact(count);
    }

    // $lt never matches a null or missing key, so an unknown version is not outdated; the negation takes it explicitly
    private Criteria clientOutdatedCriteria(boolean outdated) {
        long thresholdKey = clientVersionThreshold.getMinSupportedKey();
        if (outdated) {
            return Criteria.where(AGENT_VERSION_KEY_FIELD).lt(thresholdKey);
        }
        Criteria supported = Criteria.where(AGENT_VERSION_KEY_FIELD).gte(thresholdKey);
        Criteria unknown = Criteria.where(AGENT_VERSION_KEY_FIELD).is(null);
        return new Criteria().orOperator(supported, unknown);
    }

    @Override
    public List<String> findMachineIdsByCriteria(String tenantId, MachineQueryFilter filter,
                                                 Collection<OsType> osTypeScope) {
        return mongoTemplate.findDistinct(buildCriteriaQuery(tenantId, filter, osTypeScope),
                MACHINE_ID_FIELD, Machine.class, String.class);
    }

    @Override
    public long countMachinesByCriteria(String tenantId, MachineQueryFilter filter,
                                        Collection<OsType> osTypeScope) {
        return mongoTemplate.count(buildCriteriaQuery(tenantId, filter, osTypeScope), Machine.class);
    }

    private Query buildCriteriaQuery(String tenantId, MachineQueryFilter filter, Collection<OsType> osTypeScope) {
        Query query = buildTenantQuery(tenantId, filter, "");
        osTypeOrCriteria(osTypeScope).ifPresent(query::addCriteria);
        return query;
    }

    private Query buildTenantQuery(String tenantId, MachineQueryFilter filter, String search) {
        return buildTenantQuery(tenantId, filter, search, "");
    }

    private Query buildTenantQuery(String tenantId, MachineQueryFilter filter, String search, String excludeField) {
        Query query = buildDeviceQuery(filter, search, excludeField);
        withTenant(tenantId, query);
        if (hasTagFilters(filter)) {
            List<String> machineIds = resolveTaggedMachineIds(tenantId, filter);
            Criteria taggedMachines = Criteria.where(MACHINE_ID_FIELD).in(machineIds);
            query.addCriteria(taggedMachines);
        }
        return query;
    }

    private boolean hasTagFilters(MachineQueryFilter filter) {
        if (filter == null) {
            return false;
        }
        List<String> keys = filter.getTagKeys();
        List<String> values = filter.getTagValues();
        return !isEmpty(keys) || !isEmpty(values);
    }

    private List<String> resolveTaggedMachineIds(String tenantId, MachineQueryFilter filter) {
        List<String> keys = filter.getTagKeys();
        List<String> values = filter.getTagValues();
        Query query = deviceTagQuery(tenantId);
        if (!isEmpty(keys)) {
            List<String> tagIds = resolveTagIds(tenantId, keys);
            if (tagIds.isEmpty()) {
                return List.of();
            }
            Criteria tags = Criteria.where("tagId").in(tagIds);
            query.addCriteria(tags);
        }
        if (!isEmpty(values)) {
            Criteria matchingValues = Criteria.where("values").in(values);
            query.addCriteria(matchingValues);
        }
        List<TagAssignment> assignments = mongoTemplate.find(query, TagAssignment.class);
        return assignments.stream().map(TagAssignment::getEntityId).distinct().toList();
    }

    private List<String> resolveTagIds(String tenantId, List<String> keys) {
        Query query = deviceTagQuery(tenantId);
        Criteria matchingKeys = Criteria.where("key").in(keys);
        query.addCriteria(matchingKeys);
        List<Tag> tags = mongoTemplate.find(query, Tag.class);
        return tags.stream().map(Tag::getId).toList();
    }

    private Query deviceTagQuery(String tenantId) {
        Criteria deviceType = Criteria.where("entityType").is(TagEntityType.DEVICE);
        Query query = new Query(deviceType);
        return withTenant(tenantId, query);
    }

    Query buildDeviceQuery(MachineQueryFilter filter, String search) {
        return buildDeviceQuery(filter, search, null);
    }

    Query buildDeviceQuery(MachineQueryFilter filter, String search, String excludeField) {
        List<Criteria> criteriaList = new ArrayList<>();
        boolean statusExcluded = STATUS_FIELD.equals(excludeField);
        boolean callerConstrainsStatus = !statusExcluded && filter != null
                && filter.getStatuses() != null && !filter.getStatuses().isEmpty();
        boolean callerHidesStatuses = filter != null && filter.getExcludeStatuses() != null && !filter.getExcludeStatuses().isEmpty();
        if (!callerConstrainsStatus && !callerHidesStatuses) {
            criteriaList.add(Criteria.where("status").ne(DeviceStatus.DELETED));
        }
        if (callerHidesStatuses) {
            criteriaList.add(Criteria.where("status").nin(filter.getExcludeStatuses()));
        }

        if (filter != null) {
            if (!statusExcluded && filter.getStatuses() != null && !filter.getStatuses().isEmpty()) {
                criteriaList.add(Criteria.where("status").in(filter.getStatuses()));
            }
            if (!TELEMETRY_STATUS_FIELD.equals(excludeField)
                    && filter.getConnectivity() != null && !filter.getConnectivity().isEmpty()) {
                criteriaList.add(Criteria.where(TELEMETRY_STATUS_FIELD).in(filter.getConnectivity()));
            }
            Boolean clientOutdated = filter.getClientOutdated();
            if (!AGENT_VERSION_KEY_FIELD.equals(excludeField) && clientOutdated != null) {
                criteriaList.add(clientOutdatedCriteria(clientOutdated));
            }
            if (!TYPE_FIELD.equals(excludeField)
                    && filter.getDeviceTypes() != null && !filter.getDeviceTypes().isEmpty()) {
                criteriaList.add(Criteria.where("type").in(filter.getDeviceTypes()));
            }
            if (!OS_TYPE_FIELD.equals(excludeField)) {
                osTypeOrCriteria(filter.getOsTypes()).ifPresent(criteriaList::add);
            }
            if (!ORGANIZATION_ID_FIELD.equals(excludeField)
                    && filter.getOrganizationIds() != null && !filter.getOrganizationIds().isEmpty()) {
                criteriaList.add(Criteria.where("organizationId").in(filter.getOrganizationIds()));
            }
            Collection<String> restrict = filter.getRestrictToMachineIds();
            if (restrict != null) {
                if (restrict.isEmpty()) {
                    criteriaList.add(Criteria.where(MACHINE_ID_FIELD).exists(false));
                } else {
                    criteriaList.add(Criteria.where(MACHINE_ID_FIELD).in(restrict));
                }
            }
            Collection<PackageManagerType> manageableBy = filter.getManageableByPackageManagers();
            if (manageableBy != null) {
                criteriaList.add(softwareManageableCriteria(manageableBy));
            }
            addNameCriteria(criteriaList, filter);
            addDirectoryCriteria(criteriaList, filter);
        }

        if (search != null && !search.isEmpty()) {
            String quoted = Pattern.quote(search);
            criteriaList.add(new Criteria().orOperator(
                    Criteria.where("hostname").regex(quoted, "i"),
                    Criteria.where("displayName").regex(quoted, "i"),
                    Criteria.where("nickname").regex(quoted, "i"),
                    Criteria.where("ip").regex(quoted, "i"),
                    Criteria.where("serialNumber").regex(quoted, "i"),
                    Criteria.where("manufacturer").regex(quoted, "i"),
                    Criteria.where("model").regex(quoted, "i"),
                    Criteria.where("directoryUserName").regex(quoted, "i")
            ));
        }

        Query query = new Query();
        if (!criteriaList.isEmpty()) {
            query.addCriteria(new Criteria().andOperator(criteriaList.toArray(new Criteria[0])));
        }
        return query;
    }

    private void addNameCriteria(List<Criteria> criteriaList, MachineQueryFilter filter) {
        List<Criteria> exactNames = exactNameCriteria(filter);
        if (!exactNames.isEmpty()) {
            Criteria[] alternatives = exactNames.toArray(Criteria[]::new);
            Criteria nameCriteria = new Criteria().orOperator(alternatives);
            criteriaList.add(nameCriteria);
            return;
        }
        String pattern = filter.getPattern();
        if (hasText(pattern)) {
            String regex = toNameRegex(pattern);
            Criteria names = namePatternCriteria(regex);
            criteriaList.add(names);
        }
    }

    // NONE is also every machine no directory integration wrote, and every machine in OSS: $in with null matches a
    // missing field as well as an explicit null
    private static void addDirectoryCriteria(List<Criteria> criteriaList, MachineQueryFilter filter) {
        List<DirectorySource> sources = filter.getDirectorySources();
        if (!isEmpty(sources)) {
            criteriaList.add(Criteria.where(DIRECTORY_SOURCES_FIELD).in(sources));
        }
        List<DirectoryUserLink> links = filter.getDirectoryUserLinks();
        if (isEmpty(links)) {
            return;
        }
        List<DirectoryUserLink> matching = new ArrayList<>(links);
        if (links.contains(DirectoryUserLink.NONE)) {
            matching.add(null);
        }
        criteriaList.add(Criteria.where(DIRECTORY_USER_LINK_FIELD).in(matching));
    }

    private List<Criteria> exactNameCriteria(MachineQueryFilter filter) {
        List<String> hostnames = filter.getHostnames();
        List<String> nicknames = filter.getNicknames();
        Stream<Criteria> hosts = exactNameCriterion("hostname", hostnames);
        Stream<Criteria> aliases = exactNameCriterion("nickname", nicknames);
        Stream<Criteria> displayNames = exactNameCriterion("displayName", nicknames);
        Stream<Criteria> visibleNames = Stream.concat(aliases, displayNames);
        return Stream.concat(hosts, visibleNames).toList();
    }

    private Stream<Criteria> exactNameCriterion(String field, List<String> names) {
        if (isEmpty(names)) {
            return Stream.empty();
        }
        Collector<CharSequence, ?, String> alternatives = joining("|", "\\A(?:", ")\\z");
        String regex = names.stream().map(Pattern::quote).collect(alternatives);
        Criteria criterion = Criteria.where(field).regex(regex, "i");
        return Stream.of(criterion);
    }

    private Criteria namePatternCriteria(String regex) {
        Criteria hostname = Criteria.where("hostname").regex(regex, "i");
        Criteria nickname = Criteria.where("nickname").regex(regex, "i");
        Criteria displayName = Criteria.where("displayName").regex(regex, "i");
        return new Criteria().orOperator(hostname, nickname, displayName);
    }

    private String toNameRegex(String pattern) {
        String trimmed = pattern.trim();
        boolean hasWildcard = trimmed.indexOf('*') >= 0 || trimmed.indexOf('?') >= 0;
        if (hasWildcard) {
            String regex = trimmed.replace(".", "\\.").replace("*", ".*").replace("?", ".");
            return "^" + regex + "$";
        }
        return Pattern.quote(trimmed);
    }

    @Override
    public long reserveForSoftwareReconnect(String tenantId, String machineId, Long version,
                                            Collection<DeviceStatus> managedStatuses) {
        Query query = Query.query(Criteria.where(TENANT_ID_FIELD).is(tenantId)
                .and(MACHINE_ID_FIELD).is(machineId)
                .and(VERSION_FIELD).is(version)
                .and(STATUS_FIELD).in(managedStatuses));
        return mongoTemplate.updateMulti(query, incrementReservationVersion(), Machine.class).getModifiedCount();
    }

    @Override
    public long reserveForSoftwareAssignments(String tenantId, Collection<String> machineIds,
                                              Collection<DeviceStatus> managedStatuses) {
        Query query = Query.query(Criteria.where(TENANT_ID_FIELD).is(tenantId)
                .and(MACHINE_ID_FIELD).in(machineIds)
                .and(STATUS_FIELD).in(managedStatuses));
        return mongoTemplate.updateMulti(query, incrementReservationVersion(), Machine.class).getModifiedCount();
    }

    private static AggregationUpdate incrementReservationVersion() {
        var currentVersion = ConditionalOperators.ifNull(VERSION_FIELD).then(0);
        return AggregationUpdate.update().set(VERSION_FIELD).toValue(ArithmeticOperators.Add.valueOf(currentVersion).add(1));
    }

    @Override
    public void updateLastSeen(String machineId, Instant lastSeen) {
        Query query = new Query(Criteria.where(MACHINE_ID_FIELD).is(machineId));
        // $inc by 0 stops Spring from adding its own +1, so a heartbeat never conflicts with a user edit.
        Update update = new Update().set(LAST_SEEN_FIELD, lastSeen).inc(VERSION_FIELD, 0);
        mongoTemplate.updateFirst(query, update, Machine.class);
    }

    @Override
    public void markHostFactsChecked(String machineId, Instant checkedAt) {
        Query query = new Query(Criteria.where(MACHINE_ID_FIELD).is(machineId));
        // $inc by 0 as in updateLastSeen: a background stamp never conflicts with a user edit.
        Update update = new Update().set(HOST_FACTS_CHECKED_AT_FIELD, checkedAt).inc(VERSION_FIELD, 0);
        mongoTemplate.updateFirst(query, update, Machine.class);
    }

    @Override
    public Optional<Machine> startLock(String machineId, DeviceLock pendingLock, Instant stillInFlightSince) {
        Criteria notPending = Criteria.where(LOCK_STATE_FIELD).ne(DeviceLockState.LOCK_PENDING);
        Criteria noLongerInFlight = Criteria.where(LOCK_REQUESTED_AT_FIELD).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        Criteria connectedMachine = Criteria.where(MACHINE_ID_FIELD).is(machineId)
                .and(STATUS_FIELD).in(DeviceStatus.CONNECTED);
        Query query = new Query(new Criteria().andOperator(connectedMachine, noRequestInFlight));
        Update update = new Update().set(LOCK_FIELD, pendingLock).set(UPDATED_AT_FIELD, pendingLock.getRequestedAt());
        FindAndModifyOptions returnOld = FindAndModifyOptions.options().returnNew(false);
        return Optional.ofNullable(mongoTemplate.findAndModify(query, update, returnOld, Machine.class));
    }

    @Override
    public void takeBackLock(String machineId, String requestId, DeviceLock previousLock) {
        Criteria stillThisRequest = Criteria.where(MACHINE_ID_FIELD).is(machineId)
                .and(LOCK_REQUEST_ID_FIELD).is(requestId)
                .and(LOCK_STATE_FIELD).is(DeviceLockState.LOCK_PENDING);
        Update update = new Update().set(LOCK_FIELD, previousLock).set(UPDATED_AT_FIELD, Instant.now());
        mongoTemplate.updateFirst(new Query(stillThisRequest), update, Machine.class);
    }

    @Override
    public Optional<Machine> completeLock(String tenantId, String machineId, Instant lockedAt, Instant requestedUntil) {
        Criteria pending = Criteria.where(LOCK_REQUESTED_AT_FIELD).lte(requestedUntil)
                .and(LOCK_STATE_FIELD).is(DeviceLockState.LOCK_PENDING);
        Criteria alreadyCompleted = Criteria.where(LOCK_STATE_FIELD).is(DeviceLockState.LOCKED)
                .and(LOCK_LOCKED_AT_FIELD).is(lockedAt);
        Update update = new Update()
                .set(LOCK_STATE_FIELD, DeviceLockState.LOCKED)
                .set(LOCK_LOCKED_AT_FIELD, lockedAt);
        return finishLock(tenantId, machineId, new Criteria().orOperator(pending, alreadyCompleted), update);
    }

    @Override
    public Optional<Machine> clearLock(String tenantId, String machineId, Collection<DeviceLockState> states,
                                       Instant requestedUntil) {
        Criteria lock = Criteria.where(LOCK_REQUESTED_AT_FIELD).lte(requestedUntil)
                .and(LOCK_STATE_FIELD).in(states);
        return finishLock(tenantId, machineId, lock, new Update().unset(LOCK_FIELD));
    }

    private Optional<Machine> finishLock(String tenantId, String machineId, Criteria lock, Update update) {
        Criteria machine = Criteria.where(TENANT_ID_FIELD).is(tenantId).and(MACHINE_ID_FIELD).is(machineId);
        Query query = new Query(new Criteria().andOperator(machine, lock));
        update.set(UPDATED_AT_FIELD, Instant.now());
        FindAndModifyOptions returnNew = FindAndModifyOptions.options().returnNew(true);
        return Optional.ofNullable(mongoTemplate.findAndModify(query, update, returnNew, Machine.class));
    }

    @Override
    public Optional<Machine> startWipe(String machineId, DeviceWipe pendingWipe, Instant stillInFlightSince) {
        Criteria notPending = Criteria.where(WIPE_STATE_FIELD).ne(DeviceWipeState.WIPE_PENDING);
        Criteria noLongerInFlight = Criteria.where(WIPE_REQUESTED_AT_FIELD).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        Criteria connectedMachine = Criteria.where(MACHINE_ID_FIELD).is(machineId)
                .and(STATUS_FIELD).in(DeviceStatus.CONNECTED);
        Criteria wipeable = new Criteria().andOperator(connectedMachine, noRequestInFlight);
        Query query = new Query(wipeable);
        Instant requestedAt = pendingWipe.getRequestedAt();
        Update update = new Update().set(WIPE_FIELD, pendingWipe).set(UPDATED_AT_FIELD, requestedAt);
        FindAndModifyOptions returnOld = FindAndModifyOptions.options().returnNew(false);
        Machine before = mongoTemplate.findAndModify(query, update, returnOld, Machine.class);
        return Optional.ofNullable(before);
    }

    @Override
    public void takeBackWipe(String machineId, String requestId, DeviceWipe previousWipe) {
        Criteria stillThisRequest = Criteria.where(MACHINE_ID_FIELD).is(machineId)
                .and(WIPE_REQUEST_ID_FIELD).is(requestId)
                .and(WIPE_STATE_FIELD).is(DeviceWipeState.WIPE_PENDING);
        Query query = new Query(stillThisRequest);
        Instant now = Instant.now();
        Update update = new Update().set(WIPE_FIELD, previousWipe).set(UPDATED_AT_FIELD, now);
        mongoTemplate.updateFirst(query, update, Machine.class);
    }

    @Override
    public Optional<Machine> completeWipe(String tenantId, String machineId, Instant wipedAt, Instant requestedUntil) {
        Criteria unfinished = wipeRequestedUntil(requestedUntil)
                .and(WIPE_STATE_FIELD).in(DeviceWipeState.WIPE_PENDING, DeviceWipeState.FAILED);
        Criteria alreadyCompleted = Criteria.where(WIPE_STATE_FIELD).is(DeviceWipeState.WIPED)
                .and(WIPE_WIPED_AT_FIELD).is(wipedAt);
        Criteria completable = new Criteria().orOperator(unfinished, alreadyCompleted);
        Update update = new Update()
                .set(WIPE_STATE_FIELD, DeviceWipeState.WIPED)
                .set(WIPE_WIPED_AT_FIELD, wipedAt)
                .unset(WIPE_ERROR_FIELD);
        return finishWipe(tenantId, machineId, completable, update);
    }

    @Override
    public Optional<Machine> failWipe(String tenantId, String machineId, String error, Instant requestedUntil) {
        Criteria pending = wipeRequestedUntil(requestedUntil)
                .and(WIPE_STATE_FIELD).is(DeviceWipeState.WIPE_PENDING);
        Update update = new Update()
                .set(WIPE_STATE_FIELD, DeviceWipeState.FAILED)
                .set(WIPE_ERROR_FIELD, error);
        return finishWipe(tenantId, machineId, pending, update);
    }

    private static Criteria wipeRequestedUntil(Instant requestedUntil) {
        return Criteria.where(WIPE_REQUESTED_AT_FIELD).lte(requestedUntil);
    }

    private Optional<Machine> finishWipe(String tenantId, String machineId, Criteria wipe, Update update) {
        Criteria machine = Criteria.where(TENANT_ID_FIELD).is(tenantId).and(MACHINE_ID_FIELD).is(machineId);
        Criteria machineWithWipe = new Criteria().andOperator(machine, wipe);
        Query query = new Query(machineWithWipe);
        Instant now = Instant.now();
        update.set(UPDATED_AT_FIELD, now);
        FindAndModifyOptions returnNew = FindAndModifyOptions.options().returnNew(true);
        Machine finished = mongoTemplate.findAndModify(query, update, returnNew, Machine.class);
        return Optional.ofNullable(finished);
    }

    // No index serves "any fact blank": the filter runs server side over the tenant's machines, once per backfill run
    @Override
    public List<Machine> findDueForFleetHostFacts(String tenantId, Instant checkedBefore, int limit) {
        Assert.hasText(tenantId, "tenantId must not be blank");
        Assert.notNull(checkedBefore, "checkedBefore must not be null");
        Assert.isTrue(limit > 0, "limit must be positive");
        Criteria missingAnyFact = new Criteria().orOperator(FLEET_HOST_FACTS.stream()
                .map(fact -> blank(fact.path()))
                .toArray(Criteria[]::new));
        Criteria due = new Criteria().orOperator(
                Criteria.where(HOST_FACTS_CHECKED_AT_FIELD).is(null),
                Criteria.where(HOST_FACTS_CHECKED_AT_FIELD).lt(checkedBefore));
        Query query = new Query(new Criteria().andOperator(
                Criteria.where(TENANT_ID_FIELD).is(tenantId),
                Criteria.where(STATUS_FIELD).nin(DeviceStatus.FROZEN),
                missingAnyFact,
                due))
                .with(Sort.by(Sort.Direction.ASC, HOST_FACTS_CHECKED_AT_FIELD, MACHINE_ID_FIELD))
                .limit(limit);
        return mongoTemplate.find(query, Machine.class);
    }

    // Blank as the Fleet host facts writer's guard reads it: absent, null or empty
    private static Criteria blank(String path) {
        return new Criteria().orOperator(Criteria.where(path).is(null), Criteria.where(path).is(""));
    }

    @Override
    public boolean isSortableField(String field) {
        return field != null && SORTABLE_FIELDS.contains(field.trim());
    }

    @Override
    public String getDefaultSortField() {
        return DEFAULT_SORT_FIELD;
    }

    private static Optional<Criteria> osTypeOrCriteria(Collection<OsType> osTypeScope) {
        List<OsType> valid = osTypeScope == null ? List.of() : osTypeScope.stream().filter(Objects::nonNull).toList();
        return valid.isEmpty() ? Optional.empty()
                : Optional.of(Criteria.where(OS_TYPE_FIELD).in(valid));
    }

    private static Criteria softwareManageableCriteria(Collection<PackageManagerType> manageableBy) {
        List<Criteria> anyManageable = new ArrayList<>();
        anyManageable.add(Criteria.where(PACKAGE_MANAGERS_FIELD).exists(false));
        manageableBy.forEach(manager -> anyManageable.add(
                Criteria.where(PACKAGE_MANAGERS_FIELD + "." + manager.name()).in(PackageManagerState.MANAGEABLE)));
        return new Criteria().orOperator(anyManageable.toArray(new Criteria[0]));
    }

}
