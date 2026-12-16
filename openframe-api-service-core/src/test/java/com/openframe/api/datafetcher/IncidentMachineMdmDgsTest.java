package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.config.SecurityConfig;
import com.openframe.api.datafetcher.mdm.MachineMdmDataFetcher;
import com.openframe.api.dataloader.MachineDataLoader;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.mdm.DeviceMdmService;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileInputMapper;
import com.openframe.api.service.mdm.WindowsMdmProfileReader;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.api.service.mdm.WindowsMdmProfileService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import com.openframe.security.authentication.ActorType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.servlet.GraphQlWebMvcAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.rmm.script.OsType.MAC_OS;
import static com.openframe.data.document.rmm.script.OsType.WINDOWS;
import static com.openframe.security.access.BuiltInRole.ADMIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;
import static org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256;
import static org.springframework.security.oauth2.jwt.JoseHeaderNames.ALG;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = IncidentMachineMdmDgsTest.TestGraphQLApplication.class,
        properties = {"dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,"
                + "classpath:test-schema/mdm-incident-bridge.graphqls,classpath:schema/mdm.graphqls",
                WindowsMdmProfilesFlag.PREFIX + "." + WindowsMdmProfilesFlag.KEY + "=true"})
@Execution(CONCURRENT)
class IncidentMachineMdmDgsTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String TENANT = "workspace-1";
    private static final String TECHNICIAN = "technician-1";
    private static final String PROFILE_ID = "profile-1";
    private static final String PROFILE_NAME = "Windows policy";
    private static final String PROFILE_DETAIL = "The device rejected the setting";
    private static final Instant REPORTED_AT = Instant.parse("2026-12-15T17:18:00Z");
    private static final String UNAUTHORIZED = ErrorCode.UNAUTHORIZED.getCode();
    private static final String TENANT_CLAIM = "tenant_id";
    private static final String ROLES_CLAIM = "roles";
    private static final String QUERY_PROPERTY = "query";
    private static final String GRAPHQL_PATH = "/graphql";
    private static final String PROFILES_PATH = "$.data.insight.machine.mdm.profiles";
    private static final String PROFILE_ID_PATH = "$.data.insight.machine.mdm.profiles[0].profileId";
    private static final String PROFILE_NAME_PATH = "$.data.insight.machine.mdm.profiles[0].name";
    private static final String PROFILE_DETAIL_PATH = "$.data.insight.machine.mdm.profiles[0].detail";
    private static final String PROFILE_UPDATED_AT_PATH = "$.data.insight.machine.mdm.profiles[0].updatedAt";
    private static final String ERROR_CODE_PATH = "$.errors[0].extensions.code";
    private static final String ERRORS_PATH = "$.errors";
    private static final String MDM_ERROR_FIELD_PATH = "$.errors[0].path[2]";
    private static final String PROFILE_ERROR_FIELD_PATH = "$.errors[0].path[3]";
    private static final String ERROR_MESSAGE_PATH = "$.errors[0].message";
    private static final String QUERY = """
            query {
                insight(id: "incident-1") {
                    machine {
                        machineId
                        mdm { profiles { profileId name detail updatedAt } }
                    }
                }
            }
            """;

    @Autowired
    private DgsQueryExecutor queryExecutor;
    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private FilterChainProxy springSecurityFilterChain;
    @Autowired
    private ObjectMapper objectMapper;
    @MockitoBean
    private MachineRepository machineRepository;
    @MockitoBean
    private DeviceMdmService deviceMdmService;
    @MockitoBean
    private WindowsMdmProfileReader profileReader;
    @MockitoBean
    private WindowsMdmProfileService profileService;
    @MockitoBean
    private WindowsMdmProfileInputMapper profileInputMapper;
    @MockitoBean
    private TenantIdProvider tenants;

    private Machine machine;
    private MockMvc mockMvc;

    @BeforeEach
    void setUpMachineLoader() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).addFilters(springSecurityFilterChain).build();
        machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setOsType(WINDOWS);
        when(machineRepository.findByMachineIdIn(Set.of(MACHINE_ID))).thenReturn(List.of(machine));
    }

    @AfterEach
    void clearPrincipal() {
        TestSecurityContextHolder.clearContext();
    }

    @Test
    void mdm_nestedMachine_readsProfilesOnlyForTheCurrentWorkspaceTechnician() throws Exception {
        // setup
        JwtAuthenticationToken technician = principal(TECHNICIAN, TENANT, ADMIN.getId());
        stubMdmDevice();
        JwtAuthenticationToken foreignTechnician = principal("technician-2", "workspace-2", ADMIN.getId());
        JwtAuthenticationToken agent = principal(MACHINE_ID, TENANT, ActorType.AGENT.name());
        when(tenants.getTenantId()).thenReturn(TENANT);
        DeviceProfile profile = new DeviceProfile(PROFILE_ID, MACHINE_ID, PROFILE_NAME, FAILED, PROFILE_DETAIL,
                REPORTED_AT);
        when(profileReader.deviceProfiles(machine)).thenReturn(List.of(profile));

        // execution
        ResultActions technicianResult = requestIncident(incidentPost().with(authentication(technician)));
        ResultActions anonymousResult = requestIncident(incidentPost());
        ResultActions foreignResult = requestIncident(incidentPost().with(authentication(foreignTechnician)));
        ResultActions agentResult = requestIncident(incidentPost().with(authentication(agent)));
        machine.setOsType(MAC_OS);
        ResultActions macIncidentResult = requestIncident(incidentPost().with(authentication(technician)));
        machine.setOsType(WINDOWS);
        SecurityContextHolder.getContext().setAuthentication(technician);
        String directProfileId = queryExecutor.executeAndExtractJsonPath(QUERY, PROFILE_ID_PATH);

        // verifications
        assertThat(directProfileId).isEqualTo(PROFILE_ID);
        technicianResult.andExpect(status().isOk())
                .andExpect(jsonPath(ERRORS_PATH).doesNotExist())
                .andExpect(jsonPath(PROFILE_ID_PATH).value(PROFILE_ID))
                .andExpect(jsonPath(PROFILE_NAME_PATH).value(PROFILE_NAME))
                .andExpect(jsonPath(PROFILE_DETAIL_PATH).value(PROFILE_DETAIL))
                .andExpect(jsonPath(PROFILE_UPDATED_AT_PATH).value(REPORTED_AT.toString()));
        anonymousResult.andExpect(status().isOk())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(UNAUTHORIZED))
                .andExpect(jsonPath(MDM_ERROR_FIELD_PATH).value("mdm"));
        foreignResult.andExpect(status().isOk())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(UNAUTHORIZED))
                .andExpect(jsonPath(PROFILE_ERROR_FIELD_PATH).value("profiles"));
        agentResult.andExpect(status().isOk())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(UNAUTHORIZED))
                .andExpect(jsonPath(ERROR_MESSAGE_PATH).value("This operation is available to users only, not agents"));
        macIncidentResult.andExpect(status().isOk())
                .andExpect(jsonPath(ERRORS_PATH).doesNotExist())
                .andExpect(jsonPath(PROFILES_PATH).isEmpty());
        verify(profileReader, times(2)).deviceProfiles(machine);
    }

    private MockHttpServletRequestBuilder incidentPost() {
        return post(GRAPHQL_PATH).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(QUERY_PROPERTY, QUERY)));
    }

    private ResultActions requestIncident(MockHttpServletRequestBuilder request) throws Exception {
        ResultActions reply = mockMvc.perform(request);
        return reply.andReturn().getRequest().isAsyncStarted()
                ? mockMvc.perform(asyncDispatch(reply.andReturn())) : reply;
    }

    private void stubMdmDevice() {
        when(deviceMdmService.isMdmPlatform(machine)).thenReturn(true);
        when(deviceMdmService.mdmOf(machine)).thenReturn(new DeviceMdmResponse());
    }

    private JwtAuthenticationToken principal(String user, String tenant, String role) {
        Jwt jwt = Jwt.withTokenValue("test-token").header(ALG, RS256.getName()).subject(user)
                .claim(TENANT_CLAIM, tenant).claim(ROLES_CLAIM, List.of(role)).build();
        return new JwtAuthenticationToken(jwt, List.of());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            GraphQlWebMvcAutoConfiguration.class, DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
            JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, RelayAutoConfiguration.class})
    @Import({IncidentBridge.class, MachineDataLoader.class, MachineMdmDataFetcher.class,
            DgsAuthPrincipalArgumentResolver.class, GraphQLExceptionHandler.class, InstantScalarConfig.class,
            WindowsMdmProfileDashboardService.class, WindowsMdmProfilesFlag.class, SecurityConfig.class})
    static class TestGraphQLApplication {
    }

    @DgsComponent
    static class IncidentBridge {

        private static final String MACHINE_DATA_LOADER = "machineDataLoader";

        @DgsData(parentType = "Query", field = "insight")
        public IncidentFixture insight() {
            return new IncidentFixture(MACHINE_ID);
        }

        @DgsData(parentType = "Insight", field = "machine")
        public CompletableFuture<Machine> machine(DgsDataFetchingEnvironment dfe) {
            IncidentFixture incident = dfe.getSource();
            return dfe.<String, Machine>getDataLoader(MACHINE_DATA_LOADER).load(incident.machineId());
        }

        private record IncidentFixture(String machineId) {
        }
    }
}
