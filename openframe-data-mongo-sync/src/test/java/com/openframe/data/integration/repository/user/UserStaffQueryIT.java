package com.openframe.data.integration.repository.user;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.AccessIntegrationTestApplication;
import com.openframe.data.repository.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Who a staff broadcast selects, with users stored the way the roles phase stores them. */
@SpringBootTest(classes = AccessIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class UserStaffQueryIT extends BaseMongoIntegrationTest {

    @Autowired
    private UserRepository repository;
    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void reset() {
        mongoTemplate.remove(new Query(), User.class);
    }

    @Test
    @DisplayName("Given a legacy admin, an Owner, a Technician with no legacy roles and a removed Technician, then the staff query returns the three active ones and the legacy query misses the Technician")
    void staffQuery_findsTechniciansWithoutLegacyRoles() {
        mongoTemplate.insert(user("legacy-admin", List.of(UserRole.ADMIN), null, UserStatus.ACTIVE));
        mongoTemplate.insert(user("owner", List.of(UserRole.OWNER), "OWNER", UserStatus.ACTIVE));
        mongoTemplate.insert(user("tech-a", List.of(), "TECHNICIAN", UserStatus.ACTIVE));
        mongoTemplate.insert(user("tech-gone", List.of(), "TECHNICIAN", UserStatus.DELETED));

        List<UserRole> admins = List.of(UserRole.ADMIN, UserRole.OWNER);
        assertThat(repository.findStaffByLegacyRolesInOrAssignedAndStatus(admins, UserStatus.ACTIVE))
                .extracting(User::getId).containsExactlyInAnyOrder("legacy-admin", "owner", "tech-a");
        assertThat(repository.findByRolesInAndStatus(admins, UserStatus.ACTIVE))
                .extracting(User::getId).containsExactlyInAnyOrder("legacy-admin", "owner");
    }

    @Test
    @DisplayName("Given a Technician limited to A, when C is added twice and an Admin is targeted, then the Technician holds A and C once and the Admin is untouched")
    void addCustomerToScope_isAtomicAndOnlyForLimitedPeople() {
        mongoTemplate.insert(user("tech-a", List.of(), "TECHNICIAN", UserStatus.ACTIVE));
        mongoTemplate.insert(user("admin-a", List.of(UserRole.ADMIN), "ADMIN", UserStatus.ACTIVE));

        assertThat(repository.addCustomerToScope("tech-a", "org-c")).isTrue();
        assertThat(repository.addCustomerToScope("tech-a", "org-c")).isFalse();
        assertThat(repository.addCustomerToScope("admin-a", "org-c")).isFalse();

        assertThat(repository.findById("tech-a").orElseThrow().getAccess().getScope().getOrganizationIds())
                .containsExactly("org-a", "org-c");
        assertThat(repository.findById("admin-a").orElseThrow().getAccess().getScope().getOrganizationIds())
                .containsExactly("org-a");
    }

    private static User user(String id, List<UserRole> roles, String roleId, UserStatus status) {
        User user = new User();
        user.setId(id);
        user.setEmail(id + "@example.com");
        user.setRoles(new java.util.ArrayList<>(roles));
        user.setStatus(status);
        if (roleId != null) {
            user.setAccess(AccessAssignment.builder().roleId(roleId)
                    .scope(ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS).organizationIds(List.of("org-a")).build())
                    .build());
        }
        return user;
    }
}
