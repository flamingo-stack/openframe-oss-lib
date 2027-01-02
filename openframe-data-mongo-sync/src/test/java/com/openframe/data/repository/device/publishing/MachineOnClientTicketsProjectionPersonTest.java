package com.openframe.data.repository.device.publishing;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.TicketOwner;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.ticket.TicketProjectionRepository;
import com.openframe.publishing.api.model.ReconciliationResult;
import com.openframe.publishing.api.model.ReconciliationResult.Mismatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MachineOnClientTicketsProjectionPersonTest {

    private static final String TENANT = "tenant-a";
    private static final String MACHINE = "machine-1";
    private static final String PREVIOUS_CUSTOMER = "org-a";
    private static final String CURRENT_CUSTOMER = "org-b";
    private static final String TICKET_OF_A_PERSON = "ticket-1-person";
    private static final String TICKET_OF_NOBODY = "ticket-2-nobody";

    @Mock private TicketProjectionRepository ticketProjectionRepository;
    @Mock private MachineRepository machineRepository;

    @InjectMocks private MachineOnClientTicketsProjection projection;

    @Test
    void reconcile_openTicketsOfThePreviousCustomer_onlyTicketsWithoutAPersonAreMismatches() {
        // setup
        Machine machine = new Machine();
        machine.setTenantId(TENANT);
        machine.setMachineId(MACHINE);
        machine.setOrganizationId(CURRENT_CUSTOMER);
        when(ticketProjectionRepository.findStatusId(TENANT, TicketStatusKind.ARCHIVED))
                .thenReturn(Optional.of("status-archived"));
        when(machineRepository.findByTenantIdInAndMachineIdIn(Set.of(TENANT), Set.of(MACHINE)))
                .thenReturn(List.of(machine));
        TicketClientOwnerView ofAPerson = viewOfThePreviousCustomer(TICKET_OF_A_PERSON, "profile-1");
        TicketClientOwnerView ofNobody = viewOfThePreviousCustomer(TICKET_OF_NOBODY, null);

        // execution
        ReconciliationResult result = projection.reconcile(List.of(ofAPerson, ofNobody));

        // verifications
        assertThat(result.getMismatches()).extracting(Mismatch::getProjectedItemId).containsExactly(TICKET_OF_NOBODY);
    }

    private static TicketClientOwnerView viewOfThePreviousCustomer(String ticketId, String personId) {
        TicketOwner owner = new ClientTicketOwner(MACHINE, PREVIOUS_CUSTOMER, personId);
        return new TicketClientOwnerView(ticketId, TENANT, TicketStatusKind.TECH_REQUIRED, owner);
    }
}
