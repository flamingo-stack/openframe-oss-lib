package com.openframe.data.repository.ticket;

import com.mongodb.ReadPreference;
import com.mongodb.client.result.UpdateResult;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.Ticket.Fields;
import com.openframe.data.document.ticket.TicketOwnerType;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

// The projections' ticket writes; TicketRepository is tenant-aware and absent in the shared stream, so each names the tenant.
@Repository
@RequiredArgsConstructor
public class TicketProjectionRepository {

    // From the primary: a lagging secondary could count 0 or miss items, and the event would skip a real update.
    private static final ReadPreference PRIMARY = ReadPreference.primary();
    private static final String FIELD_KIND = "kind";
    private static final String FIELD_TENANT_ID = "tenantId";
    private static final String FIELD_MACHINE_ID = "machineId";
    private static final String FIELD_ORGANIZATION_ID = "organizationId";
    private static final String FIELD_OWNER_TYPE = "owner.ticketOwnerType";
    private static final String FIELD_OWNER_MACHINE_ID = "owner.machineId";
    private static final String FIELD_OWNER_ORGANIZATION_ID = "owner.organizationId";
    private static final String FIELD_OWNER_PERSON_ID = "owner.personId";

    private final MongoOperations mongoOperations;

    public Optional<String> findMachineOrganizationId(String tenantId, String machineId) {
        Query query = new Query(Criteria.where(FIELD_TENANT_ID).is(tenantId).and(FIELD_MACHINE_ID).is(machineId));
        query.fields().include(FIELD_ORGANIZATION_ID);
        query.withReadPreference(PRIMARY);
        return Optional.ofNullable(mongoOperations.findOne(query, Machine.class)).map(Machine::getOrganizationId);
    }

    public long updateOrganizationName(String tenantId, String organizationId, String organizationName) {
        Criteria outdatedNames = matchTicketsToUpdateOrganizationName(tenantId, organizationId, organizationName);
        Query query = new Query(outdatedNames);
        Update update = new Update().set(Fields.organizationName, organizationName);
        UpdateResult result = mongoOperations.updateMulti(query, update, Ticket.class);
        return result.getModifiedCount();
    }

    public long countTicketsToUpdateOrganizationName(String tenantId, String organizationId, String organizationName, int limit) {
        Criteria outdatedNames = matchTicketsToUpdateOrganizationName(tenantId, organizationId, organizationName);
        Query query = new Query(outdatedNames).limit(limit);
        query.withReadPreference(PRIMARY);
        return mongoOperations.count(query, Ticket.class);
    }

    // One batch in _id order after lastId (null for the first); returns its last _id, or null when none is left.
    public String updateOrganizationNameBatch(String tenantId,
                                              String organizationId,
                                              String organizationName,
                                              String lastId,
                                              int batchSize) {
        Criteria outdatedNames = matchTicketsToUpdateOrganizationName(tenantId, organizationId, organizationName);
        List<String> batchIds = findIdsAfter(outdatedNames, lastId, batchSize);
        if (batchIds.isEmpty()) {
            return null;
        }
        Criteria batchNames = matchTicketsToUpdateOrganizationName(tenantId, organizationId, organizationName)
                .and(Fields.id).in(batchIds);
        Query query = new Query(batchNames);
        Update update = new Update().set(Fields.organizationName, organizationName);
        mongoOperations.updateMulti(query, update, Ticket.class);
        return batchIds.getLast();
    }

    // The user's full name is both the assignee's and the resolver's name; each is matched by its own field.
    public long updateUserNames(String tenantId, String userId, String userName) {
        Criteria outdatedAssignedNames = matchTicketsToUpdateAssignedName(tenantId, userId, userName);
        Query assignedQuery = new Query(outdatedAssignedNames);
        Update assignedUpdate = new Update().set(Fields.assignedName, userName);
        UpdateResult assigned = mongoOperations.updateMulti(assignedQuery, assignedUpdate, Ticket.class);

        Criteria outdatedResolvedByNames = matchTicketsToUpdateResolvedByName(tenantId, userId, userName);
        Query resolvedQuery = new Query(outdatedResolvedByNames);
        Update resolvedUpdate = new Update().set(Fields.resolvedByName, userName);
        UpdateResult resolved = mongoOperations.updateMulti(resolvedQuery, resolvedUpdate, Ticket.class);

        return assigned.getModifiedCount() + resolved.getModifiedCount();
    }

