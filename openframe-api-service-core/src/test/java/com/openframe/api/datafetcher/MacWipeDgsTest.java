package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.datafetcher.mdm.MacWipeDataFetcher;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.mdm.DeviceWipeService;
import com.openframe.data.document.device.Machine;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import graphql.ExecutionResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = MacWipeDgsTest.WipeGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,classpath:schema/mdm.graphqls",
                "openframe.fe-feature-flag.mac-mdm=true",
                "openframe.fe-feature-flag.windows-mdm-profiles=true"})
class MacWipeDgsTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String USER_ID = "user-1";

    private static final String CONFIRMATION = "Anna's MacBook";

    private static final String WIPE = """
            mutation($machineId: String!, $confirmation: String!) {
                wipeMacDevice(input: { machineId: $machineId, confirmation: $confirmation }) { machineId }
            }""";

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @MockitoBean
    private DeviceWipeService deviceWipeService;

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void wipeMacDevice_technician_wipesAndReturnsTheDevice() {
        // setup
        signIn("ADMIN");
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        when(deviceWipeService.wipeMacDevice(MACHINE_ID, CONFIRMATION, USER_ID)).thenReturn(machine);

        // execution
        String wiped = queryExecutor.executeAndExtractJsonPath(WIPE, "data.wipeMacDevice.machineId",
                Map.of("machineId", MACHINE_ID, "confirmation", CONFIRMATION));

        // verifications
        assertThat(wiped).isEqualTo(MACHINE_ID);
    }

    @ParameterizedTest
    @CsvSource({"' ', Anna", "machine-1, ' '"})
    void wipeMacDevice_blankMachineIdOrConfirmation_refusedBeforeTheService(String machineId, String confirmation) {
        // setup
        signIn("ADMIN");

        // execution
        ExecutionResult result = queryExecutor.execute(WIPE, Map.of("machineId", machineId, "confirmation", confirmation));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(deviceWipeService);
    }

    @Test
    void wipeMacDevice_agent_refusedBeforeTheService() {
        // setup
        signIn("AGENT");

        // execution
        ExecutionResult result = queryExecutor.execute(WIPE, Map.of("machineId", MACHINE_ID, "confirmation", CONFIRMATION));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(deviceWipeService);
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                .subject(USER_ID).claim("roles", List.of(role)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class, ValidationAutoConfiguration.class})
    @Import({MacWipeDataFetcher.class, DgsAuthPrincipalArgumentResolver.class, GraphQLExceptionHandler.class,
            InstantScalarConfig.class})
    static class WipeGraphQlApp {
    }
}
