package com.openframe.data.model;

import com.openframe.data.document.ticket.AdminTicketOwner;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.EmailTicketOwner;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketOwner;
import com.openframe.data.document.ticket.TicketRequester;
import com.openframe.data.document.ticket.TicketRequesterMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ClientOwnerScopePersonTest {

    private static final String MACHINE = "machine-1";
    private static final String OTHER_MACHINE = "machine-2";
    private static final String CUSTOMER = "org-b";
    private static final String OTHER_CUSTOMER = "org-a";
    private static final String PERSON = "profile-1";
    private static final String OTHER_PERSON = "profile-2";
    private static final String LINKED_ACCOUNT = "account-1";
    private static final String OWN_ACCOUNT = "account-own";
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");
    private static final Instant BEFORE_ASSIGNMENT = ASSIGNED_AT.minusSeconds(3600);
    private static final Instant AFTER_ASSIGNMENT = ASSIGNED_AT.plusSeconds(3600);

    private final ClientOwnerScope nobodySignedIn = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);
    private final ClientOwnerScope personSignedIn = nobodySignedIn.withPerson(PERSON);

    @ParameterizedTest
    @MethodSource("ownersOfTheSignedInPersonElsewhere")
    void allows_ticketThatStoresTheSignedInPerson_allowedWhateverDeviceCustomerOrDate(
            String ownerMachineId, String ownerCustomerId, Instant createdAt) {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(ownerMachineId, ownerCustomerId, PERSON), createdAt);

        // execution
        boolean allowed = personSignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_ticketThatStoresAnotherPersonOnThisDevice_refused() {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, OTHER_PERSON), AFTER_ASSIGNMENT);

        // execution
        boolean allowed = personSignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void allows_ticketThatStoresAPersonAndNobodyIsSignedIn_refusedOnItsOwnDevice() {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT);

        // execution
        boolean allowed = nobodySignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void allows_ticketWithoutAPersonOnThisDeviceWhileSomebodyIsSignedIn_deviceRuleAsToday() {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT);

        // execution
        boolean allowed = personSignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @ParameterizedTest
    @MethodSource("ownersWithoutAPersonTheDeviceRuleRefuses")
    void allows_ticketWithoutAPersonTheDeviceRuleRefuses_refusedAlsoWhenSomebodyIsSignedIn(
            String ownerMachineId, String ownerCustomerId, Instant createdAt) {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(ownerMachineId, ownerCustomerId), createdAt);

        // execution
        boolean allowed = personSignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @ParameterizedTest
    @EnumSource(RequesterSource.class)
    void allows_ticketOfAnotherDeviceWhoseRequesterIsTheSignedInPerson_requesterGivesNoView(RequesterSource source) {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER), AFTER_ASSIGNMENT);
        ticket.setRequesterPerson(RequesterPerson.of(PERSON, source));

        // execution
        boolean allowed = personSignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @ParameterizedTest
    @EnumSource(RequesterSource.class)
    void allows_technicianTicketWhoseRequesterIsTheSignedInPerson_requesterGivesNoView(RequesterSource source) {
        // setup
        Ticket ticket = clientTicket(new AdminTicketOwner("admin-1"), AFTER_ASSIGNMENT);
        ticket.setRequesterPerson(RequesterPerson.of(PERSON, source));

        // execution
        boolean allowed = personSignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void allows_ticketOfThisDeviceWhoseRequesterIsAnotherPerson_requesterTakesNoViewAway() {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT);
        ticket.setRequesterPerson(RequesterPerson.of(OTHER_PERSON, RequesterSource.TECHNICIAN_PICK));

        // execution
        boolean allowed = personSignedIn.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_emailTicketOfAnAccountLinkedToTheDeviceWhileSomebodyIsSignedIn_refused() {
        // setup
        Set<String> linkedAccounts = Set.of(LINKED_ACCOUNT);
        Set<String> ownAccounts = Set.of(OWN_ACCOUNT);
        ClientOwnerScope signedIn = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT, linkedAccounts)
                .withPerson(PERSON, ownAccounts);
        Ticket ticket = emailTicket(LINKED_ACCOUNT);

        // execution
        boolean allowed = signedIn.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void allows_emailTicketOfTheSignedInPersonsOwnAccountOnADeviceNotLinkedToIt_allowed() {
        // setup
        Set<String> ownAccounts = Set.of(OWN_ACCOUNT);
        ClientOwnerScope signedIn = new ClientOwnerScope(OTHER_MACHINE, OTHER_CUSTOMER, ASSIGNED_AT)
                .withPerson(PERSON, ownAccounts);
        Ticket ticket = emailTicket(OWN_ACCOUNT);

        // execution
        boolean allowed = signedIn.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_emailTicketOfALinkedAccountWhileSomebodyWithoutAccountsIsSignedIn_refused() {
        // setup
        Set<String> linkedAccounts = Set.of(LINKED_ACCOUNT);
        ClientOwnerScope signedIn = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT, linkedAccounts)
                .withPerson(PERSON);
        Ticket ticket = emailTicket(LINKED_ACCOUNT);

        // execution
        boolean allowed = signedIn.allows(ticket);

        // verifications
        assertThat(allowed).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void allows_emailTicketOfALinkedAccountAndNobodySignedIn_deviceRuleAsToday(String nobody) {
        // setup
        Set<String> linkedAccounts = Set.of(LINKED_ACCOUNT);
        Set<String> accountsOfNobody = Set.of(OWN_ACCOUNT);
        ClientOwnerScope device = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT, linkedAccounts)
                .withPerson(nobody, accountsOfNobody);
        Ticket ticket = emailTicket(LINKED_ACCOUNT);

        // execution
        boolean allowed = device.allows(ticket);

        // verifications
        assertThat(allowed).isTrue();
        assertThat(device.getRequesterAccountIds()).isEqualTo(linkedAccounts);
    }

    @Test
    void allows_ownerThatStoresTheSignedInPersonOnAnotherDevice_allowed() {
        // setup
        TicketOwner owner = new ClientTicketOwner(OTHER_MACHINE, OTHER_CUSTOMER, PERSON);

        // execution
        boolean allowed = personSignedIn.allows(owner, BEFORE_ASSIGNMENT);

        // verifications
        assertThat(allowed).isTrue();
    }

    @Test
    void allows_ownerThatStoresAPersonAndNobodyIsSignedIn_refused() {
        // setup
        TicketOwner owner = new ClientTicketOwner(MACHINE, CUSTOMER, PERSON);

        // execution
        boolean allowed = nobodySignedIn.allows(owner, AFTER_ASSIGNMENT);

        // verifications
        assertThat(allowed).isFalse();
    }

    @ParameterizedTest
    @MethodSource("ownersOfTheSignedInPersonElsewhere")
    void allows_ownerFieldsThatStoreTheSignedInPerson_allowedWhateverDeviceCustomerOrDate(
            String ownerMachineId, String ownerCustomerId, Instant createdAt) {
        // setup
        String ownerPersonId = PERSON;

        // execution
        boolean allowed = personSignedIn.allows(ownerMachineId, ownerCustomerId, ownerPersonId, createdAt);

        // verifications
        assertThat(allowed).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {PERSON})
    void allows_ownerFieldsThatStoreAnotherPerson_refusedWhoeverIsSignedIn(String signedInPersonId) {
        // setup
        ClientOwnerScope scope = nobodySignedIn.withPerson(signedInPersonId);

        // execution
        boolean allowed = scope.allows(MACHINE, CUSTOMER, OTHER_PERSON, AFTER_ASSIGNMENT);

        // verifications
        assertThat(allowed).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {PERSON})
    void allows_ownerFieldsWithoutAPersonOnThisDevice_deviceRuleWhoeverIsSignedIn(String signedInPersonId) {
        // setup
        ClientOwnerScope scope = nobodySignedIn.withPerson(signedInPersonId);

        // execution
        boolean allowed = scope.allows(MACHINE, CUSTOMER, null, AFTER_ASSIGNMENT);

        // verifications
        assertThat(allowed).isTrue();
    }

    @ParameterizedTest
    @MethodSource("ownersWithoutAPersonTheDeviceRuleRefuses")
    void allows_ownerFieldsWithoutAPersonTheDeviceRuleRefuses_refused(
            String ownerMachineId, String ownerCustomerId, Instant createdAt) {
        // setup
        String noOwnerPerson = null;

        // execution
        boolean allowed = personSignedIn.allows(ownerMachineId, ownerCustomerId, noOwnerPerson, createdAt);

        // verifications
        assertThat(allowed).isFalse();
    }

    @Test
    void isOnOwnerDevice_ownerDeviceIsThisDevice_true() {
        // setup
        String ownerMachineId = MACHINE;

        // execution
        boolean onOwnerDevice = personSignedIn.isOnOwnerDevice(ownerMachineId);

        // verifications
        assertThat(onOwnerDevice).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {OTHER_MACHINE, ""})
    void isOnOwnerDevice_ownerDeviceIsAnotherOrUnknown_false(String ownerMachineId) {
        // setup
        ClientOwnerScope scope = personSignedIn;

        // execution
        boolean onOwnerDevice = scope.isOnOwnerDevice(ownerMachineId);

        // verifications
        assertThat(onOwnerDevice).isFalse();
    }

    @Test
    void withPerson_deviceScope_keepsDeviceCustomerAndAssignmentAndTakesThePersonsAccounts() {
        // setup
        Set<String> linkedAccounts = Set.of(LINKED_ACCOUNT);
        Set<String> ownAccounts = Set.of(OWN_ACCOUNT);
        ClientOwnerScope device = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT, linkedAccounts);

        // execution
        ClientOwnerScope signedIn = device.withPerson(PERSON, ownAccounts);

        // verifications
        assertThat(signedIn)
                .extracting(ClientOwnerScope::getMachineId, ClientOwnerScope::getOrganizationId,
                        ClientOwnerScope::getOrganizationAssignedAt, ClientOwnerScope::getRequesterAccountIds,
                        ClientOwnerScope::getPersonId)
                .containsExactly(MACHINE, CUSTOMER, ASSIGNED_AT, ownAccounts, PERSON);
        assertThat(device.getPersonId()).isNull();
        assertThat(device.getRequesterAccountIds()).isEqualTo(linkedAccounts);
    }

    @Test
    void toString_scopeOfASignedInPerson_personNotShown() {
        // setup
        ClientOwnerScope scope = personSignedIn;

        // execution
        String text = scope.toString();

        // verifications
        assertThat(text).contains(MACHINE).doesNotContain(PERSON);
    }

    private static Ticket clientTicket(TicketOwner owner, Instant createdAt) {
        return Ticket.builder()
                .title("Printer offline")
                .creationSource(TicketCreationSource.FAE_DIALOG)
                .owner(owner)
                .createdAt(createdAt)
                .build();
    }

    private static Ticket emailTicket(String accountId) {
        TicketRequester requester = TicketRequester.builder()
                .accountId(accountId)
                .matchedBy(TicketRequesterMatch.EMAIL)
                .matchedAddress("ann@acme.com")
                .build();
        return Ticket.builder()
                .title("Printer offline")
                .creationSource(TicketCreationSource.EMAIL)
                .owner(new EmailTicketOwner("ann@acme.com"))
                .requester(requester)
                .createdAt(BEFORE_ASSIGNMENT)
                .build();
    }

    private static Stream<Arguments> ownersOfTheSignedInPersonElsewhere() {
        return Stream.of(
                Arguments.of(MACHINE, CUSTOMER, AFTER_ASSIGNMENT),
                Arguments.of(OTHER_MACHINE, CUSTOMER, AFTER_ASSIGNMENT),
                Arguments.of(OTHER_MACHINE, OTHER_CUSTOMER, AFTER_ASSIGNMENT),
                Arguments.of(MACHINE, OTHER_CUSTOMER, AFTER_ASSIGNMENT),
                Arguments.of(MACHINE, CUSTOMER, BEFORE_ASSIGNMENT),
                Arguments.of(null, null, null));
    }

    private static Stream<Arguments> ownersWithoutAPersonTheDeviceRuleRefuses() {
        return Stream.of(
                Arguments.of(OTHER_MACHINE, CUSTOMER, AFTER_ASSIGNMENT),
                Arguments.of(MACHINE, OTHER_CUSTOMER, AFTER_ASSIGNMENT),
                Arguments.of(MACHINE, CUSTOMER, BEFORE_ASSIGNMENT),
                Arguments.of(null, CUSTOMER, AFTER_ASSIGNMENT));
    }
}
