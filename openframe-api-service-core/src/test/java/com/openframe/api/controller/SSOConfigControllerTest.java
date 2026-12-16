package com.openframe.api.controller;

import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.dto.SSODomainVerifyRequest;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.SSOConfigService;
import com.openframe.api.service.SSODomainVerificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.function.BooleanSupplier;

import static com.openframe.data.document.sso.SSOConfig.OPENFRAME_PROVIDER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SSOConfigControllerTest {

    @Mock private SSOConfigService ssoConfigService;
    @Mock private SSODomainVerificationService domainVerificationService;
    @Mock private ApiServiceAudit apiServiceAudit;
    @Captor private ArgumentCaptor<BooleanSupplier> isNewCaptor;
    @InjectMocks private SSOConfigController controller;

    @Test
    void verifyDomain_recordedAsADomainVerificationOfThatProvider() {
        controller.verifyDomain("google", new SSODomainVerifyRequest("acme.com"));

        verify(apiServiceAudit).verifySsoDomain(eq("google"), eq("acme.com"), any());
    }

    @Test
    void toggleEnabled_passwordSignInByItsShortName_recordedAsAPasswordSignInToggle() {
        controller.toggleEnabled("openframe", false);

        verify(apiServiceAudit).toggleSsoConfig(eq("openframe"), eq(true), eq(false), any());
    }

    @Test
    void toggleEnabled_ssoProvider_recordedAsAnSsoToggleOfThatProvider() {
        controller.toggleEnabled("google", true);

        verify(apiServiceAudit).toggleSsoConfig(eq("google"), eq(false), eq(true), any());
    }

    @Test
    void deleteConfig_passwordSignIn_recordedAsTurningPasswordSignInBackOn() {
        controller.deleteConfig(OPENFRAME_PROVIDER);

        verify(apiServiceAudit).deleteSsoConfig(eq(OPENFRAME_PROVIDER), eq(true), any());
    }

    @Test
    void deleteConfig_ssoProvider_recordedAsAnSsoDeleteNamedAfterThatProvider() {
        controller.deleteConfig("microsoft");

        verify(apiServiceAudit).deleteSsoConfig(eq("microsoft"), eq(false), any());
    }

    @Test
    void saveConfig_newProvider_storesTheSettingsItWasSavedWith() {
        when(ssoConfigService.isNewConfig("microsoft")).thenReturn(true);

        controller.saveConfig("microsoft", request(null, " Example.com "));

        verify(apiServiceAudit).setSsoConfig(eq("microsoft"), eq(request(null, " Example.com ")),
                isNewCaptor.capture(), any());
        assertThat(isNewCaptor.getValue().getAsBoolean()).isTrue();
    }

    @Test
    void updateConfig_existingProvider_storesNoSettings() {
        when(ssoConfigService.isNewConfig("microsoft")).thenReturn(false);

        controller.updateConfig("microsoft", request(null, " Example.com "));

        verify(apiServiceAudit).setSsoConfig(eq("microsoft"), any(), isNewCaptor.capture(), any());
        assertThat(isNewCaptor.getValue().getAsBoolean()).isFalse();
    }

    @Test
    void saveConfig_refused_keepsTheAskedSettingsWithoutEnabled() {
        controller.saveConfig("microsoft", request(true, "gmail.com"));

        verify(apiServiceAudit).setSsoConfig(eq("microsoft"), eq(request(true, "gmail.com")), any(), any());
    }

    private static SSOConfigRequest request(Boolean autoProvisionUsers, String domain) {
        return SSOConfigRequest.builder()
                .clientId("client-1")
                .clientSecret("secret-1")
                .msTenantId("tenant-1")
                .autoProvisionUsers(autoProvisionUsers)
                .allowedDomains(List.of(domain))
                .build();
    }
}
