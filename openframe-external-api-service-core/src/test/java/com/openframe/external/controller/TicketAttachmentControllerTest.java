package com.openframe.external.controller;

import com.openframe.api.exception.ticket.TicketNotFoundException;
import com.openframe.data.document.ticket.TicketAttachment;
import com.openframe.external.exception.TicketAttachmentNotFoundException;
import com.openframe.external.security.ApiKeyPrincipalResolver;
import com.openframe.external.service.TicketAttachmentDownloadService;
import com.openframe.external.service.TicketAttachmentDownloadService.DownloadUrl;
import com.openframe.external.support.ExternalApiMockMvc;
import com.openframe.security.authentication.AuthPrincipal;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;

import java.lang.reflect.Method;
import java.util.Arrays;

import static com.openframe.external.support.ExternalApiMockMvc.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketAttachmentControllerTest {

    private static final String TICKET_ID = "6750a1b2c3d4e5f601234567";
    private static final String ATTACHMENT_ID = "6750a1b2c3d4e5f60abcdef0";
    private static final String URL = "/api/v1/tickets/" + TICKET_ID + "/attachments/" + ATTACHMENT_ID + "/download-url";

    @Mock
    private TicketAttachmentDownloadService ticketAttachmentDownloadService;
    @Mock
    private ApiKeyPrincipalResolver principalResolver;

    private final AuthPrincipal principal = AuthPrincipal.builder().id(USER_ID).build();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(principalResolver.resolve(USER_ID)).thenReturn(principal);
        mockMvc = ExternalApiMockMvc.standalone(
                new TicketAttachmentController(ticketAttachmentDownloadService, principalResolver));
    }

    @Test
    void getDownloadUrl_fileOfTheTicket_onlyTheSignedLinkReturned() throws Exception {
        // setup
        TicketAttachment attachment = TicketAttachment.builder().id(ATTACHMENT_ID).storagePath("attachments/secret").build();
        when(ticketAttachmentDownloadService.generateDownloadUrl(same(principal), eq(TICKET_ID), eq(ATTACHMENT_ID)))
                .thenReturn(new DownloadUrl("https://storage.example/signed", attachment));

        // execution / verifications
        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.downloadUrl").value("https://storage.example/signed"))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void getDownloadUrl_ticketNotAccessible_404TicketNotFound() throws Exception {
        // setup
        when(ticketAttachmentDownloadService.generateDownloadUrl(same(principal), eq(TICKET_ID), eq(ATTACHMENT_ID)))
                .thenThrow(new TicketNotFoundException(TICKET_ID));

        // execution / verifications
        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));
    }

    @Test
    void getDownloadUrl_fileNotOfTheTicket_404AttachmentNotFound() throws Exception {
        // setup
        when(ticketAttachmentDownloadService.generateDownloadUrl(same(principal), eq(TICKET_ID), eq(ATTACHMENT_ID)))
                .thenThrow(new TicketAttachmentNotFoundException(ATTACHMENT_ID));

        // execution / verifications
        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_ATTACHMENT_NOT_FOUND"));
    }

    @Test
    void getDownloadUrl_openApi_documentsThe404() {
        Method endpoint = Arrays.stream(TicketAttachmentController.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(GetMapping.class))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no GET endpoint"));

        assertThat(endpoint.getAnnotation(ApiResponses.class).value())
                .extracting(ApiResponse::responseCode)
                .contains("404");
    }
}
