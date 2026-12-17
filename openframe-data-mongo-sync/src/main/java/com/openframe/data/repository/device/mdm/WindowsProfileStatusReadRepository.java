package com.openframe.data.repository.device.mdm;

import com.mongodb.ReadPreference;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.ACTIVE;
import static org.apache.commons.lang3.StringUtils.EMPTY;
import static org.springframework.data.domain.Sort.Direction.ASC;
import static org.springframework.data.domain.Sort.Direction.DESC;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.DEFAULT_CONTEXT;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.count;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.facet;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.group;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.project;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.limit;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.match;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.sort;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.stage;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.unwind;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

/** Reads current Fleet profile results for device views and the workspace profile list. */
@Repository
@RequiredArgsConstructor
public class WindowsProfileStatusReadRepository {

    private static final String TENANT = "tenantId";
    private static final String PROFILE_ID = "profileUuid";
    private static final String MACHINE_ID = "machineId";
    private static final String STATUS = "status";
    private static final String ORGANIZATION = "organizationId";
    private static final String PROFILE = "profile";
    private static final String MACHINE = "machine";
    private static final String CONNECTION = "connection";
    private static final String ID = "_id";
    private static final String ORGANIZATIONS = "organizationIds";
    private static final String FLEET_ID = "fleetHostId";
    private static final String REMOVED = "removed";
    private static final String AGENT_TOOL_ID = "agentToolId";
    private static final String TOOL_TYPE = "toolType";
    private static final String FLEET_LOOKUP_ID = "fleetId";
    private static final String CONNECTED_AT = "connectedAt";
    private static final String STATUS_ID = "statusId";
    private static final String COUNT = "count";
    private static final String STATE = "state";
    private static final String NAME_KEY = "nameKey";
    private static final String PROFILE_COUNTS = "profileCounts";
    private static final String PAGE = "page";
    private static final String TOTAL = "total";
    private static final String IN_OPERATOR = "$in";
    private static final List<String> VISIBLE_STATUSES = names(List.of(WindowsProfileStatus.values()));
    private static final List<String> CONNECTED = DeviceStatus.CONNECTED.stream().map(Enum::name).toList();
    private static final AggregationOptions READ_ON_PRIMARY = AggregationOptions.builder()
            .readPreference(ReadPreference.primary()).build();

    private final MongoTemplate mongo;

    public ProfilePage pageProfiles(String tenantId, ProfilePageQuery page) {
        List<AggregationOperation> stages = profilePageStages(tenantId, page);
        List<Document> result = mongo.aggregate(newAggregation(stages).withOptions(READ_ON_PRIMARY),
                mongo.getCollectionName(WindowsMdmProfile.class), Document.class).getMappedResults();
        return new ProfilePage(readPageProfiles(result), readFilteredCount(result));
    }

    public List<Row> page(String tenant, String profileId, Collection<WindowsProfileStatus> statuses,
                          String afterMachineId, int size) {
        return page(tenant, profileId, statuses, List.of(), afterMachineId, size);
    }

    public List<Row> page(String tenant, String profileId, Collection<WindowsProfileStatus> statuses,
                          List<String> organizationIds, String afterMachineId, int size) {
        Criteria rows = profileDeviceRows(tenant, profileId, names(statuses));
        if (hasText(afterMachineId)) {
            rows.and(MACHINE_ID).gt(afterMachineId);
        }
        var stages = new ArrayList<AggregationOperation>();
        stages.add(match(rows));
        stages.add(sort(ASC, MACHINE_ID));
        stages.addAll(assignedMachine(tenant, organizationIds));
        stages.add(limit(size));
        return aggregate(stages, Row.class);
    }

    public int countDevices(String tenant, String profileId, Collection<WindowsProfileStatus> statuses,
                            List<String> organizationIds) {
        List<AggregationOperation> stages = new ArrayList<>();
        List<String> matchingStatuses = isEmpty(statuses) ? VISIBLE_STATUSES : names(statuses);
        stages.add(match(profileDeviceRows(tenant, profileId, matchingStatuses)));
        stages.addAll(assignedMachine(tenant, organizationIds));
        stages.add(count().as(COUNT));
        return aggregate(stages, Document.class).stream().findFirst()
                .map(result -> Math.toIntExact(result.get(COUNT, Number.class).longValue()))
                .orElse(0);
    }

