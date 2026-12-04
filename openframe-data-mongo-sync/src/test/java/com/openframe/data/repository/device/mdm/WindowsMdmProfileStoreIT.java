package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.MdmProfileSeverity;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsMdmProfile.PendingAssignment;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import org.bson.Document;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.ACTIVE;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.CREATING;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.DELETING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
@SpringBootTest(classes = WindowsMdmProfileStoreIT.StoreApplication.class)
@Execution(CONCURRENT)
class WindowsMdmProfileStoreIT extends BaseMongoIntegrationTest {

    private static final Instant ENABLED_AT = Instant.parse("2026-12-01T22:00:00Z");
    private static final Instant DELAYED_FAILURE_AT = ENABLED_AT.plusSeconds(10);
    private static final Instant SETTINGS_SAVED_AT = ENABLED_AT.plusSeconds(20);
    private static final String LEASE = "lease";
    private static final MdmProfileIncidentRule ORIGINAL = new MdmProfileIncidentRule(
            true, MdmProfileSeverity.HIGH, true, "required", null);
    private static final MdmProfileIncidentRule EDITED = new MdmProfileIncidentRule(
            true, MdmProfileSeverity.MEDIUM, true, "triage", "technician");

    @Autowired
    private WindowsMdmProfileStore store;

    @Autowired
    private MongoTemplate mongo;

    @Test
    void storesAutomaticTicketSettingsInsideTheTenantPolicyAndProfileRules() {
        String tenant = UUID.randomUUID().toString();
        WindowsMdmProfile profile = insert(tenant, ORIGINAL);

        store.saveTenantFailurePolicy(tenant, EDITED);
        store.applyTenantFailurePolicyToActiveProfiles(tenant, EDITED, SETTINGS_SAVED_AT);

        Document policy = mongo.findById(tenant, Document.class, "windows_mdm_profile_failure_policies");
        assertThat(policy).isNotNull();
        Document storedProfile = mongo.findById(profile.getId(), Document.class, mongo.getCollectionName(WindowsMdmProfile.class));
        assertThat(storedProfile).isNotNull();
        assertThat(storedProfile)
                .containsEntry("automaticTicketEnabledAt", Date.from(ENABLED_AT))
                .doesNotContainKeys("locUris", "incidentRuleUpdatedAt");
        assertThat(storedProfile.get("incidentRule", Document.class)).isEqualTo(policy.get("rule", Document.class));
        assertThat(policy.get("rule", Document.class))
                .doesNotContainKeys("createTicket", "ticketStatusId", "ticketAssigneeId")
                .containsEntry("automaticTicket", new Document("enabled", true)
                        .append("statusId", "triage").append("assigneeId", "technician"));
        assertThat(store.findTenantFailurePolicy(tenant)).contains(EDITED);
    }

    @Test
    void individualEditingKeepsDelayedFailuresEligibleWhenTicketCreationWasAlreadyEnabled() {
        WindowsMdmProfile original = insert(UUID.randomUUID().toString(), ORIGINAL);
        String tenant = original.getTenantId();
        String profileId = original.getId();

        boolean updated = store.update(tenant, profileId, LEASE, List.of("customer"), Optional.of(EDITED), SETTINGS_SAVED_AT);

        assertThat(updated).isTrue();
        WindowsMdmProfile stored = read(original);
        assertThat(stored.getIncidentRule()).isEqualTo(EDITED);
        assertThat(stored.getOrganizationIds()).containsExactly("customer");
        assertThat(stored.getAutomaticTicketEnabledAt()).isEqualTo(ENABLED_AT).isBefore(DELAYED_FAILURE_AT);
    }

