package com.openframe.core.crypto.internal;

import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.security.GeneralSecurityException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AesGcmTest {

    private static final byte[] AAD = "aad".getBytes();

    @Test
    void newKeysAreRandomAndNeverAllZero() {
        byte[] first = AesGcm.newKey().getEncoded();
        byte[] second = AesGcm.newKey().getEncoded();

        assertThat(first).hasSize(AesGcm.KEY_BYTES).isNotEqualTo(second).isNotEqualTo(new byte[AesGcm.KEY_BYTES]);
    }

    @Test
    void roundTripsAnEmptyPlaintext() throws GeneralSecurityException {
        SecretKey key = AesGcm.newKey();

        byte[] sealed = AesGcm.encrypt(key, new byte[0], AAD);

        assertThat(AesGcm.decrypt(key, sealed, AAD)).isEmpty();
    }

    @Test
    void rejectsCiphertextShorterThanNonceAndTag() {
        SecretKey key = AesGcm.newKey();

        assertThatThrownBy(() -> AesGcm.decrypt(key, new byte[27], AAD)).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void rejectsAKeyOfTheWrongSize() {
        assertThatThrownBy(() -> AesGcm.key(new byte[16])).isInstanceOf(IllegalArgumentException.class);
    }
}
