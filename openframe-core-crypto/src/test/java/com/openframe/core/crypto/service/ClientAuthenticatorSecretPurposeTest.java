package com.openframe.core.crypto.service;

import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.exception.EncryptionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClientAuthenticatorSecretPurposeTest {

    private static final String KEY_TEMPLATE = "fake-kms://tenant-{tenantId}";
    private static final String TENANT = "tenant-a";
    private static final String SECRET = "JBSWY3DPEHPK3PXP";
    private static final String STORED_NAME = "CLIENT_AUTHENTICATOR_SECRET";

    private EncryptionService encryptionService;
    private EncryptionContext authenticatorSecret;

    @BeforeEach
    void setUp() {
        FakeKmsClient kms = new FakeKmsClient();
        encryptionService = EncryptionService.withKms(kms, KEY_TEMPLATE, true, null, null);
        SecretPurpose purpose = SecretPurpose.valueOf(STORED_NAME);
        authenticatorSecret = EncryptionContext.forTenant(TENANT, purpose);
    }

    @Test
    void decrypt_authenticatorSecretUnderItsOwnPurpose_readBack() {
        // setup
        String sealed = encryptionService.encrypt(SECRET, authenticatorSecret);

        // execution
        String opened = encryptionService.decrypt(sealed, authenticatorSecret);

        // verifications
        assertThat(opened).isEqualTo(SECRET);
        assertThat(encryptionService.isLegacy(sealed)).isFalse();
    }

    @Test
    void decrypt_authenticatorSecretUnderAnotherPurpose_refused() {
        // setup
        String sealed = encryptionService.encrypt(SECRET, authenticatorSecret);
        EncryptionContext anotherPurpose = EncryptionContext.forTenant(TENANT, SecretPurpose.SSO_CLIENT_SECRET);

        // execution
        EncryptionException refused = assertThrows(EncryptionException.class,
                () -> encryptionService.decrypt(sealed, anotherPurpose));

        // verifications
        assertThat(refused.getMessage()).doesNotContain(SECRET);
    }
}
