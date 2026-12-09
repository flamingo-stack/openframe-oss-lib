package com.openframe.core.crypto.kms;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.service.DekWrapper;
import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeKmsClientTest {

    private static final byte[] AAD = new byte[0];

    @Test
    void supportsAnyNonBlankKeyUri() {
        FakeKmsClient kms = new FakeKmsClient();

        assertThat(kms.doesSupport("fake-kms://tenant-acme")).isTrue();
        assertThat(kms.doesSupport(" ")).isFalse();
        assertThat(kms.doesSupport(null)).isFalse();
    }

    @Test
    void credentialsReturnTheSameClient() {
        FakeKmsClient kms = new FakeKmsClient();

        assertThat(kms.withCredentials("ignored")).isSameAs(kms);
        assertThat(kms.withDefaultCredentials()).isSameAs(kms);
    }

    @Test
    void separateInstancesShareKeysPerUriButNotAcrossUris() throws GeneralSecurityException {
        KmsClient kms = new FakeKmsClient();
        byte[] sealed = kms.getAead("fake-kms://a").encrypt("secret".getBytes(), AAD);

        Aead sameKey = new FakeKmsClient().getAead("fake-kms://a");
        Aead otherKey = new FakeKmsClient().getAead("fake-kms://b");

        assertThat(sameKey.decrypt(sealed, AAD)).isEqualTo("secret".getBytes());
        assertThatThrownBy(() -> otherKey.decrypt(sealed, AAD)).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void wrapAndUnwrapRoundTripUnderThePrimaryVersion() {
        FakeKmsClient kms = new FakeKmsClient();
        byte[] rawKey = "raw-data-key".getBytes();

        byte[] wrapped = kms.wrap("fake-kms://a", rawKey, AAD);
        DekWrapper.Unwrapped unwrapped = kms.unwrap("fake-kms://a", wrapped, AAD);

        assertThat(wrapped).isNotEqualTo(rawKey);
        assertThat(unwrapped.rawKey()).isEqualTo(rawKey);
        assertThat(unwrapped.usedPrimary()).isTrue();
    }
}
