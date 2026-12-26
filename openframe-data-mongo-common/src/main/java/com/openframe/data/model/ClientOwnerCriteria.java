package com.openframe.data.model;

import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

public final class ClientOwnerCriteria {

    public static final String OWNER_MACHINE_ID = "owner.machineId";
    public static final String OWNER_ORGANIZATION_ID = "owner.organizationId";
    public static final String OWNER_PERSON_ID = "owner.personId";
    public static final String CREATED_AT = "createdAt";

    private ClientOwnerCriteria() {
    }

    public static Criteria visibleTo(ClientOwnerScope scope) {
        Criteria deviceBranch = deviceBranchSinceAssignment(scope);
        if (!hasPersonBranch(scope)) {
            return deviceBranch;
        }
        Criteria personBranch = personBranch(scope);
        return new Criteria().orOperator(personBranch, deviceBranch);
    }

    public static boolean hasPersonBranch(ClientOwnerScope scope) {
        return scope.getPersonId() != null;
    }

    public static Criteria personBranch(ClientOwnerScope scope) {
        String personId = scope.getPersonId();
        if (personId == null) {
            throw new IllegalStateException("No person branch for a scope where nobody is signed in");
        }
        return Criteria.where(OWNER_PERSON_ID).is(personId);
    }

    public static Criteria deviceBranch(ClientOwnerScope scope) {
        String machineId = scope.getMachineId();
        String organizationId = scope.getOrganizationId();
        Criteria ofDevice = Criteria.where(OWNER_MACHINE_ID).is(machineId).and(OWNER_PERSON_ID).is(null);
        if (organizationId == null) {
            return ofDevice;
        }
        List<String> customerOrNoSnapshot = Arrays.asList(organizationId, null);
        return ofDevice.and(OWNER_ORGANIZATION_ID).in(customerOrNoSnapshot);
    }

    public static Criteria deviceBranchSinceAssignment(ClientOwnerScope scope) {
        Criteria ofDevice = deviceBranch(scope);
        Instant assignedAt = scope.getOrganizationAssignedAt();
        return assignedAt == null ? ofDevice : ofDevice.and(CREATED_AT).gte(assignedAt);
    }
}
