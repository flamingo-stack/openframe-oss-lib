package com.openframe.api.service.device;

import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.model.ClientRequesterAccounts;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientOwnerScopeResolverTest {

    private static final AuthPrincipal AGENT = AuthPrincipal.builder().machineId("machine-1").actorType(ActorType.AGENT).build();
    private static final AuthPrincipal AGENT_WITHOUT_MACHINE = AuthPrincipal.builder().id("agent").actorType(ActorType.AGENT).build();
    private static final AuthPrincipal ADMIN = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");
    private static final Set<String> LINKED_ACCOUNT_IDS = Set.of("account-1", "account-2");

    @Mock private MachineRepository machineRepository;
    @Mock private ObjectProvider<ClientRequesterAccounts> requesterAccountsProvider;
    @Mock private ClientRequesterAccounts requesterAccounts;

    @InjectMocks private ClientOwnerScopeResolver resolver;

    @Test
    void scopeOf_agent_carriesTheMachinesCurrentOrganization() {
        // setup
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        machine.setOrganizationId("org-b");
        machine.setOrganizationAssignedAt(Instant.parse("2026-10-20T10:00:00Z"));
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Optional.of(machine));

        // execution
        ClientOwnerScope scope = resolver.scopeOf(AGENT);

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", "org-b", Instant.parse("2026-10-20T10:00:00Z")));
    }

    @Test
    void scopeOf_agentOfUnknownMachine_scopeWithoutOrganization() {
        // setup
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Optional.empty());

        // execution
        ClientOwnerScope scope = resolver.scopeOf(AGENT);

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", null, null));
    }

    // A null machine would match every owner without a machineId, i.e. every admin item.
    @Test
    void scopeOf_agentWithoutMachineId_forbidden() {
        // execution + verifications
        assertThatThrownBy(() -> resolver.scopeOf(AGENT_WITHOUT_MACHINE)).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(machineRepository);
    }

    @Test
    void isOwnerScoped_onlyForAgents() {
        // execution + verifications
        assertThat(resolver.isOwnerScoped(AGENT)).isTrue();
        assertThat(resolver.isOwnerScoped(ADMIN)).isFalse();
        verifyNoInteractions(machineRepository);
    }

    @Test
    void forMachine_knownMachine_scopeCarriesItsCurrentOrganization() {
        // setup
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        machine.setOrganizationId("org-b");
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Optional.of(machine));

        // execution
        ClientOwnerScope scope = resolver.forMachine("machine-1");

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", "org-b", null));
    }

    @Test
    void forMachine_blankMachineId_rejected() {
        // execution + verifications
        assertThatThrownBy(() -> resolver.forMachine(" ")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(machineRepository);
    }

    @Test
    void scopeOf_withSpi_fillsAccountIdsFromTheMachine() {
        // setup
        Machine machine = machineUnderOrgB();
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Optional.of(machine));
        when(requesterAccountsProvider.getIfAvailable()).thenReturn(requesterAccounts);
        when(requesterAccounts.accountIdsOf(machine)).thenReturn(LINKED_ACCOUNT_IDS);

        // execution
        ClientOwnerScope scope = resolver.scopeOf(AGENT);

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", "org-b", ASSIGNED_AT, LINKED_ACCOUNT_IDS));
    }

    @Test
    void scopeOf_withoutSpi_emptyAccountIds() {
        // setup
        ObjectProvider<ClientRequesterAccounts> noSpi = new StaticListableBeanFactory().getBeanProvider(ClientRequesterAccounts.class);
        ClientOwnerScopeResolver resolverWithoutSpi = new ClientOwnerScopeResolver(machineRepository, noSpi);
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Optional.of(machineUnderOrgB()));

        // execution
        ClientOwnerScope scope = resolverWithoutSpi.scopeOf(AGENT);

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", "org-b", ASSIGNED_AT, Set.of()));
    }

    @Test
    void forMachine_unknownMachine_asksSpiWithoutMachine() {
        // setup
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Optional.empty());
        when(requesterAccountsProvider.getIfAvailable()).thenReturn(requesterAccounts);
        when(requesterAccounts.accountIdsOf(null)).thenReturn(Set.of("account-1"));

        // execution
        ClientOwnerScope scope = resolver.forMachine("machine-1");

        // verifications
        assertThat(scope).isEqualTo(new ClientOwnerScope("machine-1", null, null, Set.of("account-1")));
    }

    private static Machine machineUnderOrgB() {
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        machine.setOrganizationId("org-b");
        machine.setOrganizationAssignedAt(ASSIGNED_AT);
        return machine;
    }
}
