package com.openframe.api.controller;

import com.openframe.api.dto.access.RoleView;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.service.access.AccessCatalogue;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.api.service.access.MeAccessService;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.tenant.SuperUserResolver;
import com.openframe.data.document.organization.Organization;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.Permissions;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.api.security.AccessAuthentications.customers;
import static com.openframe.api.security.AccessAuthentications.enforce;
import static com.openframe.api.security.AccessAuthentications.modeOff;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The {@code /me} contract, as JSON. The frontend and the e2e tests read {@code authenticated} and
 * {@code user.{id,email,displayName,roles,tenantId,isSuperUser}}: this test fails if any of them disappears, is
 * renamed, or changes type, or if {@code user} grows a field. The access fields are added beside them.
 */
class MeContractTest {

    private static final RelayIdCodec CODEC = new RelayIdCodec();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AuthPrincipal PERSON = AuthPrincipal.builder().id("u1").email("ada@acme.io").firstName("Ada")
            .lastName("Lovelace").roles(List.of("ADMIN")).tenantId("tenant-1").actorType(ActorType.ADMIN).build();

    private final RoleService roleService = mock(RoleService.class);
    private final RolesFeature rolesFeature = mock(RolesFeature.class);
    private final CustomerScopeService customerScopeService = mock(CustomerScopeService.class);
    private final MeController controller = new MeController(new SuperUserResolver(""),
            new MeAccessService(roleService, rolesFeature, customerScopeService, new GraphQLAccessMapper(CODEC)));

