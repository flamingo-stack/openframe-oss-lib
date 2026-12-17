package com.openframe.core.crypto.service;

import com.openframe.core.crypto.kms.FakeVersionedKms;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.openframe.core.crypto.service.SecretPurpose.SSO_CLIENT_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * CU-17tkuw6d4kk: an envelope whose data key is wrapped by a non-primary version of the tenant's KMS key gets the
 * data key wrapped again by the primary version; nothing else of the value changes.
 */
class EncryptionServiceRewrapTest {

    private static final String TEMPLATE = "fake-kms://tenant-{tenantId}";
    private static final EncryptionContext ACME = EncryptionContext.forTenant("acme", SSO_CLIENT_SECRET);

    private final FakeVersionedKms kms = new FakeVersionedKms();

    private EncryptionService service(Clock clock) {
        return EncryptionService.withKms(kms, TEMPLATE, true, null, null, clock);
    }

    private EncryptionService service() {
        return service(Clock.systemUTC());
    }

    @Test
    void envelopeUnderNonPrimaryVersionIsRewrappedToPrimaryAndDecryptsToTheSamePlaintext() {
        String stored = service().encrypt("s3cret", ACME);
        kms.rotate();

        Optional<String> rewrapped = service().rewrapSession(kms).rewrap(stored, "acme");

        assertThat(rewrapped).isPresent();
        kms.disable(1);
        assertThat(service().decrypt(rewrapped.get(), ACME)).isEqualTo("s3cret");
        assertThat(service().rewrapSession(kms).rewrap(rewrapped.get(), "acme")).isEmpty();
    }

    @Test
    void rewrapKeepsTheSealedPartAndTheFormat() {
        String stored = service().encrypt("s3cret", ACME);
        kms.rotate();

        String rewrapped = service().rewrapSession(kms).rewrap(stored, "acme").orElseThrow();

        assertThat(rewrapped).startsWith(EncryptionService.ENVELOPE_PREFIX);
        assertThat(sealed(rewrapped)).isEqualTo(sealed(stored));
        assertThat(wrapped(rewrapped)).isNotEqualTo(wrapped(stored));
    }

    @Test
    void envelopeUnderPrimaryVersionIsNotRewrapped() {
        String stored = service().encrypt("s3cret", ACME);

        Optional<String> rewrapped = service().rewrapSession(kms).rewrap(stored, "acme");

        assertThat(rewrapped).isEmpty();
        assertThat(kms.wrapCalls()).isZero();
    }

    @Test
    void legacyAndBlankValuesAreNotTouched() {
        EncryptionService.RewrapSession session = service().rewrapSession(kms);

        assertThat(session.rewrap("legacyCiphertextWithoutPrefix", "acme")).isEmpty();
        assertThat(session.rewrap(null, "acme")).isEmpty();
        assertThat(session.rewrap(" ", "acme")).isEmpty();
        assertThat(kms.unwrapCalls()).isZero();
    }

    @Test
    void oneKmsCallPerUniqueWrappedDataKeyInARun() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-07T00:00:00Z"));
        EncryptionService writer = service(clock);
        List<String> firstDay = IntStream.range(0, 50).mapToObj(i -> writer.encrypt("v" + i, ACME)).toList();
        clock.advance(Duration.ofHours(25));
        List<String> secondDay = IntStream.range(0, 50).mapToObj(i -> writer.encrypt("w" + i, ACME)).toList();
        kms.rotate();
        int unwrapsBefore = kms.unwrapCalls();
        int wrapsBefore = kms.wrapCalls();

        EncryptionService.RewrapSession session = service().rewrapSession(kms);
        firstDay.forEach(v -> assertThat(session.rewrap(v, "acme")).isPresent());
        secondDay.forEach(v -> assertThat(session.rewrap(v, "acme")).isPresent());

        assertThat(kms.unwrapCalls() - unwrapsBefore).isEqualTo(2);
        assertThat(kms.wrapCalls() - wrapsBefore).isEqualTo(2);
    }

    @Test
    void valuesSharingADataKeyGetTheSameNewWrappedKey() {
        EncryptionService writer = service();
        String first = writer.encrypt("a", ACME);
        String second = writer.encrypt("b", ACME);
        kms.rotate();

        EncryptionService.RewrapSession session = service().rewrapSession(kms);
        String firstNew = session.rewrap(first, "acme").orElseThrow();
        String secondNew = session.rewrap(second, "acme").orElseThrow();

        assertThat(wrapped(firstNew)).isEqualTo(wrapped(secondNew));
    }

    @Test
    void aValueOfAnotherTenantIsRefused() {
        String stored = service().encrypt("s3cret", ACME);
        kms.rotate();

        assertThatThrownBy(() -> service().rewrapSession(kms).rewrap(stored, "globex"))
                .isInstanceOf(EncryptionException.class)
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.DECRYPTION_FAILED);
    }

    @Test
    void kmsUnavailableOnRewrapIsEncryptionKeyUnavailable() {
        String stored = service().encrypt("s3cret", ACME);
        kms.rotate();
        kms.failing(true);

        assertThatThrownBy(() -> service().rewrapSession(kms).rewrap(stored, "acme"))
                .isInstanceOf(EncryptionException.class)
                .extracting(e -> ((EncryptionException) e).getErrorCode())
                .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
    }

    @Test
    void withoutKmsThereIsNoRewrap() {
        EncryptionService legacyOnly = new EncryptionService("0123456789abcdef0123456789abcdef", "0123456789abcdef");

        assertThatThrownBy(() -> legacyOnly.rewrapSession(kms)).isInstanceOf(IllegalStateException.class);
    }

    private static byte[] envelope(String stored) {
        return Base64.getDecoder().decode(stored.substring(EncryptionService.ENVELOPE_PREFIX.length()));
    }

    private static byte[] wrapped(String stored) {
        ByteBuffer buffer = ByteBuffer.wrap(envelope(stored));
        byte[] wrapped = new byte[Short.toUnsignedInt(buffer.getShort())];
        buffer.get(wrapped);
        return wrapped;
    }

    private static byte[] sealed(String stored) {
        byte[] envelope = envelope(stored);
        int start = Short.BYTES + Short.toUnsignedInt(ByteBuffer.wrap(envelope).getShort());
        return Arrays.copyOfRange(envelope, start, envelope.length);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
