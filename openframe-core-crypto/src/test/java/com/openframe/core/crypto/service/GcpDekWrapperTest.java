package com.openframe.core.crypto.service;

import com.google.api.services.cloudkms.v1.CloudKMS;
import com.google.api.services.cloudkms.v1.model.DecryptRequest;
import com.google.api.services.cloudkms.v1.model.DecryptResponse;
import com.google.api.services.cloudkms.v1.model.EncryptRequest;
import com.google.api.services.cloudkms.v1.model.EncryptResponse;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CU-17tkuw6d4kk: the data key wrapper the rewrap job uses talks to Cloud KMS directly, so it sees which version
 * unwrapped a key; it must stay byte-compatible with Tink's GcpKmsAead (same key, same additional data).
 */
class GcpDekWrapperTest {

    private static final String KEY_URI = "gcp-kms://projects/p/locations/l/keyRings/r/cryptoKeys/tenant-acme";
    private static final String KEY_NAME = "projects/p/locations/l/keyRings/r/cryptoKeys/tenant-acme";
    private static final byte[] AAD = "openframe-dek\u0000acme".getBytes(StandardCharsets.UTF_8);

    private final CloudKMS kms = mock(CloudKMS.class, RETURNS_DEEP_STUBS);
    private final GcpDekWrapper wrapper = new GcpDekWrapper(kms);

    @Test
    void unwrapSendsTheKeyNameWithoutSchemeAndTheAdditionalDataAndReportsThePrimary() throws Exception {
        ArgumentCaptor<DecryptRequest> request = ArgumentCaptor.forClass(DecryptRequest.class);
        when(keys().decrypt(eq(KEY_NAME), request.capture()).execute())
                .thenReturn(new DecryptResponse().encodePlaintext(new byte[]{1, 2}).setUsedPrimary(true));

        DekWrapper.Unwrapped unwrapped = wrapper.unwrap(KEY_URI, new byte[]{9}, AAD);

        assertThat(unwrapped.rawKey()).containsExactly(1, 2);
        assertThat(unwrapped.usedPrimary()).isTrue();
        assertThat(request.getValue().decodeCiphertext()).containsExactly(9);
        assertThat(request.getValue().decodeAdditionalAuthenticatedData()).isEqualTo(AAD);
    }

    // proto3 JSON leaves a false boolean out: no usedPrimary means a non-primary version
    @Test
    void aMissingUsedPrimaryMeansNotPrimary() throws Exception {
        when(keys().decrypt(anyString(), any(DecryptRequest.class)).execute())
                .thenReturn(new DecryptResponse().encodePlaintext(new byte[]{1}));

        assertThat(wrapper.unwrap(KEY_URI, new byte[]{9}, AAD).usedPrimary()).isFalse();
    }

    @Test
    void wrapEncryptsWithTheKeyAndTheAdditionalData() throws Exception {
        ArgumentCaptor<EncryptRequest> request = ArgumentCaptor.forClass(EncryptRequest.class);
        when(keys().encrypt(eq(KEY_NAME), request.capture()).execute())
                .thenReturn(new EncryptResponse().encodeCiphertext(new byte[]{7, 7}));

        byte[] wrapped = wrapper.wrap(KEY_URI, new byte[]{1, 2}, AAD);

        assertThat(wrapped).containsExactly(7, 7);
        assertThat(request.getValue().decodePlaintext()).containsExactly(1, 2);
        assertThat(request.getValue().decodeAdditionalAuthenticatedData()).isEqualTo(AAD);
    }

    @Test
    void aKmsFailureIsEncryptionKeyUnavailable() throws Exception {
        when(keys().decrypt(anyString(), any(DecryptRequest.class)).execute()).thenThrow(new IOException("down"));

        assertThatThrownBy(() -> wrapper.unwrap(KEY_URI, new byte[]{9}, AAD))
                .isInstanceOf(EncryptionException.class)
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
    }

    private CloudKMS.Projects.Locations.KeyRings.CryptoKeys keys() {
        return kms.projects().locations().keyRings().cryptoKeys();
    }
}
