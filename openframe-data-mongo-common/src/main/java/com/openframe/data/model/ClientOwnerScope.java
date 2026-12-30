package com.openframe.data.model;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketOwner;
import com.openframe.data.document.ticket.TicketRequester;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.springframework.util.StringUtils.hasText;

@Getter
@ToString
@EqualsAndHashCode
public class ClientOwnerScope {

    private final String machineId;
    private final String organizationId;
    private final Instant organizationAssignedAt;
    private final Set<String> requesterAccountIds;
    @ToString.Exclude
    private final String personId;

    public ClientOwnerScope(String machineId, String organizationId, Instant organizationAssignedAt) {
        this(machineId, organizationId, organizationAssignedAt, Set.of());
    }

    public ClientOwnerScope(String machineId, String organizationId, Instant organizationAssignedAt,
                            Set<String> requesterAccountIds) {
        this(machineId, organizationId, organizationAssignedAt, requesterAccountIds, null);
    }

    private ClientOwnerScope(String machineId, String organizationId, Instant organizationAssignedAt,
                             Set<String> requesterAccountIds, String personId) {
        this.machineId = machineId;
        this.organizationId = organizationId;
        this.organizationAssignedAt = organizationAssignedAt;
        this.requesterAccountIds = requesterAccountIds == null ? Set.of() : Set.copyOf(requesterAccountIds);
        this.personId = personId;
    }

    public ClientOwnerScope withPerson(String signedInPersonId) {
        return withPerson(signedInPersonId, Set.of());
    }

    public ClientOwnerScope withPerson(String signedInPersonId, Set<String> accountIdsOfThePerson) {
        if (!hasText(signedInPersonId)) {
            return new ClientOwnerScope(machineId, organizationId, organizationAssignedAt, requesterAccountIds, null);
        }
        return new ClientOwnerScope(machineId, organizationId, organizationAssignedAt, accountIdsOfThePerson,
                signedInPersonId);
    }

    public static ClientOwnerScope of(String machineId, Machine machine, Set<String> requesterAccountIds) {
        if (machine == null || machine.getOrganizationId() == null) {
            return new ClientOwnerScope(machineId, null, null, requesterAccountIds);
        }
        String organizationId = machine.getOrganizationId();
        Instant organizationAssignedAt = machine.getOrganizationAssignedAt();
        return new ClientOwnerScope(machineId, organizationId, organizationAssignedAt, requesterAccountIds);
    }

    public static Set<String> linkedAccountIdsOf(Machine machine) {
        List<String> directoryUserIds = machine == null ? null : machine.getDirectoryUserIds();
        return directoryUserIds == null ? Set.of() : Set.copyOf(directoryUserIds);
    }

    public boolean allows(Ticket ticket) {
        return isOwnerMachineTicket(ticket) || isLinkedRequesterEmailTicket(ticket);
    }

    public boolean allows(TicketOwner owner, Instant createdAt) {
        if (!(owner instanceof ClientTicketOwner client)) {
            return false;
        }
        String ownerMachineId = client.getMachineId();
        String ownerOrganizationId = client.getOrganizationId();
        String ownerPersonId = client.getPersonId();
        return allows(ownerMachineId, ownerOrganizationId, ownerPersonId, createdAt);
    }

    public boolean allows(String ownerMachineId, String ownerOrganizationId, String ownerPersonId,
                          Instant createdAt) {
        if (ownerPersonId != null) {
            return ownerPersonId.equals(personId);
        }
        return isOnOwnerDevice(ownerMachineId) && isOfSameCustomer(ownerOrganizationId) && isSinceAssignment(createdAt);
    }

    public boolean isOnOwnerDevice(String ownerMachineId) {
        return ownerMachineId != null && ownerMachineId.equals(machineId);
    }

    private boolean isOfSameCustomer(String ownerOrganizationId) {
        return organizationId == null || ownerOrganizationId == null || organizationId.equals(ownerOrganizationId);
    }

    private boolean isOwnerMachineTicket(Ticket ticket) {
        TicketOwner owner = ticket.getOwner();
        Instant createdAt = ticket.getCreatedAt();
        return allows(owner, createdAt);
    }

    private boolean isLinkedRequesterEmailTicket(Ticket ticket) {
        TicketRequester requester = ticket.getRequester();
        return ticket.getCreationSource() == TicketCreationSource.EMAIL
                && requester != null
                && requester.getAccountId() != null
                && requesterAccountIds.contains(requester.getAccountId());
    }

    private boolean isSinceAssignment(Instant createdAt) {
        return organizationAssignedAt == null || (createdAt != null && !createdAt.isBefore(organizationAssignedAt));
    }
}
