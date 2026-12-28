package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.datafetcher.mdm.MacLockDataFetcher;
import com.openframe.api.dto.mdm.UnlockPin;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.mdm.DeviceLockService;
import com.openframe.api.service.mdm.UnlockPinService;
import com.openframe.data.document.device.Machine;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import graphql.ExecutionResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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
        classes = MacLockDgsTest.LockGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,classpath:schema/mdm.graphqls",
                "openframe.fe-feature-flag.mac-mdm=true",
                "openframe.fe-feature-flag.windows-mdm-profiles=true"})
class MacLockDgsTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String USER_ID = "user-1";

    private static final String LOCK = """
            mutation($machineId: String!) {
                lockMacDevice(input: { machineId: $machineId }) { machineId }
            }""";

    private static final String REVEAL = """
            mutation($machineId: String!) {
                revealUnlockPin(machineId: $machineId) { machineId pin }
            }""";

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @MockitoBean
    private DeviceLockService deviceLockService;
    @MockitoBean
    private UnlockPinService unlockPinService;

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void lockMacDevice_technician_locksAndReturnsTheDevice() {
        // setup
        signIn("ADMIN");
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        when(deviceLockService.lockMacDevice(MACHINE_ID, USER_ID)).thenReturn(machine);

        // execution
        String locked = queryExecutor.executeAndExtractJsonPath(LOCK, "data.lockMacDevice.machineId",
                Map.of("machineId", MACHINE_ID));

        // verifications
        assertThat(locked).isEqualTo(MACHINE_ID);
    }

    @Test
    void lockMacDevice_blankMachineId_refusedBeforeTheService() {
        // setup
        signIn("ADMIN");

        // execution
        ExecutionResult result = queryExecutor.execute(LOCK, Map.of("machineId", " "));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(deviceLockService);
    }

    @Test
    void lockMacDevice_agent_refusedBeforeTheService() {
        // setup
        signIn("AGENT");

        // execution
        ExecutionResult result = queryExecutor.execute(LOCK, Map.of("machineId", MACHINE_ID));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(deviceLockService);
    }

    @Test
    void revealUnlockPin_technician_returnsThePin() {
        // setup
        signIn("ADMIN");
        when(unlockPinService.revealUnlockPin(MACHINE_ID, USER_ID))
                .thenReturn(UnlockPin.builder().machineId(MACHINE_ID).pin("012345").build());

        // execution
        Map<String, Object> unlockPin = queryExecutor.executeAndExtractJsonPath(REVEAL, "data.revealUnlockPin",
                Map.of("machineId", MACHINE_ID));

        // verifications
        assertThat(unlockPin).containsEntry("machineId", MACHINE_ID).containsEntry("pin", "012345");
    }

    @Test
    void revealUnlockPin_agent_refusedBeforeTheService() {
        // setup
        signIn("AGENT");

        // execution
        ExecutionResult result = queryExecutor.execute(REVEAL, Map.of("machineId", MACHINE_ID));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(unlockPinService);
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                .subject(USER_ID).claim("roles", List.of(role)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class, ValidationAutoConfiguration.class})
    @Import({MacLockDataFetcher.class, DgsAuthPrincipalArgumentResolver.class, GraphQLExceptionHandler.class,
            InstantScalarConfig.class})
    static class LockGraphQlApp {
    }
}
