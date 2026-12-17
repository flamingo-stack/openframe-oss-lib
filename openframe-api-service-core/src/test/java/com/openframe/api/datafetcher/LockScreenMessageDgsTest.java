package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.datafetcher.mdm.LockScreenMessageDataFetcher;
import com.openframe.api.dataloader.UserDataLoader;
import com.openframe.api.dto.mdm.OrganizationLockScreenMessage;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.mdm.LockScreenMessageService;
import com.openframe.api.service.user.UserService;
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = LockScreenMessageDgsTest.LockScreenMessageGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,classpath:schema/mdm.graphqls",
                "openframe.fe-feature-flag.windows-mdm-profiles=true"})
class LockScreenMessageDgsTest {

    private static final String ORGANIZATION_ID = "org-northwind";
    private static final String USER_ID = "user-1";
    private static final String MESSAGE = "Call IT\non +1 555 0142";

    private static final String READ = """
            query($organizationId: String!) {
                organizationLockScreenMessage(organizationId: $organizationId) {
                    organizationId message effectiveMessage updatedBy updatedByUser { id }
                }
            }""";

    private static final String SET = """
            mutation($organizationId: String!, $message: String) {
                setOrganizationLockScreenMessage(organizationId: $organizationId, message: $message) {
                    effectiveMessage
                }
            }""";

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @MockitoBean
    private LockScreenMessageService lockScreenMessageService;

    @MockitoBean
    private UserService userService;

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void organizationLockScreenMessage_givesTheMessageAndWhoSetIt() {
        // setup
        signIn("ADMIN");
        OrganizationLockScreenMessage saved = OrganizationLockScreenMessage.builder()
                .organizationId(ORGANIZATION_ID).message(MESSAGE).effectiveMessage(MESSAGE).updatedBy(USER_ID).build();
        when(lockScreenMessageService.getLockScreenMessage(ORGANIZATION_ID)).thenReturn(saved);
        when(userService.getUsersByIds(Set.of(USER_ID))).thenReturn(List.of(UserResponse.builder().id(USER_ID).build()));

        // execution
        Map<String, Object> result = queryExecutor.executeAndExtractJsonPath(READ,
                "data.organizationLockScreenMessage", Map.of("organizationId", ORGANIZATION_ID));

        // verifications
        assertThat(result).containsEntry("organizationId", ORGANIZATION_ID)
                .containsEntry("message", MESSAGE)
                .containsEntry("effectiveMessage", MESSAGE)
                .containsEntry("updatedBy", USER_ID)
                .containsEntry("updatedByUser", Map.of("id", USER_ID));
    }

    @Test
    void setOrganizationLockScreenMessage_nullMessage_goesToTheServiceAsNull() {
        // setup
        signIn("ADMIN");
        OrganizationLockScreenMessage reset = OrganizationLockScreenMessage.builder().effectiveMessage("default").build();
        when(lockScreenMessageService.setLockScreenMessage(ORGANIZATION_ID, null, USER_ID)).thenReturn(reset);
        Map<String, Object> variables = new HashMap<>();
        variables.put("organizationId", ORGANIZATION_ID);
        variables.put("message", null);

        // execution
        String effective = queryExecutor.executeAndExtractJsonPath(SET,
                "data.setOrganizationLockScreenMessage.effectiveMessage", variables);

        // verifications
        assertThat(effective).isEqualTo("default");
    }

    @Test
    void setOrganizationLockScreenMessage_agent_refusedBeforeTheService() {
        // setup
        signIn("AGENT");

        // execution
        ExecutionResult result = queryExecutor.execute(SET,
                Map.of("organizationId", ORGANIZATION_ID, "message", MESSAGE));

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(lockScreenMessageService);
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                .subject(USER_ID).claim("roles", List.of(role)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class, ValidationAutoConfiguration.class})
    @Import({LockScreenMessageDataFetcher.class, UserDataLoader.class, DgsAuthPrincipalArgumentResolver.class,
            GraphQLExceptionHandler.class, InstantScalarConfig.class})
    static class LockScreenMessageGraphQlApp {
    }
}
