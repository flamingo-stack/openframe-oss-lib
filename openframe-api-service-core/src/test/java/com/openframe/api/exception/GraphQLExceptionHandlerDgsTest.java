package com.openframe.api.exception;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.core.exception.BadRequestException;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest(
        classes = GraphQLExceptionHandlerDgsTest.RoleCheckedGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "dgs.graphql.schema-locations=classpath:test-schema/role-checked.graphqls")
class GraphQLExceptionHandlerDgsTest {

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void handleException_callerWithoutTheRole_answersForbidden() {
        signIn("AGENT");

        ExecutionResult result = queryExecutor.execute("{ adminOnly }");

        assertThat(result.getErrors())
                .extracting(GraphQLError::getMessage, error -> error.getExtensions().get("code"),
                        error -> error.getExtensions().get("httpStatus"))
                .containsExactly(tuple("Access denied", "FORBIDDEN", 403));
    }

    @Test
    void handleException_permissionRefused_namesThePermission() {
        signIn("DEVICES_VIEW");

        ExecutionResult result = queryExecutor.execute("{ devicesManage }");

        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getMessage()).isEqualTo("Access denied");
            assertThat(error.getExtensions()).containsKeys("code", "httpStatus", "timestamp", "permission")
                    .containsEntry("code", "FORBIDDEN").containsEntry("httpStatus", 403)
                    .containsEntry("permission", Permissions.DEVICES_MANAGE);
        });
    }

    @Test
    void handleException_ruleWithoutOnePermission_namesNone() {
        signIn("AGENT");

        ExecutionResult result = queryExecutor.execute("{ adminOnly }");

        assertThat(result.getErrors()).singleElement()
                .satisfies(error -> assertThat(error.getExtensions()).doesNotContainKey("permission"));
    }

    @Test
    void handleException_anonymousCaller_answersUnauthorized() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("key", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        ExecutionResult result = queryExecutor.execute("{ adminOnly }");

        assertThat(result.getErrors())
                .extracting(GraphQLError::getMessage, error -> error.getExtensions().get("code"),
                        error -> error.getExtensions().get("httpStatus"))
                .containsExactly(tuple("Access denied", "UNAUTHORIZED", 401));
    }

    @Test
    void handleException_callerWithTheRole_isAnswered() {
        signIn("ADMIN");

        ExecutionResult result = queryExecutor.execute("{ adminOnly }");

        assertThat(result.getErrors()).isEmpty();
        assertThat(result.<Map<String, Object>>getData()).containsEntry("adminOnly", "granted");
    }

    @Test
    void handleException_onANonNullField_answersOneErrorAtItsPath() {
        signIn("ADMIN");

        ExecutionResult result = queryExecutor.execute("{ required }");

        assertThat(result.getErrors())
                .singleElement()
                .returns("countdownSeconds must be positive", GraphQLError::getMessage)
                .returns(List.of("required"), GraphQLError::getPath);
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("caller-1")
                .claim("roles", List.of(role))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(role)));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class})
    @EnableMethodSecurity
    @Import({GraphQLExceptionHandler.class, AdminOnlyDataFetcher.class})
    static class RoleCheckedGraphQlApp {
    }

    @DgsComponent
    static class AdminOnlyDataFetcher {

        @DgsQuery
        @PreAuthorize("hasAuthority('ADMIN')")
        String adminOnly() {
            return "granted";
        }

        @DgsQuery
        @RequiresPermission(Permissions.DEVICES_MANAGE)
        String devicesManage() {
            return "managed";
        }

        @DgsQuery
        String required() {
            throw new BadRequestException("countdownSeconds must be positive");
        }
    }
}