    public long countTicketsToUpdateUserName(String tenantId, String userId, String userName, int limit) {
        Criteria outdatedNames = matchTicketsToUpdateUserName(tenantId, userId, userName);
        Query query = new Query(outdatedNames).limit(limit);
        query.withReadPreference(PRIMARY);
        return mongoOperations.count(query, Ticket.class);
    }

    // One batch of tickets with either name outdated, in _id order after lastId; returns its last _id, or null when none is left.
    public String updateUserNamesBatch(String tenantId, String userId, String userName, String lastId, int batchSize) {
        Criteria outdatedNames = matchTicketsToUpdateUserName(tenantId, userId, userName);
        List<String> batchIds = findIdsAfter(outdatedNames, lastId, batchSize);
        if (batchIds.isEmpty()) {
            return null;
        }
        Criteria batchAssignedNames = matchTicketsToUpdateAssignedName(tenantId, userId, userName)
                .and(Fields.id).in(batchIds);
        Query assignedQuery = new Query(batchAssignedNames);
        Update assignedUpdate = new Update().set(Fields.assignedName, userName);
        mongoOperations.updateMulti(assignedQuery, assignedUpdate, Ticket.class);

        Criteria batchResolvedNames = matchTicketsToUpdateResolvedByName(tenantId, userId, userName)
                .and(Fields.id).in(batchIds);
        Query resolvedQuery = new Query(batchResolvedNames);
        Update resolvedUpdate = new Update().set(Fields.resolvedByName, userName);
        mongoOperations.updateMulti(resolvedQuery, resolvedUpdate, Ticket.class);
        return batchIds.getLast();
    }

    public long updateDeviceHostname(String tenantId, String machineId, String deviceName) {
        Criteria ticketsToUpdate = matchTicketsToUpdateDeviceHostname(tenantId, machineId, deviceName);
        Query query = new Query(ticketsToUpdate);
        Update update = new Update().set(Fields.deviceHostname, deviceName);
        UpdateResult result = mongoOperations.updateMulti(query, update, Ticket.class);
        return result.getModifiedCount();
    }

    public long countTicketsToUpdateDeviceHostname(String tenantId, String machineId, String deviceName, int limit) {
        Criteria ticketsToUpdate = matchTicketsToUpdateDeviceHostname(tenantId, machineId, deviceName);
        Query query = new Query(ticketsToUpdate).limit(limit);
        query.withReadPreference(PRIMARY);
        return mongoOperations.count(query, Ticket.class);
    }

    // One batch in _id order after lastId (null for the first); returns its last _id, or null when none is left.
    public String updateDeviceHostnameBatch(String tenantId, String machineId, String deviceName, String lastId, int batchSize) {
        Criteria ticketsToUpdate = matchTicketsToUpdateDeviceHostname(tenantId, machineId, deviceName);
        List<String> batchIds = findIdsAfter(ticketsToUpdate, lastId, batchSize);
        if (batchIds.isEmpty()) {
            return null;
        }
        Criteria batchTickets = matchTicketsToUpdateDeviceHostname(tenantId, machineId, deviceName)
                .and(Fields.id).in(batchIds);
        Query query = new Query(batchTickets);
        Update update = new Update().set(Fields.deviceHostname, deviceName);
        mongoOperations.updateMulti(query, update, Ticket.class);
        return batchIds.getLast();
    }

    // Only the id, tenant and title of a reconcile batch's tickets, across tenants.
    public List<Ticket> findTitles(Collection<String> tenantIds, Collection<String> ticketIds) {
        Criteria batchTickets = Criteria.where(Fields.tenantId).in(tenantIds)
                .and(Fields.id).in(ticketIds);
        Query query = new Query(batchTickets);
        query.fields().include(Fields.id, Fields.tenantId, Fields.title);
        query.withReadPreference(PRIMARY);
        return mongoOperations.find(query, Ticket.class);
    }

    /** The tenant's status of the given kind, for example its ARCHIVED status; empty when the tenant has none. */
    public Optional<String> findStatusId(String tenantId, TicketStatusKind kind) {
        Criteria status = Criteria.where(Fields.tenantId).is(tenantId).and(FIELD_KIND).is(kind);
        Query query = new Query(status);
        query.withReadPreference(PRIMARY);
        TicketStatusDefinition found = mongoOperations.findOne(query, TicketStatusDefinition.class);
        return Optional.ofNullable(found).map(TicketStatusDefinition::getId);
    }

    public long archiveClientTicketsOfOtherOrganizations(String tenantId, String machineId, String organizationId,
                                                         String archivedStatusId) {
        Criteria leftBehind = matchOpenClientTicketsOfOtherOrganizations(tenantId, machineId, organizationId);
        UpdateResult result = mongoOperations.updateMulti(new Query(leftBehind), archive(archivedStatusId), Ticket.class);
        return result.getModifiedCount();
    }

