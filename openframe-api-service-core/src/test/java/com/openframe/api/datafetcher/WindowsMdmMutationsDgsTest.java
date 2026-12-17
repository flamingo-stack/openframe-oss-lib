package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.datafetcher.mdm.WindowsDiskEncryptionDataFetcher;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.service.mdm.DiskEncryptionOrganizations;
import com.openframe.api.service.mdm.WindowsDiskEncryptionDevices;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.graphql.relay.RelayAutoConfiguration;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = WindowsMdmMutationsDgsTest.WindowsMdmGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"dgs.graphql.schema-locations=classpath:test-schema/mdm-bridge.graphqls,classpath:schema/mdm.graphqls",
                "openframe.fe-feature-flag.windows-mdm-profiles=true"})
class WindowsMdmMutationsDgsTest {

    private static final String USER_ID = "user-1";

    @Autowired
    private DgsQueryExecutor queryExecutor;


    @MockitoBean
    private WindowsDiskEncryptionService windowsDiskEncryptionService;

    @MockitoBean
    private DiskEncryptionOrganizations diskEncryptionOrganizations;

    @MockitoBean
    private WindowsDiskEncryptionDevices windowsDiskEncryptionDevices;

    @MockitoBean
    private OrganizationRepository organizationRepository;

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void updateWindowsDiskEncryption_technician_passesTheOrganizationsAndReturnsThem() {
        // setup
        signIn("ADMIN");
        when(windowsDiskEncryptionService.updateWindowsDiskEncryption(List.of("org-1", "org-2"), USER_ID))
                .thenReturn(WindowsDiskEncryption.builder().organizationIds(List.of("org-1", "org-2")).build());

        // execution
        Map<String, Object> saved = queryExecutor.executeAndExtractJsonPath("""
                mutation { updateWindowsDiskEncryption(input: { organizationIds: ["org-1", "org-2"] }) {
                    organizationIds
                } }""", "data.updateWindowsDiskEncryption");

        // verifications
        assertThat(saved).containsEntry("organizationIds", List.of("org-1", "org-2"));
        verify(windowsDiskEncryptionService).updateWindowsDiskEncryption(List.of("org-1", "org-2"), USER_ID);
    }

    @Test
    @SuppressWarnings("unchecked")
    void windowsDiskEncryption_everyOrganizationWithWhetherItMustEncryptAndWhoSaved() {
        // setup
        signIn("ADMIN");
        Organization northwind = new Organization();
        northwind.setOrganizationId("org-1");
        when(windowsDiskEncryptionService.getWindowsDiskEncryption()).thenReturn(WindowsDiskEncryption.builder()
                .organizationIds(List.of("org-1")).updatedBy(USER_ID).updatedAt(Instant.parse("2026-12-08T09:30:00Z"))
                .build());
        when(diskEncryptionOrganizations.list(List.of("org-1"))).thenReturn(List.of(
                DiskEncryptionOrganization.builder().organizationId("org-1").required(true).build()));
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-1"))).thenReturn(List.of(northwind));

        // execution
        Map<String, Object> encryption = queryExecutor.executeAndExtractJsonPath("""
                { windowsDiskEncryption {
                    organizations { organizationId required devicesInMdm organization { organizationId } }
                    updatedBy updatedAt encrypted
                } }""", "data.windowsDiskEncryption");

        // verifications
        assertThat(encryption).containsEntry("updatedBy", USER_ID).containsEntry("updatedAt", "2026-12-08T09:30:00Z")
                .containsEntry("encrypted", null);
        List<Map<String, Object>> organizations = (List<Map<String, Object>>) encryption.get("organizations");
        assertThat(organizations).singleElement().satisfies(organization -> assertThat(organization)
                .containsEntry("organizationId", "org-1").containsEntry("required", true)
                .containsEntry("devicesInMdm", null)
                .containsEntry("organization", Map.of("organizationId", "org-1")));
    }

    private static void signIn(String role) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                .subject(USER_ID).claim("roles", List.of(role)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class, ValidationAutoConfiguration.class})
    @Import({WindowsDiskEncryptionDataFetcher.class, OrganizationDataLoader.class,
            DgsAuthPrincipalArgumentResolver.class, GraphQLExceptionHandler.class, InstantScalarConfig.class})
    static class WindowsMdmGraphQlApp {
    }
}
