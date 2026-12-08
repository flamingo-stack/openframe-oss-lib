package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.datafetcher.mdm.DeviceLockDataFetcher;
import com.openframe.api.datafetcher.mdm.RecoveryKeyDataFetcher;
import com.openframe.api.datafetcher.mdm.WindowsDiskEncryptionDataFetcher;
import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.device.DeviceLockService;
import com.openframe.api.service.device.RecoveryKeyService;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = WindowsMdmMutationsDgsTest.WindowsMdmGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,classpath:schema/mdm.graphqls")
class WindowsMdmMutationsDgsTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String USER_ID = "user-1";
    private static final String KEY = "123456-234567-345678-456789-567890-678901-789012-890123";

    private static final String LOCK = """
            mutation($machineId: String!, $message: String) {
                lockWindowsDevice(input: { machineId: $machineId, message: $message }) { machineId }
            }""";

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @MockitoBean
    private DeviceLockService deviceLockService;

    @MockitoBean
    private RecoveryKeyService recoveryKeyService;

    @MockitoBean
    private WindowsDiskEncryptionService windowsDiskEncryptionService;

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void lockWindowsDevice_technician_passesTheMessageWithItsLineBreakAndReturnsTheDevice() {
        // setup
        signIn("ADMIN");
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        String message = "Northwind Logistics\nCall +1 555 0142";
        when(deviceLockService.lockWindowsDevice(MACHINE_ID, message, USER_ID)).thenReturn(machine);

        // execution
        String locked = queryExecutor.executeAndExtractJsonPath(LOCK, "data.lockWindowsDevice.machineId",
                Map.of("machineId", MACHINE_ID, "message", message));

        // verifications
        assertThat(locked).isEqualTo(MACHINE_ID);
    }

    @Test
    void lockWindowsDevice_blankMachineId_refusedBeforeTheService() {
        // setup
        signIn("ADMIN");

        // execution
        ExecutionResult result = queryExecutor.execute(LOCK, Map.of("machineId", " "));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(deviceLockService);
    }

    @Test
    void lockWindowsDevice_agent_refusedBeforeTheService() {
        // setup
        signIn("AGENT");

        // execution
        ExecutionResult result = queryExecutor.execute(LOCK, Map.of("machineId", MACHINE_ID));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(deviceLockService);
    }

    @Test
    void revealRecoveryKey_technician_returnsTheKeyAndWhenItWasStored() {
        // setup
        signIn("ADMIN");
        Instant storedAt = Instant.parse("2026-10-14T10:20:00Z");
        when(recoveryKeyService.revealRecoveryKey(MACHINE_ID))
                .thenReturn(RecoveryKey.builder().machineId(MACHINE_ID).key(KEY).storedAt(storedAt).build());

        // execution
        Map<String, Object> key = queryExecutor.executeAndExtractJsonPath(
                "mutation($id: String!) { revealRecoveryKey(machineId: $id) { machineId key storedAt } }",
                "data.revealRecoveryKey", Map.of("id", MACHINE_ID));

        // verifications
        assertThat(key).containsEntry("machineId", MACHINE_ID).containsEntry("key", KEY).containsKey("storedAt");
    }

    @Test
    void revealRecoveryKey_agent_refusedBeforeTheService() {
        // setup
        signIn("AGENT");

        // execution
        ExecutionResult result = queryExecutor.execute(
                "mutation { revealRecoveryKey(machineId: \"machine-1\") { key } }");

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(recoveryKeyService);
    }

    @Test
    void updateWindowsDiskEncryption_technician_passesTheOrganizationsAndReturnsNullCounts() {
        // setup
        signIn("ADMIN");
        when(windowsDiskEncryptionService.updateWindowsDiskEncryption(List.of("org-1", "org-2"), USER_ID))
                .thenReturn(WindowsDiskEncryption.builder().organizationIds(List.of("org-1", "org-2"))
                        .organizations(List.of()).build());

        // execution
        Map<String, Object> saved = queryExecutor.executeAndExtractJsonPath("""
                mutation { updateWindowsDiskEncryption(input: { organizationIds: ["org-1", "org-2"] }) {
                    organizationIds encrypted organizations { organizationId }
                } }""", "data.updateWindowsDiskEncryption");

        // verifications
        assertThat(saved).containsEntry("organizationIds", List.of("org-1", "org-2"))
                .containsEntry("encrypted", null)
                .containsEntry("organizations", List.of());
        verify(windowsDiskEncryptionService).updateWindowsDiskEncryption(List.of("org-1", "org-2"), USER_ID);
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                .subject(USER_ID).claim("roles", List.of(role)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class, ValidationAutoConfiguration.class})
    @Import({DeviceLockDataFetcher.class, RecoveryKeyDataFetcher.class, WindowsDiskEncryptionDataFetcher.class,
            DgsAuthPrincipalArgumentResolver.class, GraphQLExceptionHandler.class, InstantScalarConfig.class})
    static class WindowsMdmGraphQlApp {
    }
}
