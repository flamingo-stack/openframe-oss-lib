package com.openframe.api.security;

import java.util.Set;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.Authentication;
import org.junit.jupiter.api.AfterEach;
import com.openframe.security.authentication.AuthPrincipal;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.Access;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;

import static com.openframe.api.security.AccessBeanFixtures.accessCheck;
import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NodeAccessTest {

    private final RelayIdCodec codec = new RelayIdCodec();
    private final StoredAssignableItems storedItems = mock(StoredAssignableItems.class);
    private final NodeAccess access = new NodeAccess(codec, accessCheck(), storedItems);

    @Test
    void canView_needsViewOnTheTypesArea() {
        String machine = codec.encode(NodeType.MACHINE, "m-1");
        String ticket = codec.encode(NodeType.TICKET, "t-1");

        assertThat(access.canView(machine, person("STAFF", Permissions.DEVICES_VIEW))).isTrue();
        assertThat(access.canView(ticket, person("STAFF", Permissions.DEVICES_VIEW))).isFalse();
        assertThat(access.canView(ticket, person("ADMIN"))).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = NodeType.class, names = {"MINGO_MEMORY_ENTRY", "MINGO_MEMORY_REVISION", "TOOL_APPROVAL_RULE"})
    void canView_mingoMemoryAndApprovalRules_needMingoView(NodeType type) {
        String id = codec.encode(type, "x-1");

        assertThat(access.canView(id, person("STAFF", Permissions.MINGO_VIEW))).isTrue();
        assertThat(access.canView(id, person("STAFF", Permissions.DEVICES_VIEW))).isFalse();
    }

    @Test
    void canView_typeWithoutAreaOrRawIdIsAnyStaffMember() {
        assertThat(access.canView(codec.encode(NodeType.TAG, "tag-1"), person("STAFF"))).isTrue();
        assertThat(access.canView(codec.encode(NodeType.LOG_EVENT, "l-1"), person("STAFF"))).isTrue();
        assertThat(access.canView("raw-id", person("STAFF"))).isTrue();
        assertThat(access.canView("raw-id", device())).isFalse();
    }

    @Test
    void canViewAll_everyNodeMustBeReadable() {
        String machine = codec.encode(NodeType.MACHINE, "m-1");
        String script = codec.encode(NodeType.SCRIPT, "s-1");

        assertThat(access.canViewAll(List.of(machine), person("STAFF", Permissions.DEVICES_VIEW))).isTrue();
        assertThat(access.canViewAll(List.of(machine, script), person("STAFF", Permissions.DEVICES_VIEW))).isFalse();
    }

    @Test
    void items_needTheLevelOnTheItemsArea_orOnEveryAssignableAreaForARawId() {
        when(storedItems.typeOf("a-1")).thenReturn(Optional.of(NodeType.KNOWLEDGE_BASE_ITEM));
        String article = codec.encode(NodeType.KNOWLEDGE_BASE_ITEM, "a-1");

        assertThat(access.canViewItem(article, person(Permissions.KNOWLEDGE_BASE_VIEW))).isTrue();
        assertThat(access.canManageItem(article, person(Permissions.KNOWLEDGE_BASE_VIEW))).isFalse();
        assertThat(access.canManageItem("raw-id", person(Permissions.TICKETS_MANAGE))).isFalse();
        assertThat(access.canManageItem("raw-id", person(Permissions.TICKETS_MANAGE,
                Permissions.KNOWLEDGE_BASE_MANAGE, Permissions.INCIDENTS_MANAGE))).isTrue();
    }

    @Test
    void items_aRelayIdOfANonAssignableTypeOrGarbage_needsEveryAssignableArea() {
        String machine = codec.encode(NodeType.MACHINE, "m-1");

        assertThat(access.canViewItem(machine, person(Permissions.DEVICES_VIEW))).isFalse();
        assertThat(access.canViewItem("%%%not-base64", person(Permissions.TICKETS_VIEW))).isFalse();
        assertThat(access.canViewItem(machine, person("ADMIN"))).isTrue();
        assertThat(access.canView("%%%not-base64", person("STAFF"))).isTrue();
    }

    @Test
    void items_aRawIdLabelledAsAnotherTypeThanItIsStoredAs_isRefused() {
        when(storedItems.typeOf("kb-1")).thenReturn(Optional.of(NodeType.KNOWLEDGE_BASE_ITEM));
        String articleAsTicket = codec.encode(NodeType.TICKET, "kb-1");

        assertThat(access.canManageItem(articleAsTicket, person(Permissions.TICKETS_MANAGE))).isFalse();
        assertThat(access.canViewItem(articleAsTicket, person(Permissions.TICKETS_MANAGE))).isFalse();
        assertThat(access.canManageItem(articleAsTicket, person("ADMIN"))).isFalse();
    }

    @Test
    void items_aRawIdLabelledAsTheTypeItIsStoredAs_needsThatTypesArea() {
        when(storedItems.typeOf("t-1")).thenReturn(Optional.of(NodeType.TICKET));
        String ticket = codec.encode(NodeType.TICKET, "t-1");

        assertThat(access.canManageItem(ticket, person(Permissions.TICKETS_MANAGE))).isTrue();
        assertThat(access.canManageItem(ticket, person(Permissions.KNOWLEDGE_BASE_MANAGE))).isFalse();
    }

    @Test
    void items_aRawIdNoLookupRecognises_needsManageOnEveryAssignableArea() {
        // an insight where the insight lookup is not registered, relabelled as a ticket
        when(storedItems.typeOf("insight-1")).thenReturn(Optional.empty());
        String insightAsTicket = codec.encode(NodeType.TICKET, "insight-1");

        assertThat(access.canViewItem(insightAsTicket, person(Permissions.TICKETS_MANAGE))).isFalse();
        assertThat(access.canManageItem(insightAsTicket, person(Permissions.TICKETS_MANAGE))).isFalse();
        assertThat(access.canManageItem(insightAsTicket, person(Permissions.TICKETS_MANAGE,
                Permissions.KNOWLEDGE_BASE_MANAGE, Permissions.INCIDENTS_MANAGE))).isTrue();
        assertThat(access.canManageItem(insightAsTicket, person("ADMIN"))).isTrue();
    }

    @Test
    void users_needUsersAndRolesView_asEveryOtherReadOfAPerson() {
        String user = codec.encode(NodeType.USER, "u-1");

        assertThat(access.canView(user, person("STAFF"))).isFalse();
        assertThat(access.canViewAll(List.of(user), person("STAFF", Permissions.TICKETS_VIEW))).isFalse();
        assertThat(access.canView(user, person("STAFF", Permissions.USERS_AND_ROLES_VIEW))).isTrue();
    }

    @Test
    void items_personLimitedToA_ticketOfB_refused_theirOwnTicket_allowed() {
        when(storedItems.typeOf("t-b")).thenReturn(Optional.of(NodeType.TICKET));
        when(storedItems.typeOf("t-a")).thenReturn(Optional.of(NodeType.TICKET));
        when(storedItems.isVisible("t-a")).thenReturn(true);
        Authentication limited = limitedTo("org-a");

        assertThat(access.canManageItem(codec.encode(NodeType.TICKET, "t-b"), limited)).isFalse();
        assertThat(access.canManageItem(codec.encode(NodeType.TICKET, "t-a"), limited)).isTrue();
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    /** A technician (Tickets Manage) limited to {@code organizationId}, signed in. */
    private static Authentication limitedTo(String organizationId) {
        AuthPrincipal principal = AuthPrincipal.builder().id("tech-a").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationId)));
        Authentication authentication = new AccessAuthentication(principal, null, access);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return authentication;
    }
}
