package com.openframe.client.controller;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.openframe.client.exception.AgentRegistrationSecretValidationErrorException;
import com.openframe.client.exception.AgentRegistrationSecretValidationException;
import com.openframe.client.exception.DuplicateConnectionException;
import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.core.exception.ErrorCode;
import com.openframe.client.service.AgentUninstallService;
import com.openframe.client.service.agentregistration.AgentRegistrationService;
import com.openframe.client.util.TestAuthenticationManager;
import com.openframe.client.dto.agent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.ArgumentMatchers.argThat;

@ExtendWith(MockitoExtension.class)
class AgentControllerTest {

    private MockMvc mockMvc;

    @Mock
    private AgentRegistrationService agentRegistrationService;

    @Mock
    private AgentUninstallService agentUninstallService;

    private AgentRegistrationRequest registrationRequest;
    private AgentRegistrationResponse registrationResponse;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setup() {
        AgentController controller = new AgentController(agentRegistrationService, agentUninstallService);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .addFilter(new BasicAuthenticationFilter(new TestAuthenticationManager()))
                .setControllerAdvice(new BaseGlobalExceptionHandler())
                .build();

        objectMapper = new JsonMapper();
        setupTestData();
    }

    private void setupTestData() {
        registrationRequest = new AgentRegistrationRequest();
        registrationRequest.setHostname("test-host");
        registrationRequest.setOrganizationId("org-1");
        registrationRequest.setIp("192.168.1.1");
        registrationRequest.setMacAddress("00:11:22:33:44:55");
        registrationRequest.setOsUuid("test-os-uuid");
        registrationRequest.setOsType("WINDOWS");
        registrationRequest.setAgentVersion("1.0.0");
        registrationResponse = new AgentRegistrationResponse("test-machine-id", "client-id", "client-secret");
    }

    @Test
    void register_WithValidRequest_ReturnsOk() throws Exception {
        when(agentRegistrationService.register(any(), any())).thenReturn(registrationResponse);

        mockMvc.perform(post("/api/agents/register")
                        .header("X-Initial-Key", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.machineId").value("test-machine-id"))
                .andExpect(jsonPath("$.clientId").value("client-id"))
                .andExpect(jsonPath("$.clientSecret").value("client-secret"));
    }

    @Test
    void register_MissingHeader_ReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/agents/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Required header 'X-Initial-Key' is missing"));
    }

    @Test
    void register_WithoutInitialKey_ReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/agents/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Required header 'X-Initial-Key' is missing"));
    }

    @Test
    void register_WithInvalidInitialKey_ReturnsUnauthorized() throws Exception {
        when(agentRegistrationService.register(any(String.class), any(AgentRegistrationRequest.class)))
                .thenThrow(new AgentRegistrationSecretValidationErrorException("Invalid initial key"));

        mockMvc.perform(post("/api/agents/register")
                        .header("X-Initial-Key", "invalid-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INITIAL_KEY_INVALID"))
                .andExpect(jsonPath("$.message").value("Invalid initial key"));
    }

