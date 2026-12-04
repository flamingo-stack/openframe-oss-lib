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

import static org.apache.commons.lang3.StringUtils.EMPTY;
import static org.springframework.data.domain.Sort.Direction.ASC;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.limit;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.match;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.sort;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.stage;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.unwind;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/** Reads profile results only for the current Fleet connection of each PC. */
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
    private static final List<String> VISIBLE_STATUSES = names(List.of(WindowsProfileStatus.values()));
    private static final List<String> CONNECTED = DeviceStatus.CONNECTED.stream().map(Enum::name).toList();
    private static final AggregationOptions READ_ON_PRIMARY = AggregationOptions.builder()
            .readPreference(ReadPreference.primary()).build();

    private final MongoTemplate mongo;

    public List<Row> page(String tenant, String profileId, Collection<WindowsProfileStatus> statuses,
                          String afterMachineId, int size) {
        Criteria rows = visibleRows(tenant, names(statuses)).and(PROFILE_ID).is(profileId);
        if (afterMachineId != null) {
            rows.and(MACHINE_ID).gt(afterMachineId);
        }
        var stages = new ArrayList<AggregationOperation>();
        stages.add(match(rows));
        stages.add(sort(ASC, MACHINE_ID));
        stages.addAll(assignedMachine(tenant));
        stages.add(limit(size));
        return aggregate(stages, Row.class);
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
                .append(STATUS, field(STATUS))).append("count", new Document("$sum", 1)))));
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

    private <T> List<T> aggregate(List<AggregationOperation> stages, Class<T> projection) {
        String collection = mongo.getCollectionName(WindowsProfileDeviceStatus.class);
        return mongo.aggregate(newAggregation(stages).withOptions(READ_ON_PRIMARY), collection, projection)
                .getMappedResults();
    }

    private List<AggregationOperation> assignedMachine(String tenant) {
        return List.of(currentConnection(tenant), unwind(CONNECTION), profileLookup(tenant, null), unwind(PROFILE),
                machineLookup(tenant), unwind(MACHINE));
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

    private AggregationOperation machineLookup(String tenant) {
        Document connected = new Document(TENANT, tenant).append(STATUS, new Document("$in", CONNECTED));
        Document selected = new Document("$expr", new Document("$in", List.of(field(ORGANIZATION), "$$customers")));
        return lookup(Machine.class, MACHINE_ID, MACHINE_ID, MACHINE,
                new Document("customers", field(PROFILE + "." + ORGANIZATIONS)),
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

    private static Map<String, Map<WindowsProfileStatus, Integer>> groupCounts(List<Document> totals) {
        Map<String, Map<WindowsProfileStatus, Integer>> byProfile = new HashMap<>();
        totals.forEach(total -> addCount(byProfile, total));
        return byProfile;
    }

    private static void addCount(Map<String, Map<WindowsProfileStatus, Integer>> totals, Document total) {
        Document id = total.get(ID, Document.class);
        var counts = totals.computeIfAbsent(id.getString(PROFILE_ID), ignored -> new EnumMap<>(WindowsProfileStatus.class));
        counts.put(WindowsProfileStatus.valueOf(id.getString(STATUS)), total.getInteger("count"));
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
}
