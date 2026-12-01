package com.openframe.core.crypto.kms;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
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
}