    @Test
    void register_WithDuplicateMachineId_ReturnsConflict() throws Exception {
        when(agentRegistrationService.register(eq("test-key"), any(AgentRegistrationRequest.class)))
                .thenThrow(new DuplicateConnectionException("Machine already registered"));

        mockMvc.perform(post("/api/agents/register")
                        .header("X-Initial-Key", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("Machine already registered"));
    }

    @Test
    void register_WithValidRequest_ReturnsCredentials() throws Exception {
        when(agentRegistrationService.register(eq("test-key"), any(AgentRegistrationRequest.class)))
                .thenReturn(registrationResponse);

        mockMvc.perform(post("/api/agents/register")
                        .header("X-Initial-Key", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId").value("client-id"))
                .andExpect(jsonPath("$.clientSecret").value("client-secret"));
    }

    @Test
    void register_WithValidRequest_StoresAgentInfo() throws Exception {
        when(agentRegistrationService.register(eq("test-key"), any(AgentRegistrationRequest.class)))
                .thenReturn(registrationResponse);

        mockMvc.perform(post("/api/agents/register")
                        .header("X-Initial-Key", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isOk());

        verify(agentRegistrationService).register(
                eq("test-key"),
                argThat(request ->
                                request.getHostname().equals("test-host") &&
                                request.getIp().equals("192.168.1.1") &&
                                request.getMacAddress().equals("00:11:22:33:44:55") &&
                                request.getOsUuid().equals("test-os-uuid") &&
                                request.getAgentVersion().equals("1.0.0")
                )
        );
    }

    @Test
    void register_MissingMandatoryHostname_ReturnsValidationError() throws Exception {
        AgentRegistrationRequest invalid = new AgentRegistrationRequest();
        invalid.setOsType("WINDOWS");
        invalid.setAgentVersion("1.0.0");
        // hostname omitted -> @NotBlank must reject

        mockMvc.perform(post("/api/agents/register")
                        .header("X-Initial-Key", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void checkInitialKey_WithRefusedKey_ReturnsItsCode() throws Exception {
        doThrow(new AgentRegistrationSecretValidationException(ErrorCode.INITIAL_KEY_INVALID, "Invalid initial key"))
                .when(agentRegistrationService).checkInitialKey(eq("wrong-key"), any());

        mockMvc.perform(post("/api/agents/register/check")
                        .header("X-Initial-Key", "wrong-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INITIAL_KEY_INVALID"));
        mockMvc.perform(post("/api/agents/register/check")
                        .header("X-Initial-Key", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isNoContent());
    }

    @Test
    void reinstall_WithValidHeaders_ReturnsOk() throws Exception {
        when(agentRegistrationService.reinstall(eq("test-key"), eq("m-1"), eq("secret-1"), any()))
                .thenReturn(registrationResponse);

        mockMvc.perform(post("/api/agents/reinstall")
                        .header("X-Initial-Key", "test-key")
                        .header("X-Machine-Id", "m-1")
                        .header("X-Client-Secret", "secret-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.machineId").value("test-machine-id"))
                .andExpect(jsonPath("$.clientId").value("client-id"))
                .andExpect(jsonPath("$.clientSecret").value("client-secret"));

        verify(agentRegistrationService).reinstall(
                eq("test-key"),
                eq("m-1"),
                eq("secret-1"),
                argThat(request -> request.getHostname().equals("test-host")
                        && request.getAgentVersion().equals("1.0.0"))
        );
    }

    @Test
    void reinstall_MissingInitialKey_ReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/agents/reinstall")
                        .header("X-Machine-Id", "m-1")
                        .header("X-Client-Secret", "secret-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Required header 'X-Initial-Key' is missing"));
    }

    @Test
    void reinstall_MissingMachineId_ReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/agents/reinstall")
                        .header("X-Initial-Key", "test-key")
                        .header("X-Client-Secret", "secret-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Required header 'X-Machine-Id' is missing"));
    }

    @Test
    void reinstall_MissingClientSecret_ReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/agents/reinstall")
                        .header("X-Initial-Key", "test-key")
                        .header("X-Machine-Id", "m-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Required header 'X-Client-Secret' is missing"));
    }

    @Test
    void reinstall_WithInvalidClientSecret_ReturnsUnauthorized() throws Exception {
        when(agentRegistrationService.reinstall(eq("test-key"), eq("m-1"), eq("bad-secret"), any()))
                .thenThrow(new InvalidClientSecretException(ErrorCode.CLIENT_SECRET_INVALID, "Invalid client secret"));

        mockMvc.perform(post("/api/agents/reinstall")
                        .header("X-Initial-Key", "test-key")
                        .header("X-Machine-Id", "m-1")
                        .header("X-Client-Secret", "bad-secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registrationRequest)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("CLIENT_SECRET_INVALID"))
                .andExpect(jsonPath("$.message").value("Invalid client secret"));
    }
}