package com.openframe.data.model;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.ticket.AdminTicketOwner;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.EmailTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketOwner;
import com.openframe.data.document.ticket.TicketRequester;
import com.openframe.data.document.ticket.TicketRequesterMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientOwnerScopeTest {

    private static final ClientOwnerScope UNDER_ORG_B = new ClientOwnerScope("machine-1", "org-b", null);
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");
    private static final String ACCOUNT_ID = "account-1";
    private static final String OTHER_ACCOUNT_ID = "account-2";
    private static final ClientOwnerScope LINKED_UNDER_ORG_B =
            new ClientOwnerScope("machine-1", "org-b", ASSIGNED_AT, Set.of(ACCOUNT_ID));

    @ParameterizedTest(name = "owner machine={0} org={1} -> visible={2}")
    @CsvSource(nullValues = "null", value = {
            "machine-1, org-b, true",
            "machine-1, org-a, false",
            "machine-1, null, true",
            "machine-2, org-b, false",
            "null, org-b, false"
    })
    void allows_machineUnderOrganization_onlyItsOwnItemsCreatedUnderThatOrganization(
            String ownerMachineId, String ownerOrganizationId, boolean expected) {
        assertThat(UNDER_ORG_B.allows(ownerMachineId, ownerOrganizationId, null, null)).isEqualTo(expected);
    }

    @Test
    void allows_machineOrganizationUnknown_everyOwnItemVisible() {
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", null, null);

        assertThat(scope.allows("machine-1", "org-a", null, null)).isTrue();
        assertThat(scope.allows("machine-2", "org-a", null, null)).isFalse();
    }

    @Test
    void allows_itemFromBeforeTheCurrentEnrollment_hidden() {
        Instant assignedAt = Instant.parse("2026-10-20T10:00:00Z");
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", assignedAt);

        assertThat(scope.allows("machine-1", "org-b", null, assignedAt.minusSeconds(1))).isFalse();
        assertThat(scope.allows("machine-1", "org-b", null, assignedAt)).isTrue();
        assertThat(scope.allows("machine-1", "org-b", null, null)).isFalse();
        assertThat(UNDER_ORG_B.allows("machine-1", "org-b", null, assignedAt.minusSeconds(1))).isTrue();
    }

    @Test
    void allows_ticketOwner_clientOwnerJudgedAdminOwnerDenied() {
        assertThat(UNDER_ORG_B.allows(new ClientTicketOwner("machine-1", "org-b"), null)).isTrue();
        assertThat(UNDER_ORG_B.allows(new ClientTicketOwner("machine-1", "org-a"), null)).isFalse();
        assertThat(UNDER_ORG_B.allows(new AdminTicketOwner("user-1"), null)).isFalse();
        assertThat(UNDER_ORG_B.allows(null, null)).isFalse();
    }

    // guard: green before implementation
    @Test
    void allows_emailTicketOwner_denied() {
        Instant assignedAt = Instant.parse("2026-10-20T10:00:00Z");
        EmailTicketOwner owner = new EmailTicketOwner("ann@acme.com");

        assertThat(UNDER_ORG_B.allows(owner, null)).isFalse();
        assertThat(new ClientOwnerScope("machine-1", null, null).allows(owner, null)).isFalse();
        assertThat(new ClientOwnerScope("machine-1", "org-b", assignedAt).allows(owner, assignedAt.plusSeconds(1)))
                .isFalse();
    }

    @ParameterizedTest(name = "{0} -> visible={2}")
    @MethodSource("ownerMachineTickets")
    void allows_ownerMachineTicket_unchanged(String caseName, Ticket ticket, boolean expected) {
        // setup
        ClientOwnerScope scope = LINKED_UNDER_ORG_B;

        // execution
        boolean allowed = scope.allows(ticket);

        // verifications
        assertThat(allowed).isEqualTo(expected);
    }

    @Test
    void allows_emailTicketOfLinkedRequester_true() {
        // setup
        Ticket ticket = emailTicket(requester(ACCOUNT_ID), "org-b", ASSIGNED_AT.plusSeconds(60));

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_emailTicketOfLinkedRequester_otherCustomer_true() {
        // setup
        Ticket ticket = emailTicket(requester(ACCOUNT_ID), "org-a", ASSIGNED_AT.plusSeconds(60));
        ticket.setDeviceId("machine-2");

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_emailTicketCreatedBeforeDeviceJoinedCustomer_true() {
        // setup
        Ticket ticket = emailTicket(requester(ACCOUNT_ID), "org-b", ASSIGNED_AT.minusSeconds(3600));

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_emailTicketWithoutRequester_false() {
        // setup
        Ticket ticket = emailTicket(null, "org-b", ASSIGNED_AT.plusSeconds(60));

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void allows_emailTicketOfUnlinkedRequester_false() {
        // setup
        Ticket ticket = emailTicket(requester(OTHER_ACCOUNT_ID), "org-b", ASSIGNED_AT.plusSeconds(60));

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void allows_emailTicketWithRequesterWithoutAccountId_false() {
        // setup
        TicketRequester storedRequester = requester(ACCOUNT_ID);
        ReflectionTestUtils.setField(storedRequester, "accountId", null);
        Ticket ticket = emailTicket(storedRequester, "org-b", ASSIGNED_AT.plusSeconds(60));
        ClientOwnerScope withoutAccounts = new ClientOwnerScope("machine-1", "org-b", ASSIGNED_AT, Set.of());

        // execution
        boolean allowedWithAccounts = LINKED_UNDER_ORG_B.allows(ticket);
        boolean allowedWithoutAccounts = withoutAccounts.allows(ticket);

        // verifications
        assertThat(allowedWithAccounts).isFalse();
        assertThat(allowedWithoutAccounts).isFalse();
    }

    @Test
    void allows_nonEmailTicketWithRequester_false() {
        // setup
        Ticket ticket = Ticket.builder()
                .id("t-1")
                .creationSource(TicketCreationSource.FAE_FORM)
                .owner(new ClientTicketOwner("machine-2", "org-b"))
                .requester(requester(ACCOUNT_ID))
                .organizationId("org-b")
                .createdAt(ASSIGNED_AT.plusSeconds(60))
                .build();

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void allows_emailSourceTicketOfLinkedRequesterWithNonEmailOwner_true() {
        // setup
        Ticket ticket = Ticket.builder()
                .id("t-1")
                .creationSource(TicketCreationSource.EMAIL)
                .owner(new AdminTicketOwner("user-1"))
                .requester(requester(ACCOUNT_ID))
                .organizationId("org-a")
                .createdAt(ASSIGNED_AT.plusSeconds(60))
                .build();

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_emailOwnedTicketOfLinkedRequesterWithNonEmailSource_false() {
        // setup
        Ticket ticket = Ticket.builder()
                .id("t-1")
                .creationSource(TicketCreationSource.ADMIN_DASHBOARD)
                .owner(new EmailTicketOwner("ann@acme.com"))
                .requester(requester(ACCOUNT_ID))
                .organizationId("org-b")
                .createdAt(ASSIGNED_AT.plusSeconds(60))
                .build();

        // execution
        boolean allowed = LINKED_UNDER_ORG_B.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ticketsOfEveryKind")
    void allows_emptyAccountSet_sameAsOwnerRule(String caseName, Ticket ticket) {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", ASSIGNED_AT, Set.of());
        boolean ownerRule = scope.allows(ticket.getOwner(), ticket.getCreatedAt());

        // execution
        boolean allowed = scope.allows(ticket);

        // verifications
        assertThat(allowed).isEqualTo(ownerRule);
    }

    @Test
    void requesterAccountIds_neverNull_immutable() {
        // setup
        Set<String> given = new HashSet<>(Set.of(ACCOUNT_ID));
        ClientOwnerScope withoutAccounts = new ClientOwnerScope("machine-1", "org-b", null, null);
        ClientOwnerScope withAccounts = new ClientOwnerScope("machine-1", "org-b", null, given);

        // execution
        given.add(OTHER_ACCOUNT_ID);
        Set<String> accountIds = withAccounts.getRequesterAccountIds();

        // verifications
        assertThat(withoutAccounts.getRequesterAccountIds()).isNotNull().isEmpty();
        assertThat(accountIds).containsExactly(ACCOUNT_ID);
        assertThatThrownBy(() -> accountIds.add(OTHER_ACCOUNT_ID)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void of_machineUnderOrganization_carriesOrganizationAssignmentAndAccounts() {
        // setup
        Machine machine = machine("org-b", ASSIGNED_AT, List.of(ACCOUNT_ID));

        // execution
        ClientOwnerScope scope = ClientOwnerScope.of("machine-1", machine, Set.of(ACCOUNT_ID));

        // verifications
        assertThat(scope).isEqualTo(LINKED_UNDER_ORG_B);
    }

    @Test
    void of_unknownMachine_machineOnlyWithGivenAccounts() {
        // execution
        ClientOwnerScope scope = ClientOwnerScope.of("machine-1", null, Set.of(ACCOUNT_ID));

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", null, null, Set.of(ACCOUNT_ID)));
    }

    @Test
    void of_machineWithoutOrganization_noAssignmentCutOff() {
        // setup
        Machine machine = machine(null, ASSIGNED_AT, null);

        // execution
        ClientOwnerScope scope = ClientOwnerScope.of("machine-1", machine, Set.of());

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", null, null, Set.of()));
    }

    @Test
    void linkedAccountIdsOf_storedSummary_itsAccountIds() {
        // setup
        Machine machine = machine("org-b", ASSIGNED_AT, List.of(ACCOUNT_ID, OTHER_ACCOUNT_ID));

        // execution
        Set<String> accountIds = ClientOwnerScope.linkedAccountIdsOf(machine);

        // verifications
        assertThat(accountIds).containsExactlyInAnyOrder(ACCOUNT_ID, OTHER_ACCOUNT_ID);
    }

    @Test
    void linkedAccountIdsOf_noMachineOrNoSummary_empty() {
        // setup
        Machine withoutSummary = machine("org-b", ASSIGNED_AT, null);

        // execution
        Set<String> ofUnknown = ClientOwnerScope.linkedAccountIdsOf(null);
        Set<String> ofUnsummarized = ClientOwnerScope.linkedAccountIdsOf(withoutSummary);

        // verifications
        assertThat(ofUnknown).isEmpty();
        assertThat(ofUnsummarized).isEmpty();
    }

    private static Machine machine(String organizationId, Instant assignedAt, List<String> directoryUserIds) {
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        machine.setOrganizationId(organizationId);
        machine.setOrganizationAssignedAt(assignedAt);
        machine.setDirectoryUserIds(directoryUserIds);
        return machine;
    }

    private static Stream<Arguments> ownerMachineTickets() {
        return Stream.of(
                Arguments.of("own machine, same customer, after joining",
                        ownerTicket(new ClientTicketOwner("machine-1", "org-b"), ASSIGNED_AT.plusSeconds(60)), true),
                Arguments.of("own machine, no owner customer snapshot",
                        ownerTicket(new ClientTicketOwner("machine-1", null), ASSIGNED_AT.plusSeconds(60)), true),
                Arguments.of("own machine, previous customer",
                        ownerTicket(new ClientTicketOwner("machine-1", "org-a"), ASSIGNED_AT.plusSeconds(60)), false),
                Arguments.of("own machine, before joining the customer",
                        ownerTicket(new ClientTicketOwner("machine-1", "org-b"), ASSIGNED_AT.minusSeconds(1)), false),
                Arguments.of("other machine",
                        ownerTicket(new ClientTicketOwner("machine-2", "org-b"), ASSIGNED_AT.plusSeconds(60)), false),
                Arguments.of("admin owner",
                        ownerTicket(new AdminTicketOwner("user-1"), ASSIGNED_AT.plusSeconds(60)), false));
    }

    private static Stream<Arguments> ticketsOfEveryKind() {
        return Stream.of(
                Arguments.of("own machine ticket",
                        ownerTicket(new ClientTicketOwner("machine-1", "org-b"), ASSIGNED_AT.plusSeconds(60))),
                Arguments.of("other machine ticket",
                        ownerTicket(new ClientTicketOwner("machine-2", "org-b"), ASSIGNED_AT.plusSeconds(60))),
                Arguments.of("email ticket with requester",
                        emailTicket(requester(ACCOUNT_ID), "org-b", ASSIGNED_AT.plusSeconds(60))),
                Arguments.of("email ticket without requester",
                        emailTicket(null, "org-b", ASSIGNED_AT.plusSeconds(60))));
    }

    private static Ticket ownerTicket(TicketOwner owner, Instant createdAt) {
        return Ticket.builder()
                .id("t-1")
                .creationSource(TicketCreationSource.FAE_FORM)
                .owner(owner)
                .createdAt(createdAt)
                .build();
    }

    private static Ticket emailTicket(TicketRequester requester, String organizationId, Instant createdAt) {
        return Ticket.builder()
                .id("t-1")
                .creationSource(TicketCreationSource.EMAIL)
                .owner(new EmailTicketOwner("ann@acme.com"))
                .requester(requester)
                .organizationId(organizationId)
                .createdAt(createdAt)
                .build();
    }

    private static TicketRequester requester(String accountId) {
        return TicketRequester.builder()
                .accountId(accountId)
                .name("Ann")
                .email("ann@acme.com")
                .directoryProvider("MICROSOFT_365")
                .matchedBy(TicketRequesterMatch.EMAIL)
                .matchedAddress("ann@acme.com")
                .build();
    }
}
