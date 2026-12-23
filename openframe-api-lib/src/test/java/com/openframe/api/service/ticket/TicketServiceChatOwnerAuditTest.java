package com.openframe.api.service.ticket;

import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.ticket.ClientTicketOwner;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TicketServiceChatOwnerAuditTest {

    private static final String TICKET_ID = "t-1";
    private static final String TITLE = "Printer is offline";
    private static final String DESCRIPTION = "It stopped after the update";
    private static final AuthPrincipal AGENT =
            AuthPrincipal.builder().machineId("machine-caller").actorType(ActorType.AGENT).build();
    private static final ClientTicketOwner CHAT_OWNER = new ClientTicketOwner("machine-chat", "org-chat", "profile-1");

    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private TicketRequesters ticketRequesters;

    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    @InjectMocks private TicketService ticketService;

    @Test
    void createTicketFromDialog_chatOwnerGiven_auditedAsATicketCreatedFromAChat() {
        // setup
        Ticket created = Ticket.builder().id(TICKET_ID).build();

        // execution
        audited().createTicketFromDialog(AGENT, CHAT_OWNER);

        // verifications
        verify(auditedMethodRunner).run(callCaptor.capture(), any(AuditedWork.class));
        AuditCall call = callCaptor.getValue();
        assertThat(call)
                .extracting(AuditCall::action, AuditCall::targetType)
                .containsExactly(AuditAction.TICKET_CREATE, AuditTargetType.TICKET);
        assertThat(call.targetIdOf().apply(created)).isEqualTo(TICKET_ID);
        assertThat(call.detailsOf().apply(created)).containsExactlyInAnyOrderEntriesOf(Map.of("via", "dialog"));
    }

    @Test
    void createTicketFromDialog_chatOwnerGiven_auditedLikeTheMethodItOverloads() {
        // setup
        Ticket created = Ticket.builder().id(TICKET_ID).organizationId("org-chat").deviceId("machine-chat").build();
        TicketService audited = audited();

        // execution
        audited.createTicketFromDialog(AGENT);
        audited.createTicketFromDialog(AGENT, CHAT_OWNER);

        // verifications
        verify(auditedMethodRunner, times(2)).run(callCaptor.capture(), any(AuditedWork.class));
        assertThat(callCaptor.getAllValues())
                .extracting(call -> auditedFacts(call, created))
                .hasSize(2)
                .containsOnly(auditedFacts(callCaptor.getAllValues().getFirst(), created));
    }

    @Test
    void createEscalationTicket_chatOwnerGiven_auditedAsAnEscalationNamedByTheTitle() {
        // setup
        Ticket created = Ticket.builder().id(TICKET_ID).build();

        // execution
        audited().createEscalationTicket(AGENT, CHAT_OWNER, TITLE, DESCRIPTION);

        // verifications
        verify(auditedMethodRunner).run(callCaptor.capture(), any(AuditedWork.class));
        AuditCall call = callCaptor.getValue();
        assertThat(call)
                .extracting(AuditCall::action, AuditCall::targetType)
                .containsExactly(AuditAction.TICKET_CREATE, AuditTargetType.TICKET);
        assertThat(call.targetIdOf().apply(created)).isEqualTo(TICKET_ID);
        assertThat(call.targetNameOf().apply(null)).isEqualTo(TITLE);
        assertThat(call.detailsOf().apply(created)).containsExactlyInAnyOrderEntriesOf(Map.of("via", "escalation"));
    }

    @Test
    void createEscalationTicket_chatOwnerGiven_auditedLikeTheMethodItOverloads() {
        // setup
        Ticket created = Ticket.builder().id(TICKET_ID).organizationId("org-chat").deviceId("machine-chat").build();
        TicketService audited = audited();

        // execution
        audited.createEscalationTicket(AGENT, TITLE, DESCRIPTION);
        audited.createEscalationTicket(AGENT, CHAT_OWNER, TITLE, DESCRIPTION);

        // verifications
        verify(auditedMethodRunner, times(2)).run(callCaptor.capture(), any(AuditedWork.class));
        assertThat(callCaptor.getAllValues())
                .extracting(call -> auditedFacts(call, created))
                .hasSize(2)
                .containsOnly(auditedFacts(callCaptor.getAllValues().getFirst(), created));
    }

    private TicketService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(ticketService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private static List<Object> auditedFacts(AuditCall call, Ticket created) {
        return List.of(
                call.action(),
                call.targetType(),
                call.targetIdInResult(),
                call.compare(),
                call.ignoresTargetOrganizationAndDevice(),
                String.valueOf(call.targetIdOf().apply(created)),
                String.valueOf(call.targetNameOf().apply(created)),
                String.valueOf(call.targetNameOf().apply(null)),
                String.valueOf(call.organizationIdOf().apply(created)),
                String.valueOf(call.deviceIdOf().apply(created)),
                call.detailsOf().apply(created),
                call.detailsOf().apply(null));
    }
}
