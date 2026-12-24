package com.openframe.data.document.ticket;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
public class ClientTicketOwner extends TicketOwner {

    private String machineId;

    // The customer the machine belonged to when the ticket was created; never updated, null before the backfill.
    private String organizationId;

    @ToString.Exclude
    private String personId;

    private Boolean signInMissing;

    public ClientTicketOwner(String machineId, String organizationId) {
        this.type = TicketOwnerType.CLIENT;
        this.machineId = machineId;
        this.organizationId = organizationId;
    }

    public ClientTicketOwner(String machineId, String organizationId, String personId) {
        this(machineId, organizationId);
        this.personId = personId;
    }
}
