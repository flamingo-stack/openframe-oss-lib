package com.openframe.api.service.device;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.model.ClientRequesterAccounts;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Set;

import static com.openframe.api.util.AuthPrincipalUtils.isAgent;
import static org.springframework.util.StringUtils.hasText;

// Builds the ClientOwnerScope of a device from its machine, read on every call: a cached organization would keep
// showing the previous customer's items for the cache's lifetime after the device moves.
@Component
@Slf4j
@RequiredArgsConstructor
public class ClientOwnerScopeResolver {

    private final MachineRepository machineRepository;
    private final ObjectProvider<ClientRequesterAccounts> requesterAccounts;

    // Only AGENT tokens are owner-scoped; admins read everything.
    public boolean isOwnerScoped(AuthPrincipal principal) {
        return isAgent(principal);
    }

    // An AGENT token without a machineId would match the owners that have none, i.e. every admin item: refused.
    public ClientOwnerScope scopeOf(AuthPrincipal principal) {
        String machineId = principal.getMachineId();
        if (!hasText(machineId)) {
            throw new ForbiddenException(ErrorCode.FORBIDDEN, "AGENT token without machineId");
        }
        String personId = principal.getPersonId();
        return scopeOf(machineId, personId);
    }

    public ClientOwnerScope scopeOf(String machineId, String personId) {
        ClientOwnerScope deviceScope = forMachine(machineId);
        if (!hasText(personId)) {
            return deviceScope;
        }
        Set<String> accountIdsOfThePerson = requesterAccountIdsOfPerson(personId);
        return deviceScope.withPerson(personId, accountIdsOfThePerson);
    }

    // For deliveries that have no principal (notifications).
    public ClientOwnerScope forMachine(String machineId) {
        if (!hasText(machineId)) {
            throw new IllegalArgumentException("machineId is required for a client owner scope");
        }
        Machine machine = machineRepository.findByMachineId(machineId).orElse(null);
        if (machine == null || machine.getOrganizationId() == null) {
            log.debug("No current organization for machine {}; owner scope falls back to machine only", machineId);
        }
        Set<String> accountIds = requesterAccountIdsOf(machine);
        return ClientOwnerScope.of(machineId, machine, accountIds);
    }

    private Set<String> requesterAccountIdsOf(Machine machine) {
        ClientRequesterAccounts accounts = requesterAccounts.getIfAvailable();
        return accounts == null ? Set.of() : accounts.accountIdsOf(machine);
    }

    private Set<String> requesterAccountIdsOfPerson(String personId) {
        ClientRequesterAccounts accounts = requesterAccounts.getIfAvailable();
        return accounts == null ? Set.of() : accounts.accountIdsOfPerson(personId);
    }
}
