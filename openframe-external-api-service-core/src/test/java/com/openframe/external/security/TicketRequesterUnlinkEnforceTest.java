package com.openframe.external.security;

import com.openframe.access.AccessResolver;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.ticket.TicketDedupService;
import com.openframe.api.service.ticket.TicketFilterService;
import com.openframe.api.service.ticket.TicketLifecycleService;
import com.openframe.api.service.ticket.TicketNoteService;
import com.openframe.api.service.ticket.TicketService;
import com.openframe.api.service.ticket.TicketStatisticsService;
import com.openframe.api.service.ticket.TicketStatusService;
import com.openframe.api.service.ticket.TicketTagService;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.external.controller.TicketController;
import com.openframe.external.exception.GlobalExceptionHandler;
import com.openframe.external.mapper.TicketMapper;
import com.openframe.external.service.TicketReadService;
import com.openframe.external.web.ExternalApiWebConfig;
import com.openframe.security.access.BuiltInRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static com.openframe.external.security.ApiKeys.KEY_ID;
import static com.openframe.external.security.ApiKeys.OWNER;
import static com.openframe.external.security.ApiKeys.TENANT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code enforce}: unlinking a ticket's requester is a ticket change and needs Tickets Manage, as the others do. */
@WebMvcTest(controllers = TicketController.class,
        properties = ExternalApiSecurityConfig.MODE_PROPERTY + "=enforce")
@ContextConfiguration(classes = {ExternalApiSecurityConfig.class, ExternalApiWebConfig.class, TicketController.class,
        GlobalExceptionHandler.class, BaseGlobalExceptionHandler.class})
class TicketRequesterUnlinkEnforceTest {

    static final String REQUESTER_PATH = "/api/v1/tickets/{id}/requester";
    static final String TICKET_ID = "65f0c0ffee0123456789abcd";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccessResolver accessResolver;
    @MockitoBean
    private TenantIdProvider tenantIdProvider;
    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private TicketFilterService ticketFilterService;
    @MockitoBean
    private TicketStatusService ticketStatusService;
    @MockitoBean
    private TicketTagService ticketTagService;
    @MockitoBean
    private TicketNoteService ticketNoteService;
    @MockitoBean
    private TicketStatisticsService ticketStatisticsService;
    @MockitoBean
    private TicketLifecycleService ticketLifecycleService;
    @MockitoBean
    private TicketReadService ticketReadService;
    @MockitoBean
    private TicketMapper ticketMapper;
    @MockitoBean
    private ApiKeyPrincipalResolver principalResolver;
    @MockitoBean
    private TicketDedupService ticketDedupService;
    @MockitoBean
    private ApiAudit apiAudit;

    @BeforeEach
    void setUp() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
    }

    @Test
    void aReadOnlyKey_isRefusedAndTheRequesterStaysLinked() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.READ_ONLY));

        mockMvc.perform(delete(REQUESTER_PATH, TICKET_ID).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verify(ticketService, never()).unlinkRequesterFromTicket(any(), any());
    }

    @Test
    void aKeyThatManagesTickets_unlinksTheRequester() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.TECHNICIAN));

        mockMvc.perform(delete(REQUESTER_PATH, TICKET_ID).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk());

        verify(ticketService).unlinkRequesterFromTicket(any(), eq(TICKET_ID));
    }
}
