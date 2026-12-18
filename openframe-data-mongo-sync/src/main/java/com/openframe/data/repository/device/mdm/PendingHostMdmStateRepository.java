package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.HostDiskEncryptionFacts;
import com.openframe.data.document.device.mdm.HostMdmFacts;
import com.openframe.data.document.device.mdm.PendingHostMdmState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Slf4j
@Repository
@RequiredArgsConstructor
public class PendingHostMdmStateRepository {

    private static final String ID = "_id";
    private static final String TENANT_ID = "tenantId";
    private static final String FLEET_HOST_ID = "fleetHostId";
    private static final String HOST_MDM = "hostMdm";
    private static final String DISK_ENCRYPTION = "diskEncryption";
    private static final String HOST_MDM_UPDATED_AT = "hostMdm.fleetUpdatedAt";
    private static final String DISK_ENCRYPTION_UPDATED_AT = "diskEncryption.fleetUpdatedAt";

    private final MongoTemplate mongoTemplate;

    public void keepHostMdm(String tenantId, long fleetHostId, HostMdmFacts facts) {
        Instant updatedAt = facts.getFleetUpdatedAt();
        keepLatest(tenantId, fleetHostId, HOST_MDM, HOST_MDM_UPDATED_AT, facts, updatedAt);
    }

    public void keepDiskEncryption(String tenantId, long fleetHostId, HostDiskEncryptionFacts facts) {
        Instant updatedAt = facts.getFleetUpdatedAt();
        keepLatest(tenantId, fleetHostId, DISK_ENCRYPTION, DISK_ENCRYPTION_UPDATED_AT, facts, updatedAt);
    }

    public List<PendingHostMdmState> findPending(String tenantId, int limit) {
        Query query = Query.query(Criteria.where(TENANT_ID).is(tenantId))
                .with(Sort.by(ID))
                .limit(limit);
        return mongoTemplate.find(query, PendingHostMdmState.class);
    }

    public void removeApplied(PendingHostMdmState applied) {
        Instant hostMdmUpdatedAt = updatedAtOf(applied.getHostMdm());
        Instant diskEncryptionUpdatedAt = updatedAtOf(applied.getDiskEncryption());
        Query query = Query.query(Criteria.where(ID).is(applied.getId())
                .and(TENANT_ID).is(applied.getTenantId())
                .and(HOST_MDM_UPDATED_AT).is(hostMdmUpdatedAt)
                .and(DISK_ENCRYPTION_UPDATED_AT).is(diskEncryptionUpdatedAt));
        mongoTemplate.remove(query, PendingHostMdmState.class);
    }

    public void removeHost(String tenantId, long fleetHostId) {
        Query query = Query.query(Criteria.where(ID).is(PendingHostMdmState.idOf(tenantId, fleetHostId))
                .and(TENANT_ID).is(tenantId));
        mongoTemplate.remove(query, PendingHostMdmState.class);
    }

    private void keepLatest(String tenantId, long fleetHostId, String field, String updatedAtField, Object facts,
                            Instant updatedAt) {
        String id = PendingHostMdmState.idOf(tenantId, fleetHostId);
        Criteria olderOrMissing = new Criteria().orOperator(
                Criteria.where(updatedAtField).is(null),
                Criteria.where(updatedAtField).lt(updatedAt));
        Query query = Query.query(Criteria.where(ID).is(id).and(TENANT_ID).is(tenantId).andOperator(olderOrMissing));
        Update update = new Update()
                .set(field, facts)
                .setOnInsert(FLEET_HOST_ID, fleetHostId);
        try {
            mongoTemplate.upsert(query, update, PendingHostMdmState.class);
        } catch (DuplicateKeyException newerKept) {
            log.debug("A newer {} of Fleet host {} of tenantId={} is already pending", field, fleetHostId, tenantId);
        }
    }

    private static Instant updatedAtOf(HostMdmFacts facts) {
        return facts == null ? null : facts.getFleetUpdatedAt();
    }

    private static Instant updatedAtOf(HostDiskEncryptionFacts facts) {
        return facts == null ? null : facts.getFleetUpdatedAt();
    }
}
