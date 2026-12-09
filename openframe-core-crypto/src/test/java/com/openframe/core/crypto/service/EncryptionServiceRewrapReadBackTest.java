package com.openframe.core.crypto.service;

import com.openframe.core.crypto.kms.FakeVersionedKms;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import static com.openframe.core.crypto.service.SecretPurpose.SSO_CLIENT_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CU-17tkuw6d4kk: a rewrapped data key that services could not read back is never handed out. */
class EncryptionServiceRewrapReadBackTest {

    private static final String TEMPLATE = "fake-kms://tenant-{tenantId}";

    private final FakeVersionedKms kms = new FakeVersionedKms();

    @Test
    void aNewWrappedKeyTheTenantKeyCannotOpenIsRefused() {
        EncryptionService service = EncryptionService.withKms(kms, TEMPLATE, true, null, null);
        String stored = service.encrypt("s3cret", EncryptionContext.forTenant("acme", SSO_CLIENT_SECRET));
        kms.rotate();
        DekWrapper unreadable = new DekWrapper() {
            @Override
            public Unwrapped unwrap(String keyUri, byte[] wrapped, byte[] associatedData) {
                return kms.unwrap(keyUri, wrapped, associatedData);
            }

            @Override
            public byte[] wrap(String keyUri, byte[] rawKey, byte[] associatedData) {
                return new byte[]{1, 2, 3, 4};
            }
        };

        assertThatThrownBy(() -> service.rewrapSession(unreadable).rewrap(stored, "acme"))
                .isInstanceOf(EncryptionException.class)
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
        assertThat(service.decrypt(stored, EncryptionContext.forTenant("acme", SSO_CLIENT_SECRET)))
                .isEqualTo("s3cret");
    }
}
