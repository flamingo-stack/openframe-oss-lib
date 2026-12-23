package com.openframe.security.access;

import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CustomerArgumentsTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signInScopedTo(String... organizationIds) {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds)));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    @Test
    @DisplayName("Given nested inputs and lists, when customers are collected, then every named organization id is found")
    void customersIn_readsNestedInputs() {
        Map<String, Object> args = Map.of(
                "organizationId", "org-a",
                "filter", Map.of("organizationIds", List.of("org-b", "")),
                "items", List.of(Map.of("customerId", "org-c")),
                "name", "org-d");

        assertThat(CustomerArguments.customersIn(args)).containsExactlyInAnyOrder("org-a", "org-b", "org-c");
    }

    @Test
    @DisplayName("Given a caller limited to A, when arguments name A and B, then B is outside")
    void restricted_reportsOutside() {
        signInScopedTo("org-a");

        assertThat(CustomerArguments.outsideScope(Map.of("filter", Map.of("organizationIds", List.of("org-a", "org-b")))))
                .containsExactly("org-b");
        assertThat(CustomerArguments.outsideScope(Map.of("organizationId", "org-a"))).isEmpty();
    }

    @Test
    @DisplayName("Given a caller who is not limited, when arguments name any customer, then nothing is outside")
    void unrestricted_nothingOutside() {
        assertThat(CustomerArguments.outsideScope(Map.of("organizationId", "org-b"))).isEmpty();
    }

    private static final RelayIdCodec RELAY = new RelayIdCodec();

    @Test
    @DisplayName("Given a caller limited to A, when A is sent as an Organization global id, then it is their own customer, not outside")
    void restricted_relayFormOfOwnCustomer_isInside() {
        signInScopedTo("org-a");
        String relayA = RELAY.encode(NodeType.ORGANIZATION, "org-a");

        assertThat(CustomerArguments.outsideScope(Map.of("organizationId", relayA))).isEmpty();
        assertThat(CustomerArguments.outsideScope(Map.of("filter", Map.of("organizationIds", List.of(relayA, "org-a")))))
                .isEmpty();
        assertThat(CustomerArguments.customersIn(Map.of("organizationId", relayA))).containsExactly("org-a");
    }

    @Test
    @DisplayName("Given a caller limited to A, when B is sent raw or as a global id, or an id of another type is sent, then it is outside")
    void restricted_otherCustomerInEitherForm_isOutside() {
        signInScopedTo("org-a");
        String relayB = RELAY.encode(NodeType.ORGANIZATION, "org-b");
        String machineA = RELAY.encode(NodeType.MACHINE, "org-a");

        assertThat(CustomerArguments.outsideScope(Map.of("organizationIds", List.of(relayB, "org-b"))))
                .containsExactly("org-b");
        assertThat(CustomerArguments.outsideScope(Map.of("organizationId", machineA))).containsExactly(machineA);
    }

    @Test
    @DisplayName("Given a caller limited to A, when a mailbox names B as its default customer, raw or as a global id, then B is outside")
    void restricted_mailboxDefaultCustomer_isChecked() {
        signInScopedTo("org-a");

        assertThat(CustomerArguments.outsideScope(Map.of("input", Map.of("defaultOrganizationId", "org-b"))))
                .containsExactly("org-b");
        assertThat(CustomerArguments.outsideScope(Map.of("input",
                Map.of("defaultOrganizationId", RELAY.encode(NodeType.ORGANIZATION, "org-b"))))).containsExactly("org-b");
    }
}