    @Test
    void bulkDefaultsKeepTheEnablementBoundaryOfEachAlreadyEnabledProfile() {
        String tenant = UUID.randomUUID().toString();
        WindowsMdmProfile alreadyEnabled = insert(tenant, ORIGINAL);
        WindowsMdmProfile newlyEnabled = insert(tenant, MdmProfileIncidentRule.DEFAULT);
        WindowsMdmProfile otherTenant = insert(UUID.randomUUID().toString(), ORIGINAL);

        store.applyTenantFailurePolicyToActiveProfiles(tenant, EDITED, SETTINGS_SAVED_AT);

        assertThat(read(alreadyEnabled).getIncidentRule()).isEqualTo(EDITED);
        assertThat(read(alreadyEnabled).getAutomaticTicketEnabledAt()).isEqualTo(ENABLED_AT).isBefore(DELAYED_FAILURE_AT);
        assertThat(read(newlyEnabled).getIncidentRule()).isEqualTo(EDITED);
        assertThat(read(newlyEnabled).getAutomaticTicketEnabledAt()).isEqualTo(SETTINGS_SAVED_AT).isAfter(DELAYED_FAILURE_AT);
        assertThat(read(otherTenant).getIncidentRule()).isEqualTo(ORIGINAL);
    }

    @Test
    void restoringTicketCreationStartsANewEligibilityWindow() {
        WindowsMdmProfile original = insert(UUID.randomUUID().toString(), ORIGINAL);
        String tenant = original.getTenantId();
        String profileId = original.getId();

        store.applyTenantFailurePolicyToActiveProfiles(tenant, MdmProfileIncidentRule.DEFAULT, ENABLED_AT.plusSeconds(5));
        store.update(tenant, profileId, LEASE, List.of("customer"), Optional.of(EDITED), SETTINGS_SAVED_AT);

        assertThat(read(original).getAutomaticTicketEnabledAt()).isEqualTo(SETTINGS_SAVED_AT).isAfter(DELAYED_FAILURE_AT);
    }

    @Test
    void expiredLeaseLeavesPendingAssignmentForTheNextOwnerToCommit() {
        WindowsMdmProfile original = insert(UUID.randomUUID().toString(), MdmProfileIncidentRule.DEFAULT);
        String tenant = original.getTenantId();
        String profileId = original.getId();
        String nextOwner = "reconciler";
        var pending = new PendingAssignment(List.of("added"), EDITED, SETTINGS_SAVED_AT);
        assertThat(store.stageAssignment(tenant, profileId, LEASE, pending)).isTrue();
        assertThat(store.stageAssignment(tenant, profileId, LEASE, pending)).isFalse();
        assertThat(read(original).getIncidentRule()).isEqualTo(MdmProfileIncidentRule.DEFAULT);

        Instant recoveredAt = SETTINGS_SAVED_AT.plusSeconds(180);
        assertThat(store.acquire(tenant, profileId, ACTIVE, nextOwner, recoveredAt, recoveredAt.plusSeconds(120)))
                .get().extracting(WindowsMdmProfile::getPendingAssignment).isEqualTo(pending);
        store.discardAssignment(tenant, profileId, LEASE);
        assertThat(store.commitAssignment(tenant, profileId, LEASE, pending)).isEmpty();
        assertThat(store.commitAssignment(UUID.randomUUID().toString(), profileId, nextOwner, pending)).isEmpty();
        WindowsMdmProfile stored = store.commitAssignment(tenant, profileId, nextOwner, pending).orElseThrow();

        assertThat(stored).isEqualTo(read(original));
        assertThat(stored.getOrganizationIds()).containsExactly("added");
        assertThat(stored.getIncidentRule()).isEqualTo(EDITED);
        assertThat(stored.getAutomaticTicketEnabledAt()).isEqualTo(SETTINGS_SAVED_AT);
        assertThat(stored.getPendingAssignment()).isNull();
    }