    @BeforeEach
    void roles() {
        when(roleService.describeRoles(anyCollection())).thenAnswer(call -> {
            Map<String, RoleView> roles = new HashMap<>();
            for (BuiltInRole role : BuiltInRole.values()) {
                roles.put(role.getId(), RoleView.builder().id(role.getId()).name(role.name()).builtIn(true).build());
            }
            roles.put("helpdesk", RoleView.builder().id("helpdesk").name("Helpdesk").build());
            return roles;
        });
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void existingFields_keepTheirNamesAndTypes() {
        JsonNode me = me(modeOff("u1", "ADMIN"), PERSON);

        assertThat(me.get("authenticated").isBoolean()).isTrue();
        assertThat(me.get("authenticated").booleanValue()).isTrue();
        JsonNode user = me.get("user");
        assertThat(user.isObject()).isTrue();
        assertThat(fieldNames(user)).containsExactlyInAnyOrder(
                "id", "email", "displayName", "roles", "tenantId", "isSuperUser");
        assertThat(user.get("id").isString()).isTrue();
        assertThat(user.get("email").isString()).isTrue();
        assertThat(user.get("displayName").stringValue()).isEqualTo("Ada Lovelace");
        assertThat(user.get("roles").isArray()).isTrue();
        assertThat(user.get("roles").get(0).stringValue()).isEqualTo("ADMIN");
        assertThat(user.get("tenantId").isString()).isTrue();
        assertThat(user.get("isSuperUser").isBoolean()).isTrue();
    }

    @Test
    void newFields_besideTheOldOnes() {
        JsonNode me = me(modeOff("u1", "ADMIN"), PERSON);

        assertThat(fieldNames(me)).containsExactlyInAnyOrder("authenticated", "user", "type", "role", "levels",
                "customers", "permissions", "features");
    }

    @Test
    void modeOffAdmin_isAdminWithEveryPermissionButOwnershipTransfer_rolesFlagOff() {
        JsonNode me = me(modeOff("u1", "ADMIN"), PERSON);

        assertThat(me.get("type").stringValue()).isEqualTo("STAFF");
        assertThat(me.get("role").get("id").stringValue()).isEqualTo("ADMIN");
        assertThat(me.get("role").get("builtIn").booleanValue()).isTrue();
        assertThat(me.get("levels")).hasSize(Area.values().length);
        assertThat(me.get("customers").get("all").booleanValue()).isTrue();
        assertThat(strings(me.get("permissions"))).contains(Permissions.DEVICES_MANAGE, Permissions.DEVICES_VIEW,
                Permissions.BILLING_MANAGE).doesNotContain(Permissions.OWNERSHIP_TRANSFER, "ADMIN", "STAFF");
        assertThat(me.get("features").get("roles").booleanValue()).isFalse();
    }

    @Test
    void owner_mayTransferOwnership() {
        assertThat(strings(me(modeOff("u1", "OWNER", "ADMIN"), PERSON).get("permissions")))
                .contains(Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void technician_manageImpliesView_nothingOnBilling_rolesFlagOn() {
        when(rolesFeature.isEnabled()).thenReturn(true);

        JsonNode me = me(enforce("u1", BuiltInRole.TECHNICIAN), PERSON);

        assertThat(me.get("role").get("id").stringValue()).isEqualTo("TECHNICIAN");
        assertThat(strings(me.get("permissions"))).contains(Permissions.DEVICES_MANAGE, Permissions.DEVICES_VIEW,
                Permissions.USERS_AND_ROLES_VIEW).doesNotContain(Permissions.USERS_AND_ROLES_MANAGE,
                Permissions.BILLING_VIEW);
        assertThat(me.get("features").get("roles").booleanValue()).isTrue();
    }

    @Test
    void everyPermission_isAnAccessPermissionValue_forOwnerAdminTechnicianAndReadOnly() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        List<String> catalogue = AccessCatalogue.permissions();

        assertThat(strings(me(modeOff("u1", "OWNER", "ADMIN"), PERSON).get("permissions")))
                .isNotEmpty().isSubsetOf(catalogue);
        assertThat(strings(me(modeOff("u1", "ADMIN"), PERSON).get("permissions"))).isNotEmpty().isSubsetOf(catalogue);
        assertThat(strings(me(enforce("u1", BuiltInRole.TECHNICIAN), PERSON).get("permissions")))
                .isNotEmpty().isSubsetOf(catalogue);
        assertThat(strings(me(enforce("u1", BuiltInRole.READ_ONLY), PERSON).get("permissions")))
                .isNotEmpty().isSubsetOf(catalogue);
    }

    @Test
    void scopedPerson_customersByGlobalIdAndName() {
        Organization acme = Organization.builder().organizationId("org-1").name("Acme").build();
        when(customerScopeService.customersOf(customers("org-1"))).thenReturn(List.of(acme));

        JsonNode me = me(enforce("u1", "helpdesk", BuiltInRole.TECHNICIAN.getTemplateLevels(), customers("org-1")),
                PERSON);

        assertThat(me.get("role").get("name").stringValue()).isEqualTo("Helpdesk");
        assertThat(me.get("role").get("builtIn").booleanValue()).isFalse();
        assertThat(me.get("customers").get("all").booleanValue()).isFalse();
        assertThat(me.get("customers").get("items").get(0).get("id").stringValue())
                .isEqualTo(CODEC.encode(NodeType.ORGANIZATION, "org-1"));
        assertThat(me.get("customers").get("items").get(0).get("name").stringValue()).isEqualTo("Acme");
    }

    @Test
    void device_noRoleNoPermissions_everyKeyStillPresent() {
        AuthPrincipal device = AuthPrincipal.builder().id("machine-1").roles(List.of("AGENT")).tenantId("tenant-1")
                .email("m@x.io").actorType(ActorType.AGENT).build();

        JsonNode me = me(modeOff("machine-1", "AGENT"), device);

        assertThat(me.get("type").stringValue()).isEqualTo("DEVICE");
        assertThat(me.get("role").isNull()).isTrue();
        assertThat(me.get("levels")).isEmpty();
        assertThat(me.get("permissions")).isEmpty();
        assertThat(me.get("customers").get("all").booleanValue()).isFalse();
    }

    private JsonNode me(Authentication authentication, AuthPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return JSON.valueToTree(controller.getCurrentUser(principal).getBody());
    }

    private static List<String> fieldNames(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    private static Set<String> strings(JsonNode array) {
        Set<String> values = new LinkedHashSet<>();
        array.forEach(value -> values.add(value.stringValue()));
        return values;
    }
}
