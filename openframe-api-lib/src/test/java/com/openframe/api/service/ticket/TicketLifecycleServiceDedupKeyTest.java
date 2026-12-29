package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.TransitionTicketInput;
import com.openframe.api.service.ticket.spi.TicketEventListener;
import com.openframe.api.service.ApiAudit;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// A reopened alert ticket takes its dedup key back unless another open ticket holds it by now.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketLifecycleServiceDedupKeyTest {

    private static final String TICKET_ID = "ticket-1";
    private static final String KEY = "s1:alert-7";

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketStatusDefinitionRepository statusRepository;
    @Mock private TicketTransitionPolicyValidator transitionPolicy;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketIdsForFilter ticketIdsForFilter;
    @Mock private TicketQueryFilterMapper ticketQueryFilterMapper;
    @Mock private TicketResolverStamp ticketResolverStamp;
    @Mock private TicketStatusHistoryService historyService;
    @Mock private TicketEventListener listener;

    private final TicketStatusDefinition resolved = definition("st-resolved", TicketStatusKind.RESOLVED);
    private final TicketStatusDefinition techRequired = definition("st-tech", TicketStatusKind.TECH_REQUIRED);
    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    private TicketLifecycleService service;
    private Ticket ticket;

    @BeforeEach
    void setUp() {
        service = new TicketLifecycleService(ticketRepository, statusRepository, transitionPolicy,
                tenantIdProvider, ticketTagService, ticketIdsForFilter, ticketQueryFilterMapper,
                ticketResolverStamp, historyService, List.of(listener), new ApiAudit(
                mock(AuditedMethodRunner.class, CALLS_REAL_METHODS), mock(AuditRecorder.class),
                mock(TagRepository.class), mock(KnowledgeBaseItemRepository.class),
                mock(IntegratedToolRepository.class), mock(ToolConnectionRepository.class),
                mock(MachineRepository.class)));
        ticket = Ticket.builder()
                .id(TICKET_ID)
                .statusId(resolved.getId())
                .statusKind(TicketStatusKind.RESOLVED)
                .resolvedAt(Instant.now())
                .dedupKey(KEY)
                .dedupKeyActive(false)
                .build();
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
        when(statusRepository.findById(resolved.getId())).thenReturn(Optional.of(resolved));
        when(transitionPolicy.resolveTarget(techRequired.getId())).thenReturn(techRequired);
    }

    @Test
    void reopen_keyFree_ticketTakesItsKeyAgain() {
        // setup
        when(ticketRepository.isDedupKeyHeldByAnotherOpenTicket(KEY, TICKET_ID)).thenReturn(false);

        // execution
        service.transition(admin, reopen());

        // verifications
        assertThat(ticket.getDedupKeyActive()).isTrue();
        assertThat(ticket.getDedupKey()).isEqualTo(KEY);
        verify(ticketRepository).save(ticket);
    }

    @Test
    void reopen_keyHeldByAnotherOpenTicket_reopensWithoutTheActiveKeyButKeepsIt() {
        // setup
        ticket.setDedupKeyActive(true);
        when(ticketRepository.isDedupKeyHeldByAnotherOpenTicket(KEY, TICKET_ID)).thenReturn(true);

        // execution
        Ticket result = service.transition(admin, reopen());

        // verifications
        assertThat(result.getStatusKind()).isEqualTo(TicketStatusKind.TECH_REQUIRED);
        assertThat(result.getDedupKeyActive()).isFalse();
        assertThat(result.getDedupKey()).isEqualTo(KEY);
        verify(ticketRepository).save(ticket);
    }

    private TransitionTicketInput reopen() {
        return TransitionTicketInput.builder().ticketId(TICKET_ID).toStatusId(techRequired.getId()).reason("reopen").build();
    }

    private static TicketStatusDefinition definition(String id, TicketStatusKind kind) {
        return TicketStatusDefinition.builder().id(id).kind(kind).name(id).build();
    }
}
