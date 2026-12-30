package com.openframe.data.repository.access;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.access.AccessSettings;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.AccessIntegrationTestApplication;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.InvitationRepository;
import com.openframe.data.repository.user.UserRepository;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexResolver;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The roles collection and the access assignment on users, invitations and API keys, against a real MongoDB.
 */
@SpringBootTest(classes = AccessIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class RoleRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-a";
    private static final String OTHER_TENANT = "tenant-b";

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private RoleRepository repository;

    @Autowired
    private UserRepository users;

    @Autowired
    private InvitationRepository invitations;

    @Autowired
    private ApiKeyRepository apiKeys;

    @Autowired
    private AccessSettingsRepository accessSettings;

    @BeforeEach
    void clean() {
        mongoTemplate.dropCollection(Role.class);
        mongoTemplate.dropCollection(User.class);
        mongoTemplate.dropCollection(Invitation.class);
        mongoTemplate.dropCollection(ApiKey.class);
        mongoTemplate.dropCollection(AccessSettings.class);
        RoleIndexes.ensure(mongoTemplate);
    }

    @Test
    void theExplicitIndexesAndTheAnnotatedOnesAreTheSame() {
        IndexResolver annotated = new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext());

        annotated.resolveIndexFor(Role.class).forEach(mongoTemplate.indexOps(Role.class)::createIndex);
        RoleIndexes.ensure(mongoTemplate);

        assertThat(mongoTemplate.indexOps(Role.class).getIndexInfo()).extracting(IndexInfo::getName)
                .containsExactlyInAnyOrder("_id_", Role.TENANT_NAME_INDEX, Role.TENANT_OVERRIDES_INDEX);
    }

    @Test
    void aRoleIsFoundOnlyInItsTenant() {
        Role saved = repository.save(role(TENANT, "Helpdesk", Map.of("TICKETS", "MANAGE")));

        assertThat(repository.findByTenantIdAndId(TENANT, saved.getId())).get()
                .extracting(Role::getLevels).isEqualTo(Map.of("TICKETS", "MANAGE"));
        assertThat(repository.findByTenantIdAndId(OTHER_TENANT, saved.getId())).isEmpty();
    }

    @Test
    void aTenantsRolesAreListedByNameAndCounted() {
        repository.save(role(TENANT, "Senior tech", Map.of()));
        repository.save(role(TENANT, "Helpdesk", Map.of()));
        repository.save(role(OTHER_TENANT, "Billing", Map.of()));

        assertThat(repository.findByTenantIdOrderByNameAsc(TENANT)).extracting(Role::getName)
                .containsExactly("Helpdesk", "Senior tech");
        assertThat(repository.countByTenantId(TENANT)).isEqualTo(2);
        assertThat(repository.existsByTenantIdAndName(TENANT, "Helpdesk")).isTrue();
        assertThat(repository.existsByTenantIdAndName(OTHER_TENANT, "Helpdesk")).isFalse();
    }

    @Test
    void aRoleNameIsUniqueWithinATenantOnly() {
        repository.save(role(TENANT, "Helpdesk", Map.of()));
        repository.save(role(OTHER_TENANT, "Helpdesk", Map.of()));

        assertThatThrownBy(() -> repository.save(role(TENANT, "Helpdesk", Map.of())))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aRoleNameIsUniqueIgnoringCase() {
        repository.save(role(TENANT, "Helpdesk", Map.of()));

        assertThat(repository.existsByTenantIdAndName(TENANT, "HELPDESK")).isTrue();
        assertThatThrownBy(() -> repository.save(role(TENANT, "helpdesk", Map.of())))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void twoEditorsSavingTheSameRoleCannotOverwriteEachOther() {
        String id = repository.save(role(TENANT, "Helpdesk", Map.of())).getId();
        Role first = repository.findByTenantIdAndId(TENANT, id).orElseThrow();
        Role second = repository.findByTenantIdAndId(TENANT, id).orElseThrow();
        first.setDescription("first");
        repository.save(first);
        second.setDescription("second");

        assertThatThrownBy(() -> repository.save(second)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(repository.findByTenantIdAndId(TENANT, id)).get()
                .extracting(Role::getDescription).isEqualTo("first");
    }

    @Test
    void aSavedRoleCarriesItsDates() {
        Role saved = repository.save(role(TENANT, "Helpdesk", Map.of()));

        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();
    }

    @Test
    void aRoleIsDeletedOnlyInItsTenant() {
        String id = repository.save(role(TENANT, "Helpdesk", Map.of())).getId();

        assertThat(repository.deleteByTenantIdAndId(OTHER_TENANT, id)).isZero();
        assertThat(repository.deleteByTenantIdAndId(TENANT, id)).isEqualTo(1);
        assertThat(repository.findByTenantIdAndId(TENANT, id)).isEmpty();
    }

    @Test
    void aTenantHasAtMostOneEditedCopyOfEachBuiltInRole() {
        Role technician = role(TENANT, "Technician", Map.of("BILLING", "VIEW"));
        technician.setOverrides("TECHNICIAN");
        repository.save(technician);
        Role otherTenant = role(OTHER_TENANT, "Technician", Map.of());
        otherTenant.setOverrides("TECHNICIAN");
        repository.save(otherTenant);
        repository.save(role(TENANT, "Custom one", Map.of()));
        repository.save(role(TENANT, "Custom two", Map.of()));
        Role duplicate = role(TENANT, "Technician copy", Map.of());
        duplicate.setOverrides("TECHNICIAN");

        assertThat(repository.findByTenantIdAndOverrides(TENANT, "TECHNICIAN")).get()
                .extracting(Role::getLevels).isEqualTo(Map.of("BILLING", "VIEW"));
        assertThat(repository.findByTenantIdAndOverrides(TENANT, "READ_ONLY")).isEmpty();
        assertThatThrownBy(() -> repository.save(duplicate)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void anAreaTheLibDoesNotKnowStillLoads() {
        Role saved = repository.save(role(TENANT, "Future", Map.of("DEVICES", "VIEW", "SOMETHING_NEW", "MANAGE")));

        assertThat(repository.findByTenantIdAndId(TENANT, saved.getId())).get().extracting(Role::getLevels)
                .isEqualTo(Map.of("DEVICES", "VIEW", "SOMETHING_NEW", "MANAGE"));
    }

    @Test
    void theAccessAssignmentRoundTripsOnUsersInvitationsAndKeys() {
        AccessAssignment access = AccessAssignment.builder()
                .roleId("TECHNICIAN")
                .scope(ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS).organizationIds(List.of("org-1")).build())
                .build();
        mongoTemplate.save(User.builder().id("u-1").tenantId(TENANT).email("a@x.io").access(access).build());
        mongoTemplate.save(Invitation.builder().id("i-1").tenantId(TENANT).email("b@x.io").access(access).build());
        mongoTemplate.save(ApiKey.builder().keyId("k-1").tenantId(TENANT).userId("u-1").access(access).build());

        assertThat(mongoTemplate.findById("u-1", User.class).getAccess()).isEqualTo(access);
        assertThat(mongoTemplate.findById("i-1", Invitation.class).getAccess()).isEqualTo(access);
        assertThat(mongoTemplate.findById("k-1", ApiKey.class).getAccess()).isEqualTo(access);
    }

    @Test
    void aDocumentWrittenBeforeRbacLoadsWithoutAnAssignment() {
        mongoTemplate.getCollection("users").insertOne(new Document("_id", "legacy").append("tenantId", TENANT)
                .append("email", "c@x.io").append("roles", List.of("ADMIN")).append("status", "ACTIVE"));

        User legacy = mongoTemplate.findById("legacy", User.class);

        assertThat(legacy.getAccess()).isNull();
        assertThat(legacy.getRoles()).extracting(Enum::name).containsExactly("ADMIN");
    }

    @Test
    void customRolesAreCountedWithoutTheEditedBuiltIns() {
        Role technician = role(TENANT, "Technician", Map.of());
        technician.setOverrides("TECHNICIAN");
        repository.save(technician);
        repository.save(role(TENANT, "Helpdesk", Map.of()));
        repository.save(role(OTHER_TENANT, "Billing", Map.of()));

        assertThat(repository.countByTenantIdAndOverridesIsNull(TENANT)).isEqualTo(1);
    }

    @Test
    void theHoldersOfARoleAreCountedInTheTenant() {
        AccessAssignment helpdesk = AccessAssignment.builder().roleId("r-1").build();
        mongoTemplate.save(User.builder().id("u-1").tenantId(TENANT).email("a@x.io").access(helpdesk).build());
        mongoTemplate.save(User.builder().id("u-2").tenantId(TENANT).email("b@x.io").access(helpdesk)
                .status(UserStatus.DELETED).build());
        mongoTemplate.save(User.builder().id("u-3").tenantId(OTHER_TENANT).email("c@x.io").access(helpdesk).build());
        mongoTemplate.save(Invitation.builder().id("i-1").tenantId(TENANT).email("d@x.io").access(helpdesk).build());
        mongoTemplate.save(Invitation.builder().id("i-2").tenantId(TENANT).email("e@x.io").access(helpdesk)
                .status(InvitationStatus.ACCEPTED).build());
        mongoTemplate.save(ApiKey.builder().keyId("k-1").tenantId(TENANT).userId("u-1").access(helpdesk)
                .enabled(false).build());

        mongoTemplate.save(User.builder().id("u-4").tenantId(TENANT).email("f@x.io")
                .access(AccessAssignment.builder().roleId("r-2").build()).build());

        assertThat(users.countHoldersByRole(TENANT, List.of("r-1", "r-2", "r-3"), "ACTIVE"))
                .containsExactlyInAnyOrder(new RoleHolderCount("r-1", 1), new RoleHolderCount("r-2", 1));
        assertThat(invitations.countHoldersByRole(TENANT, List.of("r-1"), "PENDING"))
                .containsExactly(new RoleHolderCount("r-1", 1));
        assertThat(apiKeys.countHoldersByRole(TENANT, List.of("r-1", "r-2")))
                .containsExactly(new RoleHolderCount("r-1", 1));
    }

    @Test
    void peopleAndInvitationsFromBeforeRbacAreCountedForTheRoleTheirLegacyRolesMean() {
        mongoTemplate.save(User.builder().id("owner").tenantId(TENANT).email("o@x.io")
                .roles(List.of(UserRole.OWNER, UserRole.ADMIN)).build());
        mongoTemplate.save(User.builder().id("admin").tenantId(TENANT).email("a@x.io")
                .roles(List.of(UserRole.ADMIN)).build());
        mongoTemplate.save(User.builder().id("blank").tenantId(TENANT).email("b@x.io")
                .access(AccessAssignment.builder().roleId(" ").build()).roles(List.of(UserRole.ADMIN)).build());
        mongoTemplate.save(User.builder().id("stored").tenantId(TENANT).email("s@x.io")
                .access(AccessAssignment.builder().roleId("r-1").build()).build());
        mongoTemplate.save(User.builder().id("stored-wins").tenantId(TENANT).email("w@x.io")
                .access(AccessAssignment.builder().roleId("r-1").build()).roles(List.of(UserRole.OWNER)).build());
        mongoTemplate.save(User.builder().id("removed").tenantId(TENANT).email("r@x.io")
                .roles(List.of(UserRole.OWNER)).status(UserStatus.DELETED).build());
        mongoTemplate.save(User.builder().id("no-role").tenantId(TENANT).email("n@x.io").roles(List.of()).build());
        mongoTemplate.save(User.builder().id("elsewhere").tenantId(OTHER_TENANT).email("e@x.io")
                .roles(List.of(UserRole.ADMIN)).build());
        mongoTemplate.save(Invitation.builder().id("i-legacy").tenantId(TENANT).email("i@x.io")
                .roles(List.of(UserRole.ADMIN)).build());
        mongoTemplate.save(Invitation.builder().id("i-stored").tenantId(TENANT).email("j@x.io")
                .access(AccessAssignment.builder().roleId("r-1").build()).roles(List.of(UserRole.ADMIN)).build());

        assertThat(users.countHoldersByRole(TENANT, List.of("OWNER", "ADMIN", "r-1"), "ACTIVE"))
                .containsExactlyInAnyOrder(new RoleHolderCount("OWNER", 1), new RoleHolderCount("ADMIN", 2),
                        new RoleHolderCount("r-1", 2));
        assertThat(users.countHoldersByRole(TENANT, List.of("OWNER"), "DELETED"))
                .containsExactly(new RoleHolderCount("OWNER", 1));
        assertThat(invitations.countHoldersByRole(TENANT, List.of("ADMIN", "r-1"), "PENDING"))
                .containsExactlyInAnyOrder(new RoleHolderCount("ADMIN", 1), new RoleHolderCount("r-1", 1));
    }

    @Test
    void aTenantsAccessSettingsAreReadByTenant() {
        accessSettings.save(AccessSettings.builder().tenantId(TENANT).defaultPreset("READ_ONLY_ALL_CUSTOMERS").build());

        assertThat(accessSettings.findFirstByTenantId(TENANT)).get().extracting(AccessSettings::preset)
                .isEqualTo(AccessPreset.READ_ONLY_ALL_CUSTOMERS);
        assertThat(accessSettings.findFirstByTenantId(OTHER_TENANT)).isEmpty();
    }

    @Test
    void onlyEnabledKeysWithTheirOwnRoleAreCheckedAgainstTheirOwner() {
        AccessAssignment technician = AccessAssignment.builder().roleId("TECHNICIAN").build();
        mongoTemplate.save(ApiKey.builder().keyId("k-own").tenantId(TENANT).userId("u-1").enabled(true)
                .access(technician).build());
        mongoTemplate.save(ApiKey.builder().keyId("k-inherits").tenantId(TENANT).userId("u-1").enabled(true).build());
        mongoTemplate.save(ApiKey.builder().keyId("k-off").tenantId(TENANT).userId("u-1").enabled(false)
                .access(technician).build());
        mongoTemplate.save(ApiKey.builder().keyId("k-other").tenantId(TENANT).userId("u-2").enabled(true)
                .access(technician).build());

        assertThat(apiKeys.findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(TENANT, "u-1"))
                .extracting(ApiKey::getKeyId).containsExactly("k-own");
        assertThat(apiKeys.findByTenantIdAndEnabledTrueAndAccessIsNotNull(TENANT))
                .extracting(ApiKey::getKeyId).containsExactlyInAnyOrder("k-own", "k-other");
    }

    @Test
    void aPersonOrAnInvitationIsFoundByIdOnlyInItsTenant() {
        mongoTemplate.save(User.builder().id("u-1").tenantId(TENANT).email("a@x.io").build());
        mongoTemplate.save(Invitation.builder().id("i-1").tenantId(TENANT).email("b@x.io").build());

        assertThat(users.findByTenantIdAndId(TENANT, "u-1")).isPresent();
        assertThat(users.findByTenantIdAndId(OTHER_TENANT, "u-1")).isEmpty();
        assertThat(invitations.findByTenantIdAndId(TENANT, "i-1")).isPresent();
        assertThat(invitations.findByTenantIdAndId(OTHER_TENANT, "i-1")).isEmpty();
    }

    @Test
    void aRemovedPersonsKeysAreDisabledWithTheReason() {
        mongoTemplate.save(ApiKey.builder().keyId("k-1").tenantId(TENANT).userId("u-1").enabled(true).build());
        mongoTemplate.save(ApiKey.builder().keyId("k-2").tenantId(OTHER_TENANT).userId("u-1").enabled(true).build());

        assertThat(apiKeys.disableAllByTenantIdAndUserId(TENANT, "u-1", Instant.now())).isEqualTo(1);

        ApiKey disabled = mongoTemplate.findById("k-1", ApiKey.class);
        assertThat(disabled.isEnabled()).isFalse();
        assertThat(disabled.getDisabledReason()).isEqualTo(ApiKeyDisabledReason.OWNER_REMOVED);
        assertThat(mongoTemplate.findById("k-2", ApiKey.class).isEnabled()).isTrue();
    }

    private static Role role(String tenantId, String name, Map<String, String> levels) {
        return Role.builder().tenantId(tenantId).name(name).levels(new LinkedHashMap<>(levels)).build();
    }
}
