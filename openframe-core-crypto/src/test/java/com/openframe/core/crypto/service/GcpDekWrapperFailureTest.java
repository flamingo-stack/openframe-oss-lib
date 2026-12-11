package com.openframe.core.crypto.service;

import com.google.api.client.googleapis.json.GoogleJsonError;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.HttpHeaders;
import com.google.api.client.http.HttpResponseException;
import com.google.api.services.cloudkms.v1.CloudKMS;
import com.google.api.services.cloudkms.v1.model.DecryptRequest;
import com.google.api.services.cloudkms.v1.model.EncryptRequest;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CU-17tkuw6d4kk: Cloud KMS errors map to the codes the alerts and callers rely on. */
class GcpDekWrapperFailureTest {

    private static final String KEY_URI = "gcp-kms://projects/p/locations/l/keyRings/r/cryptoKeys/tenant-acme";

    private final CloudKMS kms = mock(CloudKMS.class, RETURNS_DEEP_STUBS);
    private final GcpDekWrapper wrapper = new GcpDekWrapper(kms);

    @Test
    void aKeyOfAnotherKeyIsDecryptionFailed() throws Exception {
        when(keys().decrypt(anyString(), any(DecryptRequest.class)).execute()).thenThrow(googleError("INVALID_ARGUMENT"));

        assertThatThrownBy(() -> wrapper.unwrap(KEY_URI, new byte[]{9}, new byte[0]))
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.DECRYPTION_FAILED);
    }

    @Test
    void aDisabledVersionIsEncryptionKeyUnavailable() throws Exception {
        when(keys().decrypt(anyString(), any(DecryptRequest.class)).execute())
                .thenThrow(googleError("FAILED_PRECONDITION"));

        assertThatThrownBy(() -> wrapper.unwrap(KEY_URI, new byte[]{9}, new byte[0]))
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
    }

    @Test
    void aGoogleErrorWithoutDetailsIsEncryptionKeyUnavailable() throws Exception {
        when(keys().encrypt(anyString(), any(EncryptRequest.class)).execute()).thenThrow(
                new GoogleJsonResponseException(new HttpResponseException.Builder(503, "down", new HttpHeaders()), null));

        assertThatThrownBy(() -> wrapper.wrap(KEY_URI, new byte[]{1}, new byte[0]))
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
    }

    @Test
    void aNetworkFailureOnWrapIsEncryptionKeyUnavailable() throws Exception {
        when(keys().encrypt(anyString(), any(EncryptRequest.class)).execute()).thenThrow(new IOException("down"));

        assertThatThrownBy(() -> wrapper.wrap(KEY_URI, new byte[]{1}, new byte[0]))
                .isInstanceOf(EncryptionException.class)
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
    }

    private static GoogleJsonResponseException googleError(String status) {
        GoogleJsonError details = new GoogleJsonError();
        details.set("status", status);
        return new GoogleJsonResponseException(new HttpResponseException.Builder(400, status, new HttpHeaders()),
                details);
    }

    private CloudKMS.Projects.Locations.KeyRings.CryptoKeys keys() {
        return kms.projects().locations().keyRings().cryptoKeys();
    }
}
