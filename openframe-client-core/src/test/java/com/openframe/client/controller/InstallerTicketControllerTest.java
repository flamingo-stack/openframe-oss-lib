package com.openframe.client.controller;

import com.openframe.client.dto.installer.InstallerTicketRequest;
import com.openframe.client.dto.installer.InstallerTicketResponse;
import com.openframe.client.exception.InstallCodeNotFoundException;
import com.openframe.client.exception.InstallerOutdatedException;
import com.openframe.client.exception.InstallerRateLimitedException;
import com.openframe.client.service.installer.InstallerTicketService;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class InstallerTicketControllerTest {

    private static final String PATH = "/api/installer/ticket";
    private static final String CODE = "Zyxwvutsrqponmlkjihgfedcba987654";
    private static final String TICKET = "Abcdefghijklmnopqrstuvwxyz012345";
    private static final String EDGE_IP = "203.0.113.7";
    private static final String CONNECTION_IP = "198.51.100.9";
    private static final InstallerTicketRequest REQUEST = new InstallerTicketRequest(CODE, "0.1.0", "windows");
    private static final String BODY = """
            {"code": "Zyxwvutsrqponmlkjihgfedcba987654", "installerVersion": "0.1.0", "platform": "windows"}""";

    @Mock
    private InstallerTicketService ticketService;

    @InjectMocks
    private InstallerTicketController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new BaseGlobalExceptionHandler())
                .build();
    }

    @Test
    void issue_validBody_returns200WithTheTicketReply() throws Exception {
        // setup
        when(ticketService.issue(REQUEST, EDGE_IP))
                .thenReturn(new InstallerTicketResponse(TICKET, "org-1", "admin-1", "Acme IT"));

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticket").value(TICKET))
                .andExpect(jsonPath("$.organizationId").value("org-1"))
                .andExpect(jsonPath("$.userId").value("admin-1"))
                .andExpect(jsonPath("$.mspName").value("Acme IT"));
    }

    @Test
    void issue_macosPlatform_accepted() throws Exception {
        // setup
        String body = """
                {"code": "Zyxwvutsrqponmlkjihgfedcba987654", "installerVersion": "0.1.0", "platform": "macos"}""";
        when(ticketService.issue(new InstallerTicketRequest(CODE, "0.1.0", "macos"), EDGE_IP))
                .thenReturn(new InstallerTicketResponse(TICKET, "org-1", "admin-1", "Acme IT"));

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isOk());
    }

    @Test
    void issue_noEdgeHeader_limitsByTheConnectionAddress() throws Exception {
        // setup
        when(ticketService.issue(REQUEST, CONNECTION_IP))
                .thenReturn(new InstallerTicketResponse(TICKET, "org-1", "admin-1", "Acme IT"));

        // execution
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY).with(request -> {
                    request.setRemoteAddr(CONNECTION_IP);
                    return request;
                }))
                .andExpect(status().isOk());

        // verifications
        verify(ticketService).issue(REQUEST, CONNECTION_IP);
    }

    @Test
    void issue_blankEdgeHeader_limitsByTheConnectionAddress() throws Exception {
        // setup
        when(ticketService.issue(REQUEST, CONNECTION_IP))
                .thenReturn(new InstallerTicketResponse(TICKET, "org-1", "admin-1", "Acme IT"));

        // execution
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY).header("X-Client-Ip", " ")
                        .with(request -> {
                            request.setRemoteAddr(CONNECTION_IP);
                            return request;
                        }))
                .andExpect(status().isOk());

        // verifications
        verify(ticketService).issue(REQUEST, CONNECTION_IP);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"installerVersion\": \"0.1.0\", \"platform\": \"windows\"}",
            "{\"code\": \"\", \"installerVersion\": \"0.1.0\", \"platform\": \"windows\"}",
            "{\"code\": \" \", \"installerVersion\": \"0.1.0\", \"platform\": \"windows\"}",
            "{\"code\": \"Zyxwvutsrqponmlkjihgfedcba987654\", \"platform\": \"windows\"}",
            "{\"code\": \"Zyxwvutsrqponmlkjihgfedcba987654\", \"installerVersion\": \" \", \"platform\": \"windows\"}",
            "{\"code\": \"Zyxwvutsrqponmlkjihgfedcba987654\", \"installerVersion\": \"0.1.0\"}",
            "{\"code\": \"Zyxwvutsrqponmlkjihgfedcba987654\", \"installerVersion\": \"0.1.0\", \"platform\": \"\"}",
            "{\"code\": \"Zyxwvutsrqponmlkjihgfedcba987654\", \"installerVersion\": \"0.1.0\", \"platform\": \"linux\"}",
            "{\"code\": \"Zyxwvutsrqponmlkjihgfedcba987654\", \"installerVersion\": \"0.1.0\", \"platform\": \"windows \"}",
            "{}"
    })
    void issue_bodyOfTheWrongShape_returns400AndIssuesNothing(String body) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(ticketService);
    }

    @Test
    void issue_codeLongerThan64Characters_returns400AndIssuesNothing() throws Exception {
        // setup
        String body = "{\"code\": \"" + "a".repeat(65) + "\", \"installerVersion\": \"0.1.0\", \"platform\": \"windows\"}";

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(ticketService);
    }

    @Test
    void issue_installerVersionLongerThan64Characters_returns400AndIssuesNothing() throws Exception {
        // setup
        String body = "{\"code\": \"Zyxwvutsrqponmlkjihgfedcba987654\", \"installerVersion\": \"" + "1".repeat(65)
                + "\", \"platform\": \"windows\"}";

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(ticketService);
    }

    @Test
    void issue_fieldsExactly64CharactersLong_accepted() throws Exception {
        // setup
        String code = "a".repeat(64);
        String installerVersion = "1".repeat(64);
        String body = "{\"code\": \"" + code + "\", \"installerVersion\": \"" + installerVersion
                + "\", \"platform\": \"windows\"}";
        InstallerTicketRequest longRequest = new InstallerTicketRequest(code, installerVersion, "windows");
        when(ticketService.issue(longRequest, EDGE_IP)).thenThrow(new InstallCodeNotFoundException());

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isNotFound());
    }

    @Test
    void issue_codeRejected_returns404WithTheInstallCodeErrorCode() throws Exception {
        // setup
        when(ticketService.issue(REQUEST, EDGE_IP)).thenThrow(new InstallCodeNotFoundException());

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INSTALL_CODE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Install code not found"));
    }

    @Test
    void issue_installerOutdated_returns426() throws Exception {
        // setup
        when(ticketService.issue(REQUEST, EDGE_IP)).thenThrow(new InstallerOutdatedException());

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isUpgradeRequired())
                .andExpect(jsonPath("$.code").value("INSTALLER_OUTDATED"));
    }

    @Test
    void issue_rateLimited_returns429() throws Exception {
        // setup
        when(ticketService.issue(REQUEST, EDGE_IP)).thenThrow(new InstallerRateLimitedException());

        // execution
        // verifications
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY).header("X-Client-Ip", EDGE_IP))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("INSTALLER_RATE_LIMITED"));
    }
}