    public long countClientTicketsOfOtherOrganizations(String tenantId, String machineId, String organizationId, int limit) {
        Criteria leftBehind = matchOpenClientTicketsOfOtherOrganizations(tenantId, machineId, organizationId);
        Query query = new Query(leftBehind).limit(limit);
        query.withReadPreference(PRIMARY);
        return mongoOperations.count(query, Ticket.class);
    }

    // One batch in _id order after lastId (null for the first); returns its last _id, or null when none is left.
    public String archiveClientTicketsOfOtherOrganizationsBatch(String tenantId, String machineId, String organizationId,
                                                                String archivedStatusId, String lastId, int batchSize) {
        Criteria leftBehind = matchOpenClientTicketsOfOtherOrganizations(tenantId, machineId, organizationId);
        List<String> batchIds = findIdsAfter(leftBehind, lastId, batchSize);
        if (batchIds.isEmpty()) {
            return null;
        }
        Criteria batchTickets = matchOpenClientTicketsOfOtherOrganizations(tenantId, machineId, organizationId)
                .and(Fields.id).in(batchIds);
        mongoOperations.updateMulti(new Query(batchTickets), archive(archivedStatusId), Ticket.class);
        return batchIds.getLast();
    }

    // The same write as the bulk archive of the lifecycle service: status, kind and the update stamp.
    private static Update archive(String archivedStatusId) {
        return new Update()
                .set(Fields.statusId, archivedStatusId)
                .set(Fields.statusKind, TicketStatusKind.ARCHIVED)
                .set(Fields.updatedAt, Instant.now());
    }

    private static Criteria matchOpenClientTicketsOfOtherOrganizations(String tenantId, String machineId,
                                                                        String organizationId) {
        return Criteria.where(Fields.tenantId).is(tenantId)
                .and(FIELD_OWNER_TYPE).is(TicketOwnerType.CLIENT)
                .and(FIELD_OWNER_MACHINE_ID).is(machineId)
                .and(FIELD_OWNER_PERSON_ID).is(null)
                // $nin, not two $ne: a second ne on the same field replaces the first; null also matches a missing snapshot.
                .and(FIELD_OWNER_ORGANIZATION_ID).nin(Arrays.asList(null, organizationId))
                .and(Fields.statusKind).ne(TicketStatusKind.ARCHIVED);
    }

    private List<String> findIdsAfter(Criteria criteria, String lastId, int batchSize) {
        if (lastId != null) {
            criteria.and(Fields.id).gt(lastId);
        }
        Query query = new Query(criteria).with(Sort.by(Fields.id)).limit(batchSize);
        query.fields().include(Fields.id);
        query.withReadPreference(PRIMARY);
        return mongoOperations.find(query, Ticket.class).stream()
                .map(Ticket::getId)
                .toList();
    }

    private static Criteria matchTicketsToUpdateOrganizationName(String tenantId, String organizationId,
                                                                 String organizationName) {
        return Criteria.where(Fields.tenantId).is(tenantId)
                .and(Fields.organizationId).is(organizationId)
                .and(Fields.organizationName).ne(organizationName);
    }

    private static Criteria matchTicketsToUpdateDeviceHostname(String tenantId, String machineId, String deviceName) {
        return Criteria.where(Fields.tenantId).is(tenantId)
                .and(Fields.deviceId).is(machineId)
                .and(Fields.deviceHostname).ne(deviceName);
    }

    private static Criteria matchTicketsToUpdateAssignedName(String tenantId, String userId, String userName) {
        return Criteria.where(Fields.tenantId).is(tenantId)
                .and(Fields.assignedTo).is(userId)
                .and(Fields.assignedName).ne(userName);
    }

    private static Criteria matchTicketsToUpdateResolvedByName(String tenantId, String userId, String userName) {
        return Criteria.where(Fields.tenantId).is(tenantId)
                .and(Fields.resolvedById).is(userId)
                .and(Fields.resolvedByName).ne(userName);
    }

    private static Criteria matchTicketsToUpdateUserName(String tenantId, String userId, String userName) {
        Criteria assigned = Criteria.where(Fields.assignedTo).is(userId).and(Fields.assignedName).ne(userName);
        Criteria resolved = Criteria.where(Fields.resolvedById).is(userId).and(Fields.resolvedByName).ne(userName);
        return Criteria.where(Fields.tenantId).is(tenantId).orOperator(assigned, resolved);
    }
}
