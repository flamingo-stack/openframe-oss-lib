package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.FleetHostDeletion;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class FleetHostDeletionRepository {

    private static final String ID = "_id";
    private static final String TENANT_ID = "tenantId";
    private static final String MACHINE_ID = "machineId";
    private static final String ENROLLMENT_ID = "enrollmentId";
    private static final String FLEET_HOST_ID = "fleetHostId";
    private static final String REQUESTED_AT = "requestedAt";
    private static final String ATTEMPTS = "attempts";
    private static final String NEXT_ATTEMPT_AT = "nextAttemptAt";

    private final MongoTemplate mongoTemplate;

    public void request(String tenantId, String machineId, String enrollmentId, long fleetHostId, Instant at) {
        Query query = Query.query(Criteria.where(ID).is(FleetHostDeletion.idOf(tenantId, machineId))
                .and(TENANT_ID).is(tenantId));
        Update update = new Update()
                .set(ENROLLMENT_ID, enrollmentId)
                .set(FLEET_HOST_ID, fleetHostId)
                .setOnInsert(MACHINE_ID, machineId)
                .setOnInsert(REQUESTED_AT, at)
                .setOnInsert(ATTEMPTS, 0);
        mongoTemplate.upsert(query, update, FleetHostDeletion.class);
    }

    public List<FleetHostDeletion> findDue(String tenantId, Instant requestedBefore, Instant now, int limit) {
        Criteria due = new Criteria().orOperator(
                Criteria.where(NEXT_ATTEMPT_AT).is(null),
                Criteria.where(NEXT_ATTEMPT_AT).lte(now));
        Query query = Query.query(Criteria.where(TENANT_ID).is(tenantId)
                        .and(REQUESTED_AT).lte(requestedBefore)
                        .andOperator(due))
                .with(Sort.by(REQUESTED_AT))
                .limit(limit);
        return mongoTemplate.find(query, FleetHostDeletion.class);
    }

    public void retryAt(FleetHostDeletion deletion, Instant nextAttemptAt) {
        Query query = Query.query(Criteria.where(ID).is(deletion.getId()).and(TENANT_ID).is(deletion.getTenantId()));
        Update update = new Update().inc(ATTEMPTS, 1).set(NEXT_ATTEMPT_AT, nextAttemptAt);
        mongoTemplate.updateFirst(query, update, FleetHostDeletion.class);
    }

    public void waitUntil(FleetHostDeletion deletion, Instant nextAttemptAt) {
        Query query = Query.query(Criteria.where(ID).is(deletion.getId()).and(TENANT_ID).is(deletion.getTenantId()));
        mongoTemplate.updateFirst(query, new Update().set(NEXT_ATTEMPT_AT, nextAttemptAt), FleetHostDeletion.class);
    }

    public void remove(FleetHostDeletion deletion) {
        Query query = Query.query(Criteria.where(ID).is(deletion.getId())
                .and(TENANT_ID).is(deletion.getTenantId())
                .and(FLEET_HOST_ID).is(deletion.getFleetHostId()));
        mongoTemplate.remove(query, FleetHostDeletion.class);
    }
}
