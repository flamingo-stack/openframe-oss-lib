package com.openframe.external.controller;

import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ticket.TicketDedupService;
import com.openframe.api.service.ticket.TicketFilterService;
import com.openframe.api.service.ticket.TicketLifecycleService;
import com.openframe.api.service.ticket.TicketNoteService;
import com.openframe.api.service.ticket.TicketRequesterReader;
import com.openframe.api.service.ticket.TicketService;
import com.openframe.api.service.ticket.TicketStatisticsService;
import com.openframe.api.service.ticket.TicketStatusService;
import com.openframe.api.service.ticket.TicketTagService;
import com.openframe.api.service.ticket.spi.TicketPeople;
import com.openframe.api.service.ticket.spi.TicketPerson;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.repository.ticket.TicketAttachmentRepository;
import com.openframe.data.repository.ticket.TicketNoteRepository;
import com.openframe.external.mapper.TicketMapper;
import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketReadService;
import com.openframe.external.support.ExternalApiMockMvc;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.openframe.external.support.ExternalApiMockMvc.USER_ID;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TicketSignInRequesterAnswerTest {

    private static final String TICKET_ID = "65f0c0ffee0123456789abcd";
    private static final String PROFILE_ID = "profile-1";
    private static final String PERSON_NAME = "Annie Lee";

    @Mock private TicketService ticketService;
    @Mock private TicketFilterService ticketFilterService;
    @Mock private TicketStatusService ticketStatusService;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketNoteService ticketNoteService;
    @Mock private TicketStatisticsService ticketStatisticsService;
    @Mock private TicketLifecycleService ticketLifecycleService;
    @Mock private TicketDedupService ticketDedupService;
    @Mock private TicketAttachmentRepository ticketAttachmentRepository;
    @Mock private TicketNoteRepository ticketNoteRepository;
    @Mock private ApiKeyPrincipalResolver principalResolver;
    @Mock private ObjectProvider<TicketPeople> ticketPeopleProvider;
    @Mock private TicketPeople ticketPeople;
    @Mock private ApiAudit apiAudit;

    private MockMvc mockMvc;
    private AuthPrincipal principal;
    private Ticket ticket;

    @BeforeEach
    void setUp() {
        TicketMapper ticketMapper = new TicketMapper();
        TicketRequesterReader requesterReader = new TicketRequesterReader(ticketPeopleProvider);
        TicketReadService ticketReadService = new TicketReadService(ticketService, ticketTagService, ticketNoteService,
                ticketAttachmentRepository, ticketNoteRepository, ticketStatusService, ticketLifecycleService,
                requesterReader, ticketMapper);
        TicketController controller = new TicketController(ticketService, ticketFilterService, ticketStatusService,
                ticketTagService, ticketNoteService, ticketStatisticsService, ticketLifecycleService,
                ticketReadService, ticketMapper, principalResolver, ticketDedupService, apiAudit);
        mockMvc = ExternalApiMockMvc.standalone(controller);
        principal = AuthPrincipal.builder().id(USER_ID).build();
        RequesterPerson requester = RequesterPerson.of(PROFILE_ID, RequesterSource.FAE_SIGN_IN);
        ticket = Ticket.builder().id(TICKET_ID).requesterPerson(requester).build();
    }

    @Test
    void getTicket_requesterFilledFromTheSignIn_answerSaysFaeSignIn() throws Exception {
        // setup
        stubTicketAndItsPerson();

        // execution
        mockMvc.perform(get("/api/v1/tickets/" + TICKET_ID))

                // verifications
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requesterId").value(PROFILE_ID))
                .andExpect(jsonPath("$.requesterName").value(PERSON_NAME))
                .andExpect(jsonPath("$.requesterSource").value("FAE_SIGN_IN"));
    }

    private void stubTicketAndItsPerson() {
        TicketPerson person = TicketPerson.builder().profileId(PROFILE_ID).displayName(PERSON_NAME).build();
        when(principalResolver.resolve(USER_ID)).thenReturn(principal);
        when(ticketService.getTicket(principal, TICKET_ID)).thenReturn(Optional.of(ticket));
        when(ticketTagService.getTagsByTicketIds(List.of(TICKET_ID))).thenReturn(List.of(List.of()));
        when(ticketNoteService.getNotesByTicketIds(List.of(TICKET_ID))).thenReturn(List.of(List.of()));
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.followingFolds(Set.of(PROFILE_ID))).thenReturn(Map.of(PROFILE_ID, person));
    }
}
