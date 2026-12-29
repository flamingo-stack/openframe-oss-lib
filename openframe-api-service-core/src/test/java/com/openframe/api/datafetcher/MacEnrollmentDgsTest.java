package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.datafetcher.mdm.MacEnrollmentDataFetcher;
import com.openframe.api.dto.mdm.MacEnrollmentLink;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.mdm.MacEnrollmentLinkService;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = MacEnrollmentDgsTest.EnrollmentGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,classpath:schema/mdm.graphqls",
                "openframe.fe-feature-flag.mac-mdm=true",
                "openframe.fe-feature-flag.windows-mdm-profiles=true"})
class MacEnrollmentDgsTest {

    private static final String USER_ID = "user-1";
    private static final String URL = "https://acme.example.com/mdm/enroll?enroll_secret=s3cret";
    private static final String REVEAL = "mutation { revealMacEnrollmentLink { url } }";

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @MockitoBean
    private MacEnrollmentLinkService macEnrollmentLinkService;

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void revealMacEnrollmentLink_technician_returnsTheLink() {
        // setup
        signIn("ADMIN");
        when(macEnrollmentLinkService.revealMacEnrollmentLink(USER_ID))
                .thenReturn(MacEnrollmentLink.builder().url(URL).build());

        // execution
        String url = queryExecutor.executeAndExtractJsonPath(REVEAL, "data.revealMacEnrollmentLink.url");

        // verifications
        assertThat(url).isEqualTo(URL);
    }

    @Test
    void revealMacEnrollmentLink_agent_refusedBeforeTheService() {
        // setup
        signIn("AGENT");

        // execution
        ExecutionResult result = queryExecutor.execute(REVEAL);

        // verifications
        assertThat(result.getErrors()).isNotEmpty();
        verifyNoInteractions(macEnrollmentLinkService);
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                .subject(USER_ID).claim("roles", List.of(role)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class, ValidationAutoConfiguration.class})
    @Import({MacEnrollmentDataFetcher.class, DgsAuthPrincipalArgumentResolver.class, GraphQLExceptionHandler.class,
            InstantScalarConfig.class})
    static class EnrollmentGraphQlApp {
    }
}
