package com.openframe.authz.service.sso;

import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.config.oidc.GoogleSSOProperties;
import com.openframe.authz.config.oidc.MicrosoftSSOProperties;
import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.AuthErrorCode;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.core.sso.SsoDomainVerificationProperties;
import com.openframe.data.document.sso.SsoDomainVerification;
import com.openframe.data.document.tenant.SSOPerTenantConfig;
import com.openframe.data.repository.tenant.SSOPerTenantConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.openframe.core.crypto.service.SecretPurpose.SSO_CLIENT_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SSOConfigServiceTest {

    private final SSOPerTenantConfigRepository repository = mock(SSOPerTenantConfigRepository.class);
    private final EncryptionService encryption = tinkEncryption();
    private final SsoDomainVerificationProperties domainVerification = new SsoDomainVerificationProperties();
    private SSOConfigService service;

    @BeforeEach
    void setUp() {
        GoogleSSOProperties google = new GoogleSSOProperties();
        google.setDefaultClientId("generic-google");
        google.setDefaultClientSecret("generic-secret");
        MicrosoftSSOProperties microsoft = new MicrosoftSSOProperties();
        service = new SSOConfigService(repository, encryption, List.of(google, microsoft), domainVerification);
        when(repository.findFirstByTenantIdAndProviderAndEnabledTrue(anyString(), anyString())).thenReturn(Optional.empty());
    }

    private static EncryptionService tinkEncryption() {
        return EncryptionService.withKms(new FakeKmsClient(), "fake-kms://tenant-{tenantId}", true, null, null);
    }

    private static SSOPerTenantConfig tenantConfig(String provider, String clientId) {
        SSOPerTenantConfig cfg = new SSOPerTenantConfig();
        cfg.setTenantId("acme");
        cfg.setProvider(provider);
        cfg.setClientId(clientId);
        cfg.setEnabled(true);
        return cfg;
    }

    @Test
    void shouldPreferTenantAppOverGenericDefault() {
        SSOPerTenantConfig own = tenantConfig("google", "acme-google");
        when(repository.findFirstByTenantIdAndProviderAndEnabledTrue("acme", "google")).thenReturn(Optional.of(own));

        assertThat(service.getEffectiveSSOConfig("acme", "google")).containsSame(own);
    }

    @Test
    void shouldServeTheConfiguredDefaultWithoutEncryptingIt() {
        SSOConfig generic = service.getEffectiveSSOConfig("acme", "google").orElseThrow();

        assertThat(generic.getClientId()).isEqualTo("generic-google");
        assertThat(generic.getTenantId()).isNull();
        assertThat(generic.getClientSecret()).isEqualTo("generic-secret");
        assertThat(service.getDecryptedClientSecret(generic)).isEqualTo("generic-secret");
    }

    @Test
    void shouldDecryptTenantSecretWithTheTenantsContext() {
        SSOPerTenantConfig own = tenantConfig("google", "acme-google");
        own.setClientSecret(encryption.encrypt("acme-secret", EncryptionContext.forTenant("acme", SSO_CLIENT_SECRET)));

        assertThat(service.getDecryptedClientSecret(own)).isEqualTo("acme-secret");
    }

    @Test
    void shouldRejectTenantSecretEncryptedForAnotherTenant() {
        SSOPerTenantConfig own = tenantConfig("google", "acme-google");
        own.setClientSecret(encryption.encrypt("globex-secret", EncryptionContext.forTenant("globex", SSO_CLIENT_SECRET)));

        assertThatThrownBy(() -> service.getDecryptedClientSecret(own)).isInstanceOf(EncryptionException.class);
    }

    @Test
    void shouldRefuseAStoredSecretWithoutTenant() {
        SSOPerTenantConfig orphan = tenantConfig("google", "orphan-google");
        orphan.setTenantId(null);
        orphan.setClientSecret("tk2:anything");

        assertThatThrownBy(() -> service.getDecryptedClientSecret(orphan)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldHaveNoConfigForUnconfiguredDefault() {
        assertThat(service.getEffectiveSSOConfig("acme", "microsoft")).isEmpty();
        assertThat(service.getDefaultProviders()).containsExactly("google");
    }

    @Test
    void shouldMergeTenantAndDefaultProvidersWithoutBuiltInLogin() {
        when(repository.findByTenantIdAndEnabledTrue("acme")).thenReturn(List.of(
                tenantConfig("Microsoft", "m"), tenantConfig(SSOConfig.OPENFRAME_PROVIDER, null)));

        assertThat(service.getEffectiveProvidersForTenant("acme")).containsExactly("microsoft", "google");
    }

    @Test
    void shouldTreatMissingBuiltInLoginToggleAsEnabled() {
        SSOPerTenantConfig disabled = tenantConfig(SSOConfig.OPENFRAME_PROVIDER, null);
        disabled.setEnabled(false);
        when(repository.findFirstByTenantIdAndProvider("acme", SSOConfig.OPENFRAME_PROVIDER)).thenReturn(Optional.empty());
        when(repository.findFirstByTenantIdAndProvider("locked", SSOConfig.OPENFRAME_PROVIDER)).thenReturn(Optional.of(disabled));

        assertThat(service.isOpenframeLoginEnabled("acme")).isTrue();
        assertThat(service.isOpenframeLoginEnabled("locked")).isFalse();
    }

    @Test
    void shouldRefuseOnlyWhenBuiltInLoginIsTurnedOff() {
        SSOPerTenantConfig off = tenantConfig(SSOConfig.OPENFRAME_PROVIDER, null);
        off.setEnabled(false);
        SSOPerTenantConfig on = tenantConfig(SSOConfig.OPENFRAME_PROVIDER, null);
        on.setEnabled(true);
        when(repository.findFirstByTenantIdAndProvider("never-set", SSOConfig.OPENFRAME_PROVIDER)).thenReturn(Optional.empty());
        when(repository.findFirstByTenantIdAndProvider("on", SSOConfig.OPENFRAME_PROVIDER)).thenReturn(Optional.of(on));
        when(repository.findFirstByTenantIdAndProvider("off", SSOConfig.OPENFRAME_PROVIDER)).thenReturn(Optional.of(off));

        assertThatCode(() -> service.refuseUnlessOpenframeLoginEnabled("never-set")).doesNotThrowAnyException();
        assertThatCode(() -> service.refuseUnlessOpenframeLoginEnabled("on")).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.refuseUnlessOpenframeLoginEnabled("off"))
                .isInstanceOf(AuthFlowException.class)
                .extracting(e -> ((AuthFlowException) e).getCode())
                .isEqualTo(AuthErrorCode.PASSWORD_LOGIN_DISABLED);
    }

    private static SSOPerTenantConfig autoProvisioningApp(String clientId, SsoDomainVerification verification) {
        SSOPerTenantConfig cfg = tenantConfig("google", clientId);
        cfg.setAutoProvisionUsers(true);
        cfg.setAllowedDomains(List.of("acme.com"));
        cfg.setDomainVerifications(verification == null ? null : List.of(verification));
        return cfg;
    }

    @Test
    void shouldSkipAppWhoseDomainIsPendingWhenVerificationIsOn() {
        domainVerification.setEnabled(true);
        SSOPerTenantConfig pending = autoProvisioningApp("a", new SsoDomainVerification("acme.com", "token", null));
        SSOPerTenantConfig verified = autoProvisioningApp("b",
                new SsoDomainVerification("acme.com", "token", Instant.now()));
        when(repository.findByAllowedDomainsIn(List.of("acme.com"))).thenReturn(List.of(pending, verified));

        assertThat(service.findAutoProvisionByDomain("acme.com")).containsSame(verified);
        assertThat(service.effectiveAllowedDomains(pending)).isEmpty();
    }

    @Test
    void shouldCountDomainWithoutVerificationEntryWhenVerificationIsOn() {
        domainVerification.setEnabled(true);
        SSOPerTenantConfig listedBefore = autoProvisioningApp("a", null);
        when(repository.findByAllowedDomainsIn(List.of("acme.com"))).thenReturn(List.of(listedBefore));

        assertThat(service.findAutoProvisionByDomain("acme.com")).containsSame(listedBefore);
    }

    @Test
    void shouldCountPendingDomainWhileVerificationIsOff() {
        SSOPerTenantConfig pending = autoProvisioningApp("a", new SsoDomainVerification("acme.com", "token", null));
        when(repository.findByAllowedDomainsIn(List.of("acme.com"))).thenReturn(List.of(pending));

        assertThat(service.findAutoProvisionByDomain("acme.com")).containsSame(pending);
        assertThat(service.effectiveAllowedDomains(pending)).containsExactly("acme.com");
    }

    @Test
    void shouldFindOnlyEnabledAutoProvisioningAppForDomain() {
        SSOPerTenantConfig off = tenantConfig("google", "a");
        off.setAutoProvisionUsers(false);
        SSOPerTenantConfig on = tenantConfig("google", "b");
        on.setAutoProvisionUsers(true);
        when(repository.findByAllowedDomainsIn(List.of("acme.com"))).thenReturn(List.of(off, on));

        assertThat(service.findAutoProvisionByDomain("ACME.com")).containsSame(on);
        assertThat(service.findAutoProvisionByDomain(" ")).isEmpty();
    }

    @Test
    void shouldReturnNullSecretWhenNoneStored() {
        assertThat(service.getDecryptedClientSecret(new SSOConfig())).isNull();
    }

    // CU-17tkuw6g459 criterion 4: with Apple's KMS flag on, the default config carries no private key
    @Test
    void withAppleKmsSigningTheDefaultAppleConfigCarriesNoPrivateKey() {
        AppleSSOProperties apple = new AppleSSOProperties();
        apple.setDefaultClientId("ai.openframe.signin");
        apple.setDefaultClientSecret("-----BEGIN PRIVATE KEY-----x-----END PRIVATE KEY-----");
        apple.setDefaultTeamId("TEAM");
        apple.setDefaultKeyId("KEY");
        apple.getKms().setEnabled(true);
        apple.getKms().setKeyVersion("projects/p/locations/global/keyRings/r/cryptoKeys/apple/cryptoKeyVersions/1");
        SSOConfigService withApple = new SSOConfigService(repository, encryption, List.of(apple), domainVerification);

        SSOConfig cfg = withApple.getEffectiveSSOConfig("acme", "apple").orElseThrow();

        assertThat(cfg.getClientSecret()).isNull();
        assertThat(cfg.getClientId()).isEqualTo("ai.openframe.signin");
        assertThat(cfg.getTeamId()).isEqualTo("TEAM");
        assertThat(cfg.getKeyId()).isEqualTo("KEY");
    }

    @Test
    void withAppleKmsSigningOffTheDefaultAppleConfigCarriesThePrivateKeyAsToday() {
        AppleSSOProperties apple = new AppleSSOProperties();
        apple.setDefaultClientId("ai.openframe.signin");
        apple.setDefaultClientSecret("pem");
        apple.setDefaultTeamId("TEAM");
        apple.setDefaultKeyId("KEY");
        SSOConfigService withApple = new SSOConfigService(repository, encryption, List.of(apple), domainVerification);

        assertThat(withApple.getEffectiveSSOConfig("acme", "apple").orElseThrow().getClientSecret()).isEqualTo("pem");
    }
}