    @Test
    void acquire_profileWithoutGeneration_incrementsItForEachLeaseOwner() {
        // setup
        WindowsMdmProfile profile = insert(UUID.randomUUID().toString(), MdmProfileIncidentRule.DEFAULT);
        String tenant = profile.getTenantId();
        String profileId = profile.getId();
        mongo.getCollection("windows_mdm_profiles").updateOne(new Document("_id", profileId),
                new Document("$unset", new Document("assignmentGeneration", true)));
        Instant firstLeaseAt = SETTINGS_SAVED_AT.plusSeconds(180);
        Instant firstLeaseUntil = firstLeaseAt.plusSeconds(120);

        // execution
        WindowsMdmProfile first = store.acquire(tenant, profileId, ACTIVE, "first", firstLeaseAt, firstLeaseUntil).orElseThrow();
        var blocked = store.acquire(tenant, profileId, ACTIVE, "blocked", firstLeaseAt, firstLeaseUntil);
        WindowsMdmProfile second = store.acquire(tenant, profileId, ACTIVE, "second", firstLeaseUntil,
                firstLeaseUntil.plusSeconds(120)).orElseThrow();

        // verifications
        assertThat(first.getAssignmentGeneration()).isPositive();
        assertThat(blocked).isEmpty();
        assertThat(second.getAssignmentGeneration()).isGreaterThan(first.getAssignmentGeneration());
        assertThat(read(profile).getAssignmentGeneration()).isEqualTo(second.getAssignmentGeneration());
    }

    @Test
    void bulkDefaultsSupersedeTheStagedRuleAndPreserveThePendingCustomers() {
        WindowsMdmProfile original = insert(UUID.randomUUID().toString(), ORIGINAL);
        String tenant = original.getTenantId();
        String profileId = original.getId();
        var pending = new PendingAssignment(List.of("added"), EDITED, SETTINGS_SAVED_AT);
        assertThat(store.stageAssignment(tenant, profileId, LEASE, pending)).isTrue();

        store.applyTenantFailurePolicyToActiveProfiles(tenant, MdmProfileIncidentRule.DEFAULT, SETTINGS_SAVED_AT.plusSeconds(5));

        assertThat(read(original).getPendingAssignment())
                .isEqualTo(new PendingAssignment(List.of("added"), null, SETTINGS_SAVED_AT));
        WindowsMdmProfile stored = store.commitAssignment(tenant, profileId, LEASE, pending).orElseThrow();
        assertThat(stored).isEqualTo(read(original));
        assertThat(stored.getOrganizationIds()).containsExactly("added");
        assertThat(stored.getIncidentRule()).isEqualTo(MdmProfileIncidentRule.DEFAULT);
        assertThat(stored.getAutomaticTicketEnabledAt()).isNull();
    }

    @Test
    void failureLookupIncludesReservationsAndIgnoresOtherTenantsAndDeletingProfiles() {
        String tenant = UUID.randomUUID().toString();
        WindowsMdmProfile active = insert(tenant, ORIGINAL);
        WindowsMdmProfile reserved = insert(tenant, ORIGINAL, CREATING);
        WindowsMdmProfile deleting = insert(tenant, ORIGINAL, DELETING);

        assertThat(store.forFailure(tenant, active.getId())).isPresent();
        assertThat(store.forFailure(tenant, reserved.getId())).isPresent();
        assertThat(store.active(tenant, reserved.getId())).isEmpty();
        assertThat(store.forFailure(tenant, deleting.getId())).isEmpty();
        assertThat(store.forFailure(UUID.randomUUID().toString(), reserved.getId())).isEmpty();
    }

    private WindowsMdmProfile insert(String tenant, MdmProfileIncidentRule rule) {
        return insert(tenant, rule, ACTIVE);
    }

    private WindowsMdmProfile insert(String tenant, MdmProfileIncidentRule rule, WindowsMdmProfile.State state) {
        String id = UUID.randomUUID().toString();
        return store.reserve(WindowsMdmProfile.builder().id(id).tenantId(tenant).nameKey(id).state(state)
                .leaseOwner(LEASE).leaseUntil(SETTINGS_SAVED_AT.plusSeconds(120))
                .createdAt(ENABLED_AT).automaticTicketEnabledAt(ENABLED_AT).incidentRule(rule).build());
    }

    private WindowsMdmProfile read(WindowsMdmProfile profile) {
        return store.active(profile.getTenantId(), profile.getId()).orElseThrow();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @ComponentScan(basePackageClasses = WindowsMdmProfileStore.class,
            excludeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = SpringBootConfiguration.class))
    static class StoreApplication {
    }
}
