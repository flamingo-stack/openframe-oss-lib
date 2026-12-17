package com.openframe.external.controller;

import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.ticket.conversation.ConversationAttachment;
import com.openframe.api.dto.ticket.conversation.ConversationAuthor;
import com.openframe.api.dto.ticket.conversation.ConversationAuthorRole;
import com.openframe.api.dto.ticket.conversation.ConversationChannel;
import com.openframe.api.dto.ticket.conversation.ConversationEmail;
import com.openframe.api.dto.ticket.conversation.ConversationEntry;
import com.openframe.api.dto.ticket.conversation.ConversationEntryType;
import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.core.exception.BadRequestException;
import com.openframe.external.dto.ticket.TicketConversationResponse;
import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketConversationService;
import com.openframe.external.support.ExternalApiMockMvc;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static com.openframe.external.support.ExternalApiMockMvc.USER_ID;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketConversationControllerTest {

    private static final String TICKET_ID = "6750a1b2c3d4e5f601234567";
    private static final String URL = "/api/v1/tickets/" + TICKET_ID + "/conversation";

    @Mock private TicketConversationService ticketConversationService;
    @Mock private ApiKeyPrincipalResolver principalResolver;

    private final AuthPrincipal principal = AuthPrincipal.builder().id(USER_ID).build();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(principalResolver.resolve(USER_ID)).thenReturn(principal);
        mockMvc = ExternalApiMockMvc.standalone(new TicketConversationController(ticketConversationService, principalResolver));
    }

    @Test
    void getConversation_noParams_defaultLimit50AndEntriesSerialized() throws Exception {
        // setup
        ConversationEntry email = new ConversationEntry("m1", ConversationEntryType.MESSAGE, ConversationChannel.EMAIL,
                new ConversationAuthor(ConversationAuthorRole.EMAIL_SENDER, "ada@contoso.com", "Ada"), "Printer is offline",
                Instant.parse("2026-12-01T10:00:00Z"), null,
                new ConversationEmail("INBOUND", "ada@contoso.com", List.of("help@msp.example"), List.of(),
                        "Printer", "DELIVERED", false),
                List.of(new ConversationAttachment("att-1", "photo.png", "image/png", 2048L)));
        when(ticketConversationService.getConversation(same(principal), eq(TICKET_ID), isNull(), eq(50)))
                .thenReturn(new TicketConversationResponse(List.of(email),
                        PageInfo.builder().hasNextPage(true).endCursor("next").build()));

        // execution / verifications
        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("m1"))
                .andExpect(jsonPath("$.items[0].type").value("MESSAGE"))
                .andExpect(jsonPath("$.items[0].channel").value("EMAIL"))
                .andExpect(jsonPath("$.items[0].author.role").value("EMAIL_SENDER"))
                .andExpect(jsonPath("$.items[0].author.name").value("Ada"))
                .andExpect(jsonPath("$.items[0].text").value("Printer is offline"))
                .andExpect(jsonPath("$.items[0].email.subject").value("Printer"))
                .andExpect(jsonPath("$.items[0].email.deliveryState").value("DELIVERED"))
                .andExpect(jsonPath("$.items[0].attachments[0].name").value("photo.png"))
                .andExpect(jsonPath("$.items[0].attachments[0].size").value(2048))
                .andExpect(jsonPath("$.pageInfo.hasNextPage").value(true))
                .andExpect(jsonPath("$.pageInfo.endCursor").value("next"));
    }

    @Test
    void getConversation_cursorAndLimit_passedToService() throws Exception {
        // setup
        when(ticketConversationService.getConversation(any(), any(), any(), anyInt()))
                .thenReturn(new TicketConversationResponse(List.of(), PageInfo.builder().build()));

        // execution
        mockMvc.perform(get(URL).param("cursor", "abc").param("limit", "100"))
                .andExpect(status().isOk());

        // verifications
        verify(ticketConversationService).getConversation(same(principal), eq(TICKET_ID), eq("abc"), eq(100));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "-1"})
    void getConversation_limitOutOfRange_badRequestAndServiceNotCalled(String limit) throws Exception {
        mockMvc.perform(get(URL).param("limit", limit))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(ticketConversationService);
    }

    @Test
    void getConversation_unknownTicket_notFound() throws Exception {
        // setup
        when(ticketConversationService.getConversation(any(), eq(TICKET_ID), any(), anyInt()))
                .thenThrow(new TicketNotFoundException(TICKET_ID));

        // execution / verifications
        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));
    }

    @Test
    void getConversation_unreadableCursor_badRequest() throws Exception {
        // setup
        when(ticketConversationService.getConversation(any(), any(), eq("broken"), anyInt()))
                .thenThrow(new BadRequestException("Invalid cursor: broken"));

        // execution / verifications
        mockMvc.perform(get(URL).param("cursor", "broken"))
                .andExpect(status().isBadRequest());
    }
}