    public List<Row> failedDevice(String tenant, String profileId, String machineId) {
        Criteria row = visibleRows(tenant, List.of(WindowsProfileStatus.FAILED.name()))
                .and(PROFILE_ID).is(profileId).and(MACHINE_ID).is(machineId);
        var stages = new ArrayList<AggregationOperation>();
        stages.add(match(row));
        stages.addAll(assignedMachine(tenant));
        stages.add(limit(1));
        return aggregate(stages, Row.class);
    }

    public Map<String, Map<WindowsProfileStatus, Integer>> counts(String tenant, Collection<String> profileIds) {
        Criteria rows = visibleRows(tenant, VISIBLE_STATUSES).and(PROFILE_ID).in(profileIds);
        var stages = new ArrayList<AggregationOperation>();
        stages.add(match(rows));
        stages.addAll(assignedMachine(tenant));
        stages.add(stage(new Document("$group", new Document(ID, new Document(PROFILE_ID, field(PROFILE_ID))
                .append(STATUS, field(STATUS))).append(COUNT, new Document("$sum", 1)))));
        return groupCounts(aggregate(stages, Document.class));
    }

    public List<Row> deviceRows(String tenant, String machineId, String customer) {
        Criteria rows = visibleRows(tenant, VISIBLE_STATUSES).and(MACHINE_ID).is(machineId);
        var stages = new ArrayList<>(List.of(match(rows), currentConnection(tenant), unwind(CONNECTION)));
        if (customer != null) {
            stages.add(profileLookup(tenant, customer));
            stages.add(exposeProfile());
        }
        return aggregate(stages, Row.class);
    }

    public List<PendingFleetLink> findStatusesReadyToLink(String tenantId, int size) {
        Criteria unlinked = where(TENANT).is(tenantId).and(MACHINE_ID).isNull()
                .orOperator(where(STATUS).in(VISIBLE_STATUSES), where(REMOVED).is(true));
        Criteria hasConnectedHost = where(CONNECTION + "." + STATUS).is(ConnectionStatus.CONNECTED.name())
                .and(CONNECTION + "." + MACHINE_ID).nin(null, EMPTY);
        return aggregate(List.of(match(unlinked), sort(ASC, ID), fleetHostLookupKey(), latestFleetConnection(tenantId),
                unwind(CONNECTION), match(hasConnectedHost), limit(size), pendingLinkProjection()), PendingFleetLink.class);
    }

    private AggregationOperation lookupProfileStatusCounts(String tenant) {
        List<AggregationOperation> stages = List.of(
                match(visibleRows(tenant, VISIBLE_STATUSES)), currentConnection(tenant), unwind(CONNECTION),
                machineLookup(tenant, "$$" + ORGANIZATIONS), unwind(MACHINE), group(STATUS).count().as(COUNT),
                project(COUNT).and(ID).as(STATUS).andExclude(ID));
        return lookup(WindowsProfileDeviceStatus.class, ID, PROFILE_ID, PROFILE_COUNTS,
                new Document(ORGANIZATIONS, field(ORGANIZATIONS)),
                stages.stream().map(operation -> operation.toDocument(DEFAULT_CONTEXT)).toList());
    }

    private <T> List<T> aggregate(List<AggregationOperation> stages, Class<T> projection) {
        String collection = mongo.getCollectionName(WindowsProfileDeviceStatus.class);
        return mongo.aggregate(newAggregation(stages).withOptions(READ_ON_PRIMARY), collection, projection)
                .getMappedResults();
    }

    private List<AggregationOperation> assignedMachine(String tenant) {
        return assignedMachine(tenant, List.of());
    }

    private List<AggregationOperation> assignedMachine(String tenant, List<String> organizationIds) {
        return List.of(currentConnection(tenant), unwind(CONNECTION), profileLookup(tenant, null), unwind(PROFILE),
                machineLookup(tenant, field(PROFILE + "." + ORGANIZATIONS), organizationIds), unwind(MACHINE));
    }

    private List<AggregationOperation> profilePageStages(String tenant, ProfilePageQuery page) {
        List<AggregationOperation> stages = new ArrayList<>();
        stages.add(match(activeProfileFilters(tenant, page)));
        AggregationOperation statusCounts = lookupProfileStatusCounts(tenant);
        boolean filterByStatus = !isEmpty(page.statuses());
        if (filterByStatus) {
            stages.add(statusCounts);
            stages.add(match(where(PROFILE_COUNTS + "." + STATUS).in(page.statuses().stream().map(Enum::name).toList())));
        }
        stages.add(project(ID, NAME_KEY, ORGANIZATIONS, PROFILE_COUNTS));
        stages.add(facet(profileWindow(page, filterByStatus, statusCounts)).as(PAGE).and(count().as(COUNT)).as(TOTAL));
        stages.add(unwind(PAGE, true));
        stages.add(lookup(WindowsMdmProfile.class, PAGE + "." + ID, ID, PROFILE, new Document(),
                List.of(new Document("$match", where(TENANT).is(tenant).and(STATE).is(ACTIVE).getCriteriaObject()))));
        return stages;
    }

