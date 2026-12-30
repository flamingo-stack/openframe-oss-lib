package com.openframe.api.service.device;

import com.openframe.api.logs.CapturedLogs;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.model.ClientRequesterAccounts;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientOwnerScopeResolverPersonTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String CUSTOMER = "org-b";
    private static final String PERSON_ID = "profile-1";
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");
    private static final Set<String> LINKED_ACCOUNT_IDS = Set.of("account-1");
    private static final Set<String> OWN_ACCOUNT_IDS = Set.of("account-own");

    @Mock private MachineRepository machineRepository;
    @Mock private ObjectProvider<ClientRequesterAccounts> requesterAccountsProvider;
    @Mock private ClientRequesterAccounts requesterAccounts;

    @InjectMocks private ClientOwnerScopeResolver resolver;

    private final CapturedLogs logs = CapturedLogs.of(ClientOwnerScopeResolver.class);

    @AfterEach
    void tearDown() {
        logs.close();
    }

    @Test
    void scopeOf_agentWithASignedInPerson_scopeOfTheDeviceCarriesThePersonAndTheirOwnAccounts() {
        // setup
        AuthPrincipal signedIn = agent(MACHINE_ID, PERSON_ID);
        Machine machine = machine();
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        when(requesterAccountsProvider.getIfAvailable()).thenReturn(requesterAccounts);
        when(requesterAccounts.accountIdsOf(machine)).thenReturn(LINKED_ACCOUNT_IDS);
        when(requesterAccounts.accountIdsOfPerson(PERSON_ID)).thenReturn(OWN_ACCOUNT_IDS);
        ClientOwnerScope device = new ClientOwnerScope(MACHINE_ID, CUSTOMER, ASSIGNED_AT, LINKED_ACCOUNT_IDS);

        // execution
        ClientOwnerScope scope = resolver.scopeOf(signedIn);

        // verifications
        assertThat(scope).isEqualTo(device.withPerson(PERSON_ID, OWN_ACCOUNT_IDS));
        assertThat(scope.getPersonId()).isEqualTo(PERSON_ID);
        assertThat(scope.getRequesterAccountIds()).isEqualTo(OWN_ACCOUNT_IDS);
    }

    @Test
    void scopeOf_agentWithNobodySignedInOnADeviceWithLinkedAccounts_accountsOfTheDeviceAndNoPersonRead() {
        // setup
        AuthPrincipal nobodySignedIn = agent(MACHINE_ID, null);
        Machine machine = machine();
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        when(requesterAccountsProvider.getIfAvailable()).thenReturn(requesterAccounts);
        when(requesterAccounts.accountIdsOf(machine)).thenReturn(LINKED_ACCOUNT_IDS);

        // execution
        ClientOwnerScope scope = resolver.scopeOf(nobodySignedIn);

        // verifications
        assertThat(scope.getRequesterAccountIds()).isEqualTo(LINKED_ACCOUNT_IDS);
        verify(requesterAccounts, never()).accountIdsOfPerson(any());
    }

    @Test
    void scopeOf_signedInPersonWhereNoAccountsSourceIsLoaded_noRequesterAccounts() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));
        when(requesterAccountsProvider.getIfAvailable()).thenReturn(null);

        // execution
        ClientOwnerScope scope = resolver.scopeOf(MACHINE_ID, PERSON_ID);

        // verifications
        assertThat(scope.getPersonId()).isEqualTo(PERSON_ID);
        assertThat(scope.getRequesterAccountIds()).isEmpty();
    }

    @Test
    void scopeOf_agentWithNobodySignedIn_scopeWithoutAPerson() {
        // setup
        AuthPrincipal nobodySignedIn = agent(MACHINE_ID, null);
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));

        // execution
        ClientOwnerScope scope = resolver.scopeOf(nobodySignedIn);

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope(MACHINE_ID, CUSTOMER, ASSIGNED_AT));
        assertThat(scope.getPersonId()).isNull();
    }

    @Test
    void scopeOf_agentWithASignedInPersonButWithoutMachineId_forbiddenAsToday() {
        // setup
        AuthPrincipal withoutMachine = agent(null, PERSON_ID);

        // execution
        ForbiddenException refusal = assertThrows(ForbiddenException.class, () -> resolver.scopeOf(withoutMachine));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo("AGENT token without machineId");
        verifyNoInteractions(machineRepository);
    }

    @Test
    void scopeOf_machineAndStoredPerson_scopeOfThatDeviceWithThatPerson() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));
        ClientOwnerScope device = new ClientOwnerScope(MACHINE_ID, CUSTOMER, ASSIGNED_AT);

        // execution
        ClientOwnerScope scope = resolver.scopeOf(MACHINE_ID, PERSON_ID);

        // verifications
        assertThat(scope).isEqualTo(device.withPerson(PERSON_ID));
        assertThat(scope.getPersonId()).isEqualTo(PERSON_ID);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void scopeOf_machineAndNoPerson_sameAsTheDeviceScopeOfNobody(String noPerson) {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));

        // execution
        ClientOwnerScope scope = resolver.scopeOf(MACHINE_ID, noPerson);

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope(MACHINE_ID, CUSTOMER, ASSIGNED_AT));
        assertThat(scope.getPersonId()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void scopeOf_noMachineAndAPerson_refusedLikeForMachine(String noMachine) {
        // setup
        String personId = PERSON_ID;

        // execution
        IllegalArgumentException refusal =
                assertThrows(IllegalArgumentException.class, () -> resolver.scopeOf(noMachine, personId));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo("machineId is required for a client owner scope");
        verifyNoInteractions(machineRepository);
    }

    @Test
    void forMachine_deviceOfASignedInPerson_stillMeansNobody() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));

        // execution
        ClientOwnerScope scope = resolver.forMachine(MACHINE_ID);

        // verifications
        assertThat(scope.getPersonId()).isNull();
    }

    @Test
    void scopeOf_unknownMachineAndAPerson_personNotLoggedAboveDebug() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        ClientOwnerScope scope = resolver.scopeOf(MACHINE_ID, PERSON_ID);

        // verifications
        assertThat(scope.getPersonId()).isEqualTo(PERSON_ID);
        assertThat(logs.aboveDebug()).noneMatch(line -> line.contains(PERSON_ID));
    }

    private static AuthPrincipal agent(String machineId, String personId) {
        return AuthPrincipal.builder()
                .machineId(machineId)
                .actorType(ActorType.AGENT)
                .personId(personId)
                .build();
    }

    private static Machine machine() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setOrganizationId(CUSTOMER);
        machine.setOrganizationAssignedAt(ASSIGNED_AT);
        return machine;
    }
}
