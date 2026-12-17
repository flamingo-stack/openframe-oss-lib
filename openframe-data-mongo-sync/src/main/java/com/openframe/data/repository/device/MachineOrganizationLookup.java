package com.openframe.data.repository.device;

import com.openframe.data.document.device.Machine;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads the customer each device belongs to now, so a record a device produces can carry it (RBAC decision 4).
 */
public final class MachineOrganizationLookup {

    private static final String TENANT_ID_FIELD = "tenantId";
    private static final String MACHINE_ID_FIELD = "machineId";
    private static final String ORGANIZATION_ID_FIELD = "organizationId";

    private MachineOrganizationLookup() {
    }

    /**
     * The current customer of each given device, by machine id, in one query. A device that does not exist or has no
     * customer has no entry.
     */
    public static Map<String, String> currentOrganizations(MongoOperations mongo, String tenantId,
                                                           Collection<String> machineIds) {
        List<String> ids = machineIds == null ? List.of() : machineIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Criteria criteria = Criteria.where(MACHINE_ID_FIELD).in(ids).and(ORGANIZATION_ID_FIELD).ne(null);
        if (StringUtils.hasText(tenantId)) {
            criteria = criteria.and(TENANT_ID_FIELD).is(tenantId);
        }
        Query query = new Query(criteria);
        query.fields().include(MACHINE_ID_FIELD).include(ORGANIZATION_ID_FIELD);
        Map<String, String> organizationByMachine = new HashMap<>();
        for (Machine machine : mongo.find(query, Machine.class)) {
            organizationByMachine.putIfAbsent(machine.getMachineId(), machine.getOrganizationId());
        }
        return organizationByMachine;
    }

    /**
     * The distinct customers of the given devices, sorted, for a record that covers several devices (RBAC decision 11).
     * A device with no known customer adds nothing.
     */
    public static List<String> distinctOrganizations(Map<String, String> organizationByMachine,
                                                     Collection<String> machineIds) {
        if (machineIds == null) {
            return List.of();
        }
        return machineIds.stream()
                .filter(Objects::nonNull)
                .map(organizationByMachine::get)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
    }
}
