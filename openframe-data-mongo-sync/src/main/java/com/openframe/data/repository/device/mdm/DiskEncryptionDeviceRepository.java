package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import com.openframe.data.service.mdm.WindowsMdmMachines;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.group;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.match;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

@Repository
@RequiredArgsConstructor
public class DiskEncryptionDeviceRepository {

    private static final String MACHINE_ID = "machineId";
    private static final String ORGANIZATION_ID = "organizationId";
    private static final String ID = "_id";
    private static final String COUNT = "count";

    private final MongoTemplate mongoTemplate;

    public List<Machine> page(String tenantId, Collection<String> organizationIds, Collection<DiskEncryptionState> states,
                              String afterMachineId, int size) {
        if (isEmpty(organizationIds) || isEmpty(states)) {
            return List.of();
        }
        Criteria devices = devices(tenantId, organizationIds, states);
        Criteria after = hasText(afterMachineId)
                ? new Criteria().andOperator(devices, Criteria.where(MACHINE_ID).gt(afterMachineId))
                : devices;
        Query query = Query.query(after).with(Sort.by(Sort.Direction.ASC, MACHINE_ID)).limit(size);
        return mongoTemplate.find(query, Machine.class);
    }

    public long count(String tenantId, Collection<String> organizationIds, Collection<DiskEncryptionState> states) {
        if (isEmpty(organizationIds) || isEmpty(states)) {
            return 0;
        }
        Query query = Query.query(devices(tenantId, organizationIds, states));
        return mongoTemplate.count(query, Machine.class);
    }

    public Map<String, Integer> countByOrganization(String tenantId, Collection<DiskEncryptionState> states) {
        if (isEmpty(states)) {
            return Map.of();
        }
        Criteria devices = new Criteria().andOperator(WindowsMdmMachines.inMdm(tenantId), anyOf(states));
        Aggregation counts = newAggregation(match(devices), group(ORGANIZATION_ID).count().as(COUNT));
        List<Document> rows = mongoTemplate.aggregate(counts, Machine.class, Document.class).getMappedResults();
        Map<String, Integer> byOrganization = new HashMap<>();
        rows.stream()
                .filter(row -> row.getString(ID) != null)
                .forEach(row -> byOrganization.put(row.getString(ID), row.getInteger(COUNT)));
        return byOrganization;
    }

    private static Criteria devices(String tenantId, Collection<String> organizationIds,
                                    Collection<DiskEncryptionState> states) {
        return new Criteria().andOperator(WindowsMdmMachines.inMdm(tenantId),
                Criteria.where(ORGANIZATION_ID).in(organizationIds), anyOf(states));
    }

    private static Criteria anyOf(Collection<DiskEncryptionState> states) {
        Criteria[] each = states.stream().map(DiskEncryptionStates::in).toArray(Criteria[]::new);
        return new Criteria().orOperator(each);
    }
}
