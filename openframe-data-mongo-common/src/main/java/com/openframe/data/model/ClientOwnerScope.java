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

@Getter
@ToString
@EqualsAndHashCode
public class ClientOwnerScope {

    private final String machineId;
    private final String organizationId;
    private final Instant organizationAssignedAt;
    private final Set<String> requesterAccountIds;

    public ClientOwnerScope(String machineId, String organizationId, Instant organizationAssignedAt) {
        this(machineId, organizationId, organizationAssignedAt, Set.of());
    }

    public ClientOwnerScope(String machineId, String organizationId, Instant organizationAssignedAt,
                            Set<String> requesterAccountIds) {
        this.machineId = machineId;
        this.organizationId = organizationId;
        this.organizationAssignedAt = organizationAssignedAt;
        this.requesterAccountIds = requesterAccountIds == null ? Set.of() : Set.copyOf(requesterAccountIds);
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
        return owner instanceof ClientTicketOwner client
                && allows(client.getMachineId(), client.getOrganizationId(), createdAt);
    }

    public boolean allows(String ownerMachineId, String ownerOrganizationId, Instant createdAt) {
        if (ownerMachineId == null || !ownerMachineId.equals(machineId)) {
            return false;
        }
        boolean sameCustomer = organizationId == null
                || ownerOrganizationId == null
                || organizationId.equals(ownerOrganizationId);
        return sameCustomer && isSinceAssignment(createdAt);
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