    private static AggregationOperation[] profileWindow(ProfilePageQuery page, boolean filterByStatus,
                                                        AggregationOperation statusCounts) {
        List<AggregationOperation> window = new ArrayList<>();
        if (hasText(page.cursor())) {
            window.add(match(nameBoundary(page)));
        }
        window.add(sort(page.backward() ? DESC : ASC, NAME_KEY));
        window.add(limit(page.limit()));
        if (!filterByStatus) {
            window.add(statusCounts);
        }
        window.add(project(ID, PROFILE_COUNTS));
        return window.toArray(AggregationOperation[]::new);
    }

    private static Criteria activeProfileFilters(String tenantId, ProfilePageQuery page) {
        Criteria filters = where(TENANT).is(tenantId).and(STATE).is(ACTIVE);
        if (hasText(page.search())) {
            filters.and(NAME_KEY).regex(Pattern.quote(page.search()));
        }
        if (!isEmpty(page.organizationIds())) {
            filters.and(ORGANIZATIONS).in(page.organizationIds());
        }
        return filters;
    }

    private static Criteria nameBoundary(ProfilePageQuery page) {
        return page.backward() ? where(NAME_KEY).lt(page.cursor()) : where(NAME_KEY).gt(page.cursor());
    }

    private List<CountedProfile> readPageProfiles(List<Document> rows) {
        return rows.stream().filter(row -> !row.getList(PROFILE, Document.class).isEmpty())
                .map(this::readCountedProfile).toList();
    }

    private CountedProfile readCountedProfile(Document row) {
        WindowsMdmProfile profile = mongo.getConverter().read(
                WindowsMdmProfile.class, row.getList(PROFILE, Document.class).getFirst());
        Map<WindowsProfileStatus, Integer> counts = new EnumMap<>(WindowsProfileStatus.class);
        row.get(PAGE, Document.class).getList(PROFILE_COUNTS, Document.class).stream()
                .map(entry -> mongo.getConverter().read(ProfileStatusCount.class, entry))
                .forEach(entry -> counts.put(entry.status(), entry.count()));
        return new CountedProfile(profile, counts);
    }

    private static int readFilteredCount(List<Document> result) {
        return result.stream().findFirst()
                .flatMap(row -> row.getList(TOTAL, Document.class).stream().findFirst())
                .map(row -> Math.toIntExact(((Number) row.get(COUNT)).longValue())).orElse(0);
    }

    private AggregationOperation currentConnection(String tenant) {
        Document sameFleetHost = new Document("$expr",
                new Document("$eq", List.of(field(AGENT_TOOL_ID), "$$" + FLEET_LOOKUP_ID)));
        Document connection = new Document(TENANT, tenant).append(TOOL_TYPE, ToolType.FLEET_MDM.name())
                .append(STATUS, ConnectionStatus.CONNECTED.name());
        return lookup(ToolConnection.class, MACHINE_ID, MACHINE_ID, CONNECTION,
                new Document(FLEET_LOOKUP_ID, new Document("$toString", field(FLEET_ID))),
                List.of(new Document("$match", connection), new Document("$match", sameFleetHost),
                        new Document("$project", new Document(ID, 1))));
    }

    private static AggregationOperation fleetHostLookupKey() {
        return stage(new Document("$set", new Document(FLEET_LOOKUP_ID, new Document("$toString", field(FLEET_ID)))));
    }

    private AggregationOperation latestFleetConnection(String tenantId) {
        Document connection = new Document(TENANT, tenantId).append(TOOL_TYPE, ToolType.FLEET_MDM.name());
        return lookup(ToolConnection.class, FLEET_LOOKUP_ID, AGENT_TOOL_ID, CONNECTION, new Document(),
                List.of(new Document("$match", connection), new Document("$sort", new Document(CONNECTED_AT, -1)
                        .append(ID, 1)), new Document("$limit", 1)));
    }

    private static AggregationOperation pendingLinkProjection() {
        return stage(new Document("$project", new Document(ID, 0).append(STATUS_ID, field(ID))
                .append(MACHINE_ID, field(CONNECTION + "." + MACHINE_ID)).append(FLEET_ID, 1)));
    }

