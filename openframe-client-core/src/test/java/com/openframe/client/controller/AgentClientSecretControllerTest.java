package com.openframe.client.controller;

import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.auth.AgentClientSecretService;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static com.openframe.core.exception.ErrorCode.CLIENT_SECRET_INVALID;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AgentClientSecretControllerTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String PATH = "/agent/client-secret";
    private static final String CLIENT_SECRET_HEADER = "X-Client-Secret";
    private static final String CURRENT_SECRET = "ooooooooooooooooooooooooooooooooooooooooooo";
    private static final String NEW_SECRET = "Ab0_-cdefghijklmnopqrstuvwxyzABCDEFGHIJ0123";

    @Mock private AgentClientSecretService clientSecretService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AgentClientSecretController controller = new AgentClientSecretController(clientSecretService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new BaseGlobalExceptionHandler())
                .build();
        authenticateWith(List.of("AGENT"), MACHINE_ID);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void replace_newSecretWithTheCurrentOne_answersOkWithAnEmptyBody() throws Exception {
        // setup
        String body = bodyWith(NEW_SECRET);

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(content().string(""));

        // verifications
        verify(clientSecretService).replace(MACHINE_ID, CURRENT_SECRET, NEW_SECRET);
    }

    @Test
    void replace_withoutTheCurrentSecretHeader_passesNoCurrentSecret() throws Exception {
        // setup
        String body = bodyWith(NEW_SECRET);

        // execution
        mockMvc.perform(put(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // verifications
        verify(clientSecretService).replace(MACHINE_ID, null, NEW_SECRET);
    }

    @Test
    void replace_bodyNamingAnotherDevice_passesTheMachineOfTheToken() throws Exception {
        // setup
        String body = "{\"clientSecret\":\"" + NEW_SECRET
                + "\",\"machineId\":\"machine-2\",\"clientId\":\"agent_machine-2\"}";

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // verifications
        verify(clientSecretService).replace(MACHINE_ID, CURRENT_SECRET, NEW_SECRET);
    }

    @ParameterizedTest
    @ValueSource(ints = {32, 72})
    void replace_secretOfTheShortestOrLongestAllowedLength_accepted(int length) throws Exception {
        // setup
        String secret = "a".repeat(length);
        String body = bodyWith(secret);

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // verifications
        verify(clientSecretService).replace(MACHINE_ID, CURRENT_SECRET, secret);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa+",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa=",
            "aaaaaaaaaaaaaaaaaaaaa aaaaaaaaaaaaaaaaaaaaa",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaé"
    })
    void replace_secretOfAWrongLengthOrWithOtherCharacters_badRequest(String secret) throws Exception {
        // setup
        String body = bodyWith(secret);

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // verifications
        verifyNoInteractions(clientSecretService);
    }

    @Test
    void replace_bodyWithoutASecret_badRequest() throws Exception {
        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // verifications
        verifyNoInteractions(clientSecretService);
    }

    @Test
    void replace_currentSecretRefused_unauthorized() throws Exception {
        // setup
        String body = bodyWith(NEW_SECRET);
        doThrow(new InvalidClientSecretException(CLIENT_SECRET_INVALID, "Invalid client secret"))
                .when(clientSecretService).replace(MACHINE_ID, "wrong-secret", NEW_SECRET);

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, "wrong-secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid client secret"));

        // verifications
        verify(clientSecretService).replace(MACHINE_ID, "wrong-secret", NEW_SECRET);
    }

    @Test
    void replace_noToken_unauthorized() throws Exception {
        // setup
        String body = bodyWith(NEW_SECRET);
        SecurityContextHolder.clearContext();

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("A device access token is required"));

        // verifications
        verifyNoInteractions(clientSecretService);
    }

    @Test
    void replace_userToken_unauthorized() throws Exception {
        // setup
        String body = bodyWith(NEW_SECRET);
        authenticateWith(List.of("ADMIN"), MACHINE_ID);

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("A device access token is required"));

        // verifications
        verifyNoInteractions(clientSecretService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void replace_agentTokenWithoutMachineId_unauthorized(String machineId) throws Exception {
        // setup
        String body = bodyWith(NEW_SECRET);
        authenticateWith(List.of("AGENT"), machineId);

        // execution
        mockMvc.perform(put(PATH)
                        .header(CLIENT_SECRET_HEADER, CURRENT_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("A device access token is required"));

        // verifications
        verifyNoInteractions(clientSecretService);
    }

    private static void authenticateWith(List<String> roles, String machineId) {
        Jwt.Builder token = Jwt.withTokenValue("access-token")
                .header("alg", "RS256")
                .subject("agent_machine-1")
                .claim("roles", roles);
        if (machineId != null) {
            token.claim("machine_id", machineId);
        }
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token.build()));
    }

    private static String bodyWith(String secret) {
        return "{\"clientSecret\":\"" + secret + "\"}";
    }
}
