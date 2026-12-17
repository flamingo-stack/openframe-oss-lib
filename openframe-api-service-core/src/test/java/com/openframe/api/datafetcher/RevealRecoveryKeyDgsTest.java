package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.datafetcher.mdm.RecoveryKeyDataFetcher;
import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.mdm.RecoveryKeyService;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = RevealRecoveryKeyDgsTest.RecoveryKeyGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,classpath:schema/mdm.graphqls",
                "openframe.fe-feature-flag.windows-mdm-profiles=true"})
class RevealRecoveryKeyDgsTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String KEY = "123456-234567-345678-456789-567890-678901-789012-890123";
    private static final String KEY_ID = "{3F2A9C1D-7B44-4E1A-9D0C-2B8E61F05A77}";

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @MockitoBean
    private RecoveryKeyService recoveryKeyService;

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void revealRecoveryKey_technician_returnsTheKeyItsKeyIdDriveAndWhenItWasStored() {
        // setup
        signIn("ADMIN");
        Instant storedAt = Instant.parse("2026-10-14T10:20:00Z");
        when(recoveryKeyService.revealRecoveryKey(MACHINE_ID, "user-1"))
                .thenReturn(RecoveryKey.builder().machineId(MACHINE_ID).key(KEY).keyProtectorId(KEY_ID).drive("C:")
                        .storedAt(storedAt).build());

        // execution
        Map<String, Object> key = queryExecutor.executeAndExtractJsonPath(
                "mutation($id: String!) { revealRecoveryKey(machineId: $id) { machineId key keyProtectorId drive storedAt } }",
                "data.revealRecoveryKey", Map.of("id", MACHINE_ID));

        // verifications
        assertThat(key).containsEntry("machineId", MACHINE_ID).containsEntry("key", KEY)
                .containsEntry("keyProtectorId", KEY_ID).containsEntry("drive", "C:").containsKey("storedAt");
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

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                .subject("user-1").claim("roles", List.of(role)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class, ValidationAutoConfiguration.class})
    @Import({RecoveryKeyDataFetcher.class, DgsAuthPrincipalArgumentResolver.class, GraphQLExceptionHandler.class,
            InstantScalarConfig.class})
    static class RecoveryKeyGraphQlApp {
    }
}
