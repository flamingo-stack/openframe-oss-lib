package com.openframe.api.controller;

import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.dto.SSOConfigResponse;
import com.openframe.api.dto.SSODomainVerifyRequest;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.SSOConfigService;
import com.openframe.api.service.SSODomainVerificationService;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** SSO configuration is the same for every customer, so only a caller with every customer may change it. */
@ExtendWith(MockitoExtension.class)
class SSOConfigControllerCustomerLimitTest {

    private static final String PROVIDER = "google";

    @Mock private SSOConfigService ssoConfigService;
    @Mock private SSODomainVerificationService domainVerificationService;
    @Mock private ApiServiceAudit apiServiceAudit;

    private SSOConfigController controller;

    @BeforeEach
    void setUp() {
        controller = new SSOConfigController(ssoConfigService, domainVerificationService, apiServiceAudit);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Given a person limited to some customers, when they change SSO in any way, then each change is refused before it runs")
    void limitedCaller_everyChangeRefused() {
        signInScopedTo("org-a");

        assertThatThrownBy(() -> controller.saveConfig(PROVIDER, request())).isExactlyInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.updateConfig(PROVIDER, request())).isExactlyInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.verifyDomain(PROVIDER, null)).isExactlyInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.toggleEnabled(PROVIDER, false)).isExactlyInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.deleteConfig(PROVIDER)).isExactlyInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(ssoConfigService, domainVerificationService, apiServiceAudit);
    }

    @Test
    @DisplayName("Given a person limited to some customers, when they read SSO, then the reads answer as before")
    void limitedCaller_readsUnchanged() {
        signInScopedTo("org-a");

        assertThatCode(() -> controller.getEnabledProviders()).doesNotThrowAnyException();
        assertThatCode(() -> controller.getAvailableProviders()).doesNotThrowAnyException();
        assertThatCode(() -> controller.getConfig(PROVIDER)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Given an Admin with every customer, when they change SSO, then each change goes through")
    void everyCustomerCaller_changesGoThrough() {
        signIn(Access.staff(BuiltInRole.ADMIN));
        stubSave();

        controller.saveConfig(PROVIDER, request());
        controller.toggleEnabled(PROVIDER, true);
        controller.deleteConfig(PROVIDER);

        verify(ssoConfigService).upsertConfig(anyString(), any());
        verify(apiServiceAudit).toggleSsoConfig(anyString(), anyBoolean(), anyBoolean(), any());
        verify(apiServiceAudit).deleteSsoConfig(anyString(), anyBoolean(), any());
    }

    @Test
    @DisplayName("Given access mode off (no resolved access on the authentication), when SSO is changed, then it goes through as today")
    void modeOff_changesGoThrough() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user-1", null, "ROLE_ADMIN"));
        stubSave();

        controller.updateConfig(PROVIDER, request());
        controller.verifyDomain(PROVIDER, new SSODomainVerifyRequest());

        verify(ssoConfigService).upsertConfig(anyString(), any());
        verify(domainVerificationService).verify(anyString(), any());
    }

    private void stubSave() {
        when(ssoConfigService.upsertConfig(anyString(), any()))
                .thenReturn(new SSOConfigService.SavedConfig(SSOConfigResponse.builder().provider(PROVIDER).build(), true));
    }

    private static SSOConfigRequest request() {
        return SSOConfigRequest.builder().clientId("id").clientSecret("secret").build();
    }

    private static void signIn(Access access) {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    private static void signInScopedTo(String... organizationIds) {
        signIn(new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds))));
    }
}
