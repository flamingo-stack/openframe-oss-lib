package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ApiAudit;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketRepeatDigest;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// What TicketService stores for an alert's dedup key; repeats are TicketDedupService's.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketServiceDedupKeyTest {

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketNumberService ticketNumberService;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketIdsForFilter ticketIdsForFilter;
    @Mock private TicketStalenessResolver ticketStalenessResolver;
    @Mock private MachineRepository machineRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private UserRepository userRepository;
    @Mock private AssignmentService assignmentService;
    @Mock private TicketLifecycleService ticketLifecycleService;
    @Mock private TicketResolverStamp ticketResolverStamp;
    @Mock private ClientOwnerScopeResolver clientOwnerScopeResolver;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private AuditRecorder auditRecorder;
    @Mock private TicketRequesters ticketRequesters;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    private TicketService service;

    @BeforeEach
    void setUp() {
        service = new TicketService(ticketRepository, ticketNumberService, ticketTagService, ticketIdsForFilter,
                new TicketQueryFilterMapper(ticketStalenessResolver, mock(TicketRequesterReader.class)), machineRepository,
                organizationRepository, userRepository, assignmentService, ticketLifecycleService,
                ticketResolverStamp, clientOwnerScopeResolver, List.of(),
                new ApiAudit(auditedMethodRunner, auditRecorder, mock(TagRepository.class),
                        mock(KnowledgeBaseItemRepository.class), mock(IntegratedToolRepository.class),
                        mock(ToolConnectionRepository.class), machineRepository),
                ticketRequesters);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
    }

    @Test
    void create_dedupKeyWithSpaces_storedTrimmedWithItsCase() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder().title("Disk failing").dedupKey(" S1:Alert-7 ").build());

        // verifications
        assertThat(savedTicket().getDedupKey()).isEqualTo("S1:Alert-7");
    }

    @Test
    void create_dedupKeyWithUnicodeSpaces_storedWithoutThem() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder().title("Disk failing").dedupKey(" s1:alert-7　").build());

        // verifications
        assertThat(savedTicket().getDedupKey()).isEqualTo("s1:alert-7");
    }

    // A control character is not a space: the key stays as sent instead of collapsing to "".
    @Test
    void create_dedupKeyOfAControlCharacter_storedAsSent() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder().title("Disk failing").dedupKey("\u0001").build());

        // verifications
        assertThat(savedTicket().getDedupKey()).isEqualTo("\u0001");
    }

    @Test
    void create_withDedupKey_activeWithNoRepeatsAndTheDigestOfItsContent() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder()
                .title("Disk failing").description("SMART errors on disk 0").dedupKey("s1:alert-7").build());

        // verifications
        Ticket saved = savedTicket();
        assertThat(saved.getDedupKeyActive()).isTrue();
        assertThat(saved.getRepeatCount()).isZero();
        assertThat(saved.getLastRepeatAt()).isNull();
        assertThat(saved.getLastRepeatDigest()).isEqualTo(TicketRepeatDigest.of("Disk failing", "SMART errors on disk 0"));
    }

    // Guards unchanged behaviour: dashboard, Fae and email creates never carry a key.
    @Test
    void create_withoutDedupKey_noDedupFields() {
        // execution
        service.createTicket(admin, CreateTicketInput.builder().title("Printer").build());

        // verifications
        Ticket saved = savedTicket();
        assertThat(saved.getDedupKey()).isNull();
        assertThat(saved.getDedupKeyActive()).isNull();
        assertThat(saved.getLastRepeatDigest()).isNull();
    }

    @Test
    void getTickets_dedupKeyFilter_passedToTheQuery() {
        // setup
        Query query = new Query();
        when(ticketRepository.buildTicketQuery(any(), any(), any(), any())).thenReturn(query);
        when(ticketRepository.findTicketsWithCursor(eq(query), any(), anyBoolean(), anyInt(), any(), any()))
                .thenReturn(List.of());

        // execution
        service.getTickets(admin, TicketFilterInput.builder().dedupKey("s1:alert-7").build(), null, null, null);

        // verifications
        ArgumentCaptor<TicketQueryFilter> filter = ArgumentCaptor.forClass(TicketQueryFilter.class);
        verify(ticketRepository).buildTicketQuery(filter.capture(), any(), any(), any());
        assertThat(filter.getValue().getDedupKey()).isEqualTo("s1:alert-7");
    }

    private Ticket savedTicket() {
        ArgumentCaptor<Ticket> saved = ArgumentCaptor.forClass(Ticket.class);
        verify(ticketRepository).save(saved.capture());
        return saved.getValue();
    }
}
