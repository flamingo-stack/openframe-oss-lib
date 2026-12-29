package com.openframe.data.model;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClientOwnerCriteriaTest {

    private static final String MACHINE = "machine-1";
    private static final String CUSTOMER = "org-b";
    private static final String PERSON = "profile-1";
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");

    @Test
    void deviceBranch_deviceWithACustomer_deviceCustomerSnapshotOrNoneAndNoStoredPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);
        Document expected = new Document("owner.machineId", MACHINE)
                .append("owner.organizationId", new Document("$in", Arrays.asList(CUSTOMER, null)))
                .append("owner.personId", null);

        // execution
        Document branch = ClientOwnerCriteria.deviceBranch(scope).getCriteriaObject();

        // verifications
        assertThat(branch).isEqualTo(expected);
    }

    @Test
    void deviceBranch_deviceWithoutACustomer_deviceAndNoStoredPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, null, null);
        Document expected = new Document("owner.machineId", MACHINE).append("owner.personId", null);

        // execution
        Document branch = ClientOwnerCriteria.deviceBranch(scope).getCriteriaObject();

        // verifications
        assertThat(branch).isEqualTo(expected);
    }

    @Test
    void deviceBranch_somebodySignedIn_sameAsForNobody() {
        // setup
        ClientOwnerScope nobody = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);
        ClientOwnerScope somebody = nobody.withPerson(PERSON);

        // execution
        Document branch = ClientOwnerCriteria.deviceBranch(somebody).getCriteriaObject();

        // verifications
        assertThat(branch).isEqualTo(ClientOwnerCriteria.deviceBranch(nobody).getCriteriaObject());
    }

    @Test
    void deviceBranchSinceAssignment_deviceAssignedToItsCustomerAtSomeTime_itemsFromThenOn() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);

        // execution
        Document branch = ClientOwnerCriteria.deviceBranchSinceAssignment(scope).getCriteriaObject();

        // verifications
        assertThat(branch)
                .containsEntry("owner.machineId", MACHINE)
                .containsEntry("owner.personId", null)
                .containsEntry("createdAt", new Document("$gte", ASSIGNED_AT));
    }

    @Test
    void deviceBranchSinceAssignment_noAssignmentDate_sameAsTheDeviceBranch() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null);

        // execution
        Document branch = ClientOwnerCriteria.deviceBranchSinceAssignment(scope).getCriteriaObject();

        // verifications
        assertThat(branch).isEqualTo(ClientOwnerCriteria.deviceBranch(scope).getCriteriaObject());
    }

    @Test
    void personBranch_somebodySignedIn_itemsThatStoreThatPersonAndNothingElse() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT).withPerson(PERSON);

        // execution
        Document branch = ClientOwnerCriteria.personBranch(scope).getCriteriaObject();

        // verifications
        assertThat(branch).isEqualTo(new Document("owner.personId", PERSON));
    }

    @Test
    void personBranch_nobodySignedIn_refusedBecauseItWouldMatchEveryItemWithoutAPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);

        // execution
        IllegalStateException refusal =
                assertThrows(IllegalStateException.class, () -> ClientOwnerCriteria.personBranch(scope));

        // verifications
        assertThat(refusal.getMessage()).contains("nobody is signed in");
    }

    @Test
    void hasPersonBranch_somebodySignedIn_true() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT).withPerson(PERSON);

        // execution
        boolean hasPersonBranch = ClientOwnerCriteria.hasPersonBranch(scope);

        // verifications
        assertThat(hasPersonBranch).isTrue();
    }

    @Test
    void hasPersonBranch_nobodySignedIn_false() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);

        // execution
        boolean hasPersonBranch = ClientOwnerCriteria.hasPersonBranch(scope);

        // verifications
        assertThat(hasPersonBranch).isFalse();
    }

    @Test
    void visibleTo_nobodySignedIn_onlyTheDeviceBranchSinceAssignment() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);

        // execution
        Document visible = ClientOwnerCriteria.visibleTo(scope).getCriteriaObject();

        // verifications
        assertThat(visible).isEqualTo(ClientOwnerCriteria.deviceBranchSinceAssignment(scope).getCriteriaObject());
    }

    @Test
    void visibleTo_somebodySignedIn_theirItemsOrTheDeviceItemsThatStoreNoPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT).withPerson(PERSON);
        Document personBranch = new Document("owner.personId", PERSON);
        Document deviceBranch = ClientOwnerCriteria.deviceBranchSinceAssignment(scope).getCriteriaObject();

        // execution
        Document visible = ClientOwnerCriteria.visibleTo(scope).getCriteriaObject();

        // verifications
        assertThat(visible).containsOnlyKeys("$or");
        assertThat(visible.getList("$or", Document.class)).isEqualTo(List.of(personBranch, deviceBranch));
    }
}