    private AggregationOperation profileLookup(String tenant, String customer) {
        Document active = new Document(TENANT, tenant).append("state", WindowsMdmProfile.State.ACTIVE.name());
        if (customer != null) {
            active.append(ORGANIZATIONS, customer);
        }
        return lookup(WindowsMdmProfile.class, PROFILE_ID, ID, PROFILE, new Document(),
                List.of(new Document("$match", active), new Document("$project", new Document("name", 1)
                        .append(ORGANIZATIONS, 1))));
    }

    private AggregationOperation machineLookup(String tenant, String customers) {
        return machineLookup(tenant, customers, List.of());
    }

    private AggregationOperation machineLookup(String tenant, String customers, List<String> organizationIds) {
        Document connected = new Document(TENANT, tenant).append(STATUS, new Document(IN_OPERATOR, CONNECTED));
        if (!isEmpty(organizationIds)) {
            connected.append(ORGANIZATION, new Document(IN_OPERATOR, organizationIds));
        }
        Document selected = new Document("$expr", new Document(IN_OPERATOR, List.of(field(ORGANIZATION), "$$customers")));
        return lookup(Machine.class, MACHINE_ID, MACHINE_ID, MACHINE,
                new Document("customers", customers),
                List.of(new Document("$match", connected), new Document("$match", selected), new Document("$limit", 1)));
    }

    private AggregationOperation lookup(Class<?> from, String local, String foreign, String as,
                                        Document variables, List<Document> pipeline) {
        return stage(new Document("$lookup", new Document("from", mongo.getCollectionName(from))
                .append("localField", local).append("foreignField", foreign).append("as", as)
                .append("let", variables).append("pipeline", pipeline)));
    }

    private static AggregationOperation exposeProfile() {
        Document profileId = new Document("$arrayElemAt", List.of(field(PROFILE + "." + ID), 0));
        Document profileName = new Document("$arrayElemAt", List.of(field(PROFILE + ".name"), 0));
        return stage(new Document("$set", new Document("exposedProfileId", profileId)
                .append("profileName", new Document("$ifNull", List.of(profileName, field("profileName"))))));
    }

    private static Criteria visibleRows(String tenant, List<String> statuses) {
        return where(TENANT).is(tenant).and(REMOVED).is(false).and(STATUS).in(statuses);
    }

    private static Criteria profileDeviceRows(String tenant, String profileId, List<String> statuses) {
        return visibleRows(tenant, statuses).and(PROFILE_ID).is(profileId);
    }

    private static Map<String, Map<WindowsProfileStatus, Integer>> groupCounts(List<Document> totals) {
        Map<String, Map<WindowsProfileStatus, Integer>> byProfile = new HashMap<>();
        totals.forEach(total -> addCount(byProfile, total));
        return byProfile;
    }

    private static void addCount(Map<String, Map<WindowsProfileStatus, Integer>> totals, Document total) {
        Document id = total.get(ID, Document.class);
        var counts = totals.computeIfAbsent(id.getString(PROFILE_ID), ignored -> new EnumMap<>(WindowsProfileStatus.class));
        counts.put(WindowsProfileStatus.valueOf(id.getString(STATUS)), total.getInteger(COUNT));
    }

    private static List<String> names(Collection<WindowsProfileStatus> statuses) {
        return statuses.stream().map(Enum::name).toList();
    }

    private static String field(String field) {
        return "$" + field;
    }

    /** A PC's current profile result as displayed in OpenFrame. */
    public record Row(String profileUuid, String exposedProfileId, String profileName, String machineId, Machine machine,
                      WindowsProfileStatus status, String detail, Instant updatedAt) {}

    /** Identifies an ordered Fleet status and its now-connected PC in the same workspace. */
    public record PendingFleetLink(String statusId, String machineId, long fleetHostId) {}

    /** Filters and a name boundary for the tenant's active profiles. */
    public record ProfilePageQuery(String search, List<String> organizationIds, List<WindowsProfileStatus> statuses,
                                   String cursor, int limit, boolean backward) {}

    /** A profile and the counters used to include it in the page. */
    public record CountedProfile(WindowsMdmProfile profile, Map<WindowsProfileStatus, Integer> counts) {}

    /** The requested window and the matching profile count across all pages. */
    public record ProfilePage(List<CountedProfile> profiles, int filteredCount) {}
    private record ProfileStatusCount(WindowsProfileStatus status, int count) {}
}
