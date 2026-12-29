package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.UpdateTicketInput;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TicketServiceAuditTest {

    private static final AuthPrincipal ADMIN = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private TicketRequesters ticketRequesters;
    @InjectMocks private TicketService ticketService;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    @Test
    void createTicket_created_leavesTheStatusAndAssigneeToTheTicket() {
        // setup
        CreateTicketInput input = CreateTicketInput.builder().title("Printer offline").statusId("st-asked")
                .assigneeId("u-1").build();
        Ticket created = Ticket.builder().id("t-1").build();

        // execution
        audited().createTicket(ADMIN, input);

        // verifications
        Map<String, Object> details = capturedCall().detailsOf().apply(created);
        assertThat(details).doesNotContainKeys("statusId", "assigneeId");
    }

    @Test
    void createTicket_refused_namesTheEventByTheAskedTitle() {
        audited().createTicket(ADMIN, askedCreate());

        assertThat(capturedCall().targetNameOf().apply(null)).isEqualTo("Printer offline");
    }

    @Test
    void createTicket_refused_keepsTheAskedStatusDeviceAndCustomerInTheDetails() {
        audited().createTicket(ADMIN, askedCreate());

        assertThat(capturedCall().detailsOf().apply(null)).containsAllEntriesOf(Map.of(
                "statusId", "st-asked", "deviceId", "device-other", "organizationId", "org-1"));
    }

    @Test
    void createTicket_refused_setsTheEventsCustomerAndDeviceToTheAskedOnes() {
        audited().createTicket(ADMIN, askedCreate());

        assertThat(capturedCall())
                .extracting(call -> call.organizationIdOf().apply(null), call -> call.deviceIdOf().apply(null))
                .containsExactly("org-1", "device-other");
    }

    @Test
    void updateTicket_refused_keepsTheAskedTitleDeviceCustomerAssigneeRequesterAndTagsInTheDetails() {
        audited().updateTicket(ADMIN, "t-1", UpdateTicketInput.builder().id("t-1").title("Printer offline")
                .deviceId("device-other").organizationId("org-1").assigneeId("u-1").requesterId("u-2")
                .tagIds(List.of("tag-1")).build());

        assertThat(capturedCall().detailsOf().apply(null))
                .containsAllEntriesOf(Map.of(
                        "title", "Printer offline",
                        "deviceId", "device-other",
                        "organizationId", "org-1",
                        "assigneeId", "u-1",
                        "requesterId", "u-2",
                        "tagIds", List.of("tag-1")))
                .containsEntry("sentEmpty", null)
                .hasSize(7);
    }

    @Test
    void updateTicket_refusedWithAnEmptyTagList_saysThatItWasSentEmpty() {
        // setup
        UpdateTicketInput input = UpdateTicketInput.builder().id("t-1").tagIds(List.of()).build();

        // execution
        audited().updateTicket(ADMIN, "t-1", input);

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).containsEntry("sentEmpty", List.of("tagIds"));
    }

    @Test
    void updateTicket_refusedWithoutATagList_saysNothingAboutTags() {
        // setup
        UpdateTicketInput input = UpdateTicketInput.builder().id("t-1").title("Printer offline").build();

        // execution
        audited().updateTicket(ADMIN, "t-1", input);

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).containsEntry("sentEmpty", null);
    }

    @Test
    void updateTicket_savedWithAnEmptyTagList_leavesTheAskedValuesToTheChanges() {
        // setup
        UpdateTicketInput input = UpdateTicketInput.builder().id("t-1").tagIds(List.of()).build();
        Ticket saved = Ticket.builder().id("t-1").build();

        // execution
        audited().updateTicket(ADMIN, "t-1", input);

        // verifications
        assertThat(capturedCall().detailsOf().apply(saved)).isEmpty();
    }

    @Test
    void unlinkRequesterFromTicket_called_auditedAsRequesterUnlinkOfThatTicket() {
        audited().unlinkRequesterFromTicket(ADMIN, "t-1");

        assertThat(capturedCall().action()).isEqualTo(AuditAction.TICKET_REQUESTER_UNLINK);
    }

    private TicketService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(ticketService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }

    private static CreateTicketInput askedCreate() {
        return CreateTicketInput.builder().title("Printer offline").statusId("st-asked").deviceId("device-other")
                .organizationId("org-1").build();
    }
}
