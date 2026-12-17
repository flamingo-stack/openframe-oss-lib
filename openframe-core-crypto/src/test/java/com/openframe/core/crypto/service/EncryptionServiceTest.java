package com.openframe.core.crypto.service;

import com.google.api.client.googleapis.json.GoogleJsonError;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.HttpHeaders;
import com.google.api.client.http.HttpResponseException;
import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.encrypt.Encryptors;

import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.openframe.core.crypto.service.SecretPurpose.AI_PROVIDER_KEY;
import static com.openframe.core.crypto.service.SecretPurpose.SSO_CLIENT_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EncryptionServiceTest {

    private static final String PASSWORD = "0123456789abcdef0123456789abcdef";
    private static final String SALT = "0123456789abcdef";
    private static final String TEMPLATE = "projects/p/locations/europe-west1/keyRings/r/cryptoKeys/tenant-{tenantId}";
    private static final String ACME_KEY_URI = "gcp-kms://projects/p/locations/europe-west1/keyRings/r/cryptoKeys/tenant-acme";
    private static final EncryptionContext ACME_SSO = EncryptionContext.forTenant("acme", SSO_CLIENT_SECRET);
    private static final EncryptionContext GLOBEX_SSO = EncryptionContext.forTenant("globex", SSO_CLIENT_SECRET);

    private static EncryptionService service(KmsClient kms) {
        return EncryptionService.withKms(kms, TEMPLATE, true, PASSWORD, SALT);
    }

    private static EncryptionService service() {
        return service(new FakeKmsClient());
    }

    private static String legacyCiphertext(String plain) {
        return Encryptors.text(PASSWORD, SALT).encrypt(plain);
    }

    /** Counts KMS calls per key URI; wraps the fake KMS so values stay readable. */
    private static final class CountingKms extends FakeKmsClient {
        final List<String> requestedUris = new ArrayList<>();
        final AtomicInteger encrypts = new AtomicInteger();
        final AtomicInteger decrypts = new AtomicInteger();

        @Override
        public Aead getAead(String keyUri) throws GeneralSecurityException {
            requestedUris.add(keyUri);
            Aead delegate = super.getAead(keyUri);
            return new Aead() {
                @Override
                public byte[] encrypt(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
                    encrypts.incrementAndGet();
                    return delegate.encrypt(plaintext, associatedData);
                }

                @Override
                public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                    decrypts.incrementAndGet();
                    return delegate.decrypt(ciphertext, associatedData);
                }
            };
        }
    }

    @FunctionalInterface
    private interface Unwrap {
        byte[] apply(Aead delegate, byte[] wrapped, byte[] associatedData) throws GeneralSecurityException;
    }

    /** The fake KMS with the given unwrap; wrapping stays real. */
    private static KmsClient kmsUnwrappingWith(Unwrap unwrap) {
        return new FakeKmsClient() {
            @Override
            public Aead getAead(String keyUri) throws GeneralSecurityException {
                Aead delegate = super.getAead(keyUri);
                return new Aead() {
                    @Override
                    public byte[] encrypt(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
                        return delegate.encrypt(plaintext, associatedData);
                    }

                    @Override
                    public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                        return unwrap.apply(delegate, ciphertext, associatedData);
                    }
                };
            }
        };
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-01T00:00:00Z");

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

    @Nested
    class Envelope {

        private final EncryptionService service = service();

        @Test
        void shouldRoundTripWithTheSameContext() {
            String encrypted = service.encrypt("client-secret-value", ACME_SSO);

            assertThat(encrypted).doesNotContain("client-secret-value");
            assertThat(service.decrypt(encrypted, ACME_SSO)).isEqualTo("client-secret-value");
        }

        @Test
        void shouldMarkNewCiphertextWithTheEnvelopeFormat() {
            String encrypted = service.encrypt("secret", ACME_SSO);

            assertThat(EncryptionService.ENVELOPE_PREFIX).isEqualTo("tk2:");
            assertThat(encrypted).startsWith("tk2:");
            assertThat(service.isLegacy(encrypted)).isFalse();
        }

        @Test
        void shouldUseRandomNonceSoEqualInputsDiffer() {
            assertThat(service.encrypt("same", ACME_SSO)).isNotEqualTo(service.encrypt("same", ACME_SSO));
        }

        @Test
        void shouldBeReadableByAnotherPodWithAccessToTheSameKey() {
            String encrypted = service.encrypt("secret", ACME_SSO);

            assertThat(service().decrypt(encrypted, ACME_SSO)).isEqualTo("secret");
        }

        @Test
        void shouldRejectAnotherTenant() {
            String encrypted = service.encrypt("secret", ACME_SSO);

            assertThatThrownBy(() -> service.decrypt(encrypted, GLOBEX_SSO)).isInstanceOf(EncryptionException.class);
        }

        @Test
        void shouldRejectAnotherPurpose() {
            String encrypted = service.encrypt("secret", ACME_SSO);

            assertThatThrownBy(() -> service.decrypt(encrypted, EncryptionContext.forTenant("acme", AI_PROVIDER_KEY)))
                    .isInstanceOf(EncryptionException.class);
        }

        @Test
        void shouldRejectTamperedCiphertext() {
            String encrypted = service.encrypt("secret", ACME_SSO);
            byte[] raw = Base64.getDecoder().decode(encrypted.substring(EncryptionService.ENVELOPE_PREFIX.length()));
            raw[raw.length - 1] ^= 0x01;
            String tampered = EncryptionService.ENVELOPE_PREFIX + Base64.getEncoder().encodeToString(raw);

            assertThatThrownBy(() -> service.decrypt(tampered, ACME_SSO)).isInstanceOf(EncryptionException.class);
        }

        @Test
        void shouldRejectTruncatedCiphertext() {
            assertThatThrownBy(() -> service.decrypt(EncryptionService.ENVELOPE_PREFIX + "AAAA", ACME_SSO))
                    .isInstanceOf(EncryptionException.class);
        }

        @Test
        void shouldFailInsteadOfReturningGarbageForAnotherKms() {
            String encrypted = service.encrypt("secret", ACME_SSO);
            EncryptionService other = service(new FakeKmsClient("another-master-seed"));

            assertThatThrownBy(() -> other.decrypt(encrypted, ACME_SSO)).isInstanceOf(EncryptionException.class);
        }
    }

    @Nested
    class TenantKey {

        @Test
        void shouldDeriveTheKmsKeyFromTheTemplateAndTenantId() {
            CountingKms kms = new CountingKms();

            service(kms).encrypt("secret", ACME_SSO);

            assertThat(kms.requestedUris).containsOnly(ACME_KEY_URI);
        }

        @Test
        void shouldKeepAnExplicitSchemeOfTheTemplate() {
            CountingKms kms = new CountingKms();

            EncryptionService.withKms(kms, "fake-kms://tenant-{tenantId}", true, PASSWORD, SALT)
                    .encrypt("secret", ACME_SSO);

            assertThat(kms.requestedUris).containsOnly("fake-kms://tenant-acme");
        }

        @Test
        void shouldUseADifferentKmsKeyPerTenant() {
            CountingKms kms = new CountingKms();
            EncryptionService service = service(kms);

            service.encrypt("a", ACME_SSO);
            service.encrypt("b", GLOBEX_SSO);

            assertThat(kms.requestedUris).containsExactlyInAnyOrder(ACME_KEY_URI,
                    "gcp-kms://projects/p/locations/europe-west1/keyRings/r/cryptoKeys/tenant-globex");
        }

        @Test
        void shouldFailClearlyWithoutFallbackWhenTheTenantKeyIsMissing() {
            KmsClient kms = new FakeKmsClient() {
                @Override
                public Aead getAead(String keyUri) throws GeneralSecurityException {
                    if (keyUri.endsWith("tenant-globex")) {
                        throw new GeneralSecurityException("NOT_FOUND: " + keyUri);
                    }
                    return super.getAead(keyUri);
                }
            };
            EncryptionService service = service(kms);

            assertThatThrownBy(() -> service.encrypt("secret", GLOBEX_SSO))
                    .isInstanceOf(EncryptionException.class)
                    .hasMessageContaining("globex");
            assertThat(service.decrypt(service.encrypt("ok", ACME_SSO), ACME_SSO)).isEqualTo("ok");
        }

        @Test
        void shouldFailWhenKmsRefusesToUnwrap() {
            String encrypted = service().encrypt("secret", ACME_SSO);
            KmsClient denied = new FakeKmsClient() {
                @Override
                public Aead getAead(String keyUri) throws GeneralSecurityException {
                    Aead delegate = super.getAead(keyUri);
                    return new Aead() {
                        @Override
                        public byte[] encrypt(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
                            return delegate.encrypt(plaintext, associatedData);
                        }

                        @Override
                        public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                            throw new GeneralSecurityException("PERMISSION_DENIED");
                        }
                    };
                }
            };

            assertThatThrownBy(() -> service(denied).decrypt(encrypted, ACME_SSO))
                    .isInstanceOf(EncryptionException.class)
                    .hasMessageContaining("acme");
        }

        @Test
        void shouldRefuseToWriteWhenKmsCannotUnwrapTheNewDataKey() {
            KmsClient wrapOnly = kmsUnwrappingWith((delegate, wrapped, ad) -> {
                throw new GeneralSecurityException("PERMISSION_DENIED");
            });

            assertThatThrownBy(() -> service(wrapOnly).encrypt("secret", ACME_SSO))
                    .isInstanceOfSatisfying(EncryptionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE))
                    .hasMessageContaining("acme");
        }

        @Test
        void shouldRefuseToWriteWhenKmsUnwrapsADifferentDataKey() {
            KmsClient garbling = kmsUnwrappingWith((delegate, wrapped, ad) -> {
                byte[] key = delegate.decrypt(wrapped, ad);
                key[0] ^= 1;
                return key;
            });

            assertThatThrownBy(() -> service(garbling).encrypt("secret", ACME_SSO))
                    .isInstanceOfSatisfying(EncryptionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE));
        }

        @Test
        void shouldNotKeepADataKeyThatFailedTheUnwrapCheck() {
            AtomicInteger unwraps = new AtomicInteger();
            KmsClient failsOnce = kmsUnwrappingWith((delegate, wrapped, ad) -> {
                if (unwraps.getAndIncrement() == 0) {
                    throw new GeneralSecurityException("UNAVAILABLE");
                }
                return delegate.decrypt(wrapped, ad);
            });
            EncryptionService service = service(failsOnce);

            assertThatThrownBy(() -> service.encrypt("first", ACME_SSO)).isInstanceOf(EncryptionException.class);
            String encrypted = service.encrypt("second", ACME_SSO);
            String readByAnotherPod = service().decrypt(encrypted, ACME_SSO);

            assertThat(unwraps).hasValue(2);
            assertThat(readByAnotherPod).isEqualTo("second");
        }

        @Test
        void shouldNotReencryptALegacyValueWhenKmsCannotUnwrap() {
            String legacy = legacyCiphertext("secret");
            KmsClient wrapOnly = kmsUnwrappingWith((delegate, wrapped, ad) -> {
                throw new GeneralSecurityException("PERMISSION_DENIED");
            });

            assertThatThrownBy(() -> service(wrapOnly).reencrypt(legacy, ACME_SSO))
                    .isInstanceOfSatisfying(EncryptionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE));
        }

        @Test
        void shouldTellAnUnavailableTenantKeyApartFromAValueThatDoesNotMatch() {
            String encrypted = service().encrypt("secret", ACME_SSO);
            KmsClient down = new FakeKmsClient() {
                @Override
                public Aead getAead(String keyUri) throws GeneralSecurityException {
                    throw new GeneralSecurityException("UNAVAILABLE");
                }
            };

            assertThatThrownBy(() -> service(down).decrypt(encrypted, ACME_SSO))
                    .isInstanceOfSatisfying(EncryptionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE));
            assertThatThrownBy(() -> service(down).encrypt("secret", ACME_SSO))
                    .isInstanceOfSatisfying(EncryptionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE));
            assertThatThrownBy(() -> service().decrypt(encrypted, EncryptionContext.forTenant("acme", AI_PROVIDER_KEY)))
                    .isInstanceOfSatisfying(EncryptionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DECRYPTION_FAILED));
        }

        @Test
        void shouldReadAValueOfAnotherTenantAsAForeignValue() {
            String globex = service().encrypt("secret", GLOBEX_SSO);
            byte[] raw = Base64.getDecoder().decode(globex.substring(EncryptionService.ENVELOPE_PREFIX.length()));
            String movedToAcme = EncryptionService.ENVELOPE_PREFIX + Base64.getEncoder().encodeToString(raw);

            assertThatThrownBy(() -> service().decrypt(movedToAcme, ACME_SSO))
                    .isInstanceOfSatisfying(EncryptionException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DECRYPTION_FAILED));
        }

        @Test
        void shouldClassifyKmsUnwrapFailuresByTheirCause() {
            String encrypted = service().encrypt("secret", ACME_SSO);

            assertThat(unwrapError(encrypted, new GeneralSecurityException("UNAVAILABLE")))
                    .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
            assertThat(unwrapError(encrypted, kmsError(400, "INVALID_ARGUMENT")))
                    .isEqualTo(ErrorCode.DECRYPTION_FAILED);
            assertThat(unwrapError(encrypted, kmsError(400, "FAILED_PRECONDITION")))
                    .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
            assertThat(unwrapError(encrypted, kmsError(403, "PERMISSION_DENIED")))
                    .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
            assertThat(unwrapError(encrypted, new GeneralSecurityException("decryption failed", httpError(400))))
                    .isEqualTo(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE);
        }

        // As Cloud KMS answers over REST: the gRPC status name sits in the JSON error body.
        private static GeneralSecurityException kmsError(int code, String status) {
            GoogleJsonError error = new GoogleJsonError();
            error.setCode(code);
            error.set("status", status);
            HttpResponseException.Builder response = new HttpResponseException.Builder(code, status, new HttpHeaders());
            return new GeneralSecurityException("decryption failed", new GoogleJsonResponseException(response, error));
        }

        private static HttpResponseException httpError(int status) {
            return new HttpResponseException.Builder(status, "status " + status,
                    new HttpHeaders()).build();
        }

        private static Object unwrapError(String encrypted, GeneralSecurityException failure) {
            KmsClient failing = new FakeKmsClient() {
                @Override
                public Aead getAead(String keyUri) throws GeneralSecurityException {
                    Aead delegate = super.getAead(keyUri);
                    return new Aead() {
                        @Override
                        public byte[] encrypt(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
                            return delegate.encrypt(plaintext, associatedData);
                        }

                        @Override
                        public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                            throw failure;
                        }
                    };
                }
            };
            try {
                service(failing).decrypt(encrypted, ACME_SSO);
                throw new AssertionError("decrypt should fail");
            } catch (EncryptionException e) {
                return e.getErrorCode();
            }
        }

        @Test
        void shouldNotHoldOtherTenantsWhileOneTenantsKmsCallIsSlow() throws Exception {
            String slowTenant = sameMapBinAs("acme");
            CountDownLatch slowCallStarted = new CountDownLatch(1);
            CountDownLatch releaseSlowCall = new CountDownLatch(1);
            KmsClient kms = new FakeKmsClient() {
                @Override
                public Aead getAead(String keyUri) throws GeneralSecurityException {
                    Aead delegate = super.getAead(keyUri);
                    if (!keyUri.endsWith("tenant-" + slowTenant)) {
                        return delegate;
                    }
                    return new Aead() {
                        @Override
                        public byte[] encrypt(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
                            slowCallStarted.countDown();
                            awaitQuietly(releaseSlowCall);
                            return delegate.encrypt(plaintext, associatedData);
                        }

                        @Override
                        public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                            return delegate.decrypt(ciphertext, associatedData);
                        }
                    };
                }
            };
            EncryptionService service = service(kms);
            CompletableFuture<String> slow = CompletableFuture.supplyAsync(() ->
                    service.encrypt("slow", EncryptionContext.forTenant(slowTenant, SSO_CLIENT_SECRET)));
            assertThat(slowCallStarted.await(5, TimeUnit.SECONDS)).isTrue();

            try {
                CompletableFuture<String> other = CompletableFuture.supplyAsync(() -> service.encrypt("fast", ACME_SSO));
                assertThat(other.get(2, TimeUnit.SECONDS)).startsWith(EncryptionService.ENVELOPE_PREFIX);
            } finally {
                releaseSlowCall.countDown();
            }
            assertThat(slow.get(5, TimeUnit.SECONDS)).startsWith(EncryptionService.ENVELOPE_PREFIX);
        }

        // A tenant id whose entry lands in the same bin of a small ConcurrentHashMap as the given one.
        private static String sameMapBinAs(String tenantId) {
            int bin = bin(tenantId);
            for (int i = 0; ; i++) {
                String candidate = "tenant-" + i;
                if (bin(candidate) == bin) {
                    return candidate;
                }
            }
        }

        private static int bin(String key) {
            int h = key.hashCode();
            return (h ^ (h >>> 16)) & 15;
        }

        private static void awaitQuietly(CountDownLatch latch) {
            try {
                latch.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Nested
    class DataKeyCache {

        @Test
        void shouldWrapOneDataKeyPerTenantForManyWrites() {
            CountingKms kms = new CountingKms();
            EncryptionService service = service(kms);

            for (int i = 0; i < 5; i++) {
                service.encrypt("secret-" + i, ACME_SSO);
            }

            assertThat(kms.encrypts).hasValue(1);
        }

        @Test
        void shouldDecryptWithoutKmsAfterWarmUp() {
            String encrypted = service().encrypt("secret", ACME_SSO);
            CountingKms kms = new CountingKms();
            EncryptionService reader = service(kms);

            for (int i = 0; i < 5; i++) {
                assertThat(reader.decrypt(encrypted, ACME_SSO)).isEqualTo("secret");
            }

            assertThat(kms.decrypts).hasValue(1);
        }

        @Test
        void shouldUnwrapANewDataKeyOnceAndReadItsOwnWritesWithoutKms() {
            CountingKms kms = new CountingKms();
            EncryptionService service = service(kms);

            String encrypted = service.encrypt("secret", ACME_SSO);
            int afterWrite = kms.decrypts.get();
            service.decrypt(encrypted, ACME_SSO);
            service.encrypt("another", ACME_SSO);

            assertThat(afterWrite).isEqualTo(1);
            assertThat(kms.decrypts).hasValue(1);
        }

        @Test
        void shouldRotateTheWriteDataKeyAfter24Hours() {
            CountingKms kms = new CountingKms();
            MutableClock clock = new MutableClock();
            EncryptionService service = EncryptionService.withKms(kms, TEMPLATE, true, PASSWORD, SALT, clock);
            String before = service.encrypt("old", ACME_SSO);

            clock.advance(Duration.ofHours(23));
            service.encrypt("same-key", ACME_SSO);
            assertThat(kms.encrypts).hasValue(1);

            clock.advance(Duration.ofHours(2));
            String after = service.encrypt("new", ACME_SSO);

            assertThat(kms.encrypts).hasValue(2);
            assertThat(service.decrypt(before, ACME_SSO)).isEqualTo("old");
            assertThat(service.decrypt(after, ACME_SSO)).isEqualTo("new");
        }

        @Test
        void shouldNotReuseACachedDataKeyForAnotherTenant() {
            EncryptionService service = service();
            String acme = service.encrypt("secret", ACME_SSO);

            assertThatThrownBy(() -> service.decrypt(acme, GLOBEX_SSO)).isInstanceOf(EncryptionException.class);
        }
    }

    @Nested
    class Context {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  "})
        void shouldRequireATenant(String tenantId) {
            assertThatThrownBy(() -> EncryptionContext.forTenant(tenantId, SSO_CLIENT_SECRET))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new EncryptionContext(tenantId, SSO_CLIENT_SECRET))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldRequireAPurpose() {
            assertThatThrownBy(() -> EncryptionContext.forTenant("acme", null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Legacy {

        @Test
        void shouldDecryptLegacyValueWithTheLegacyPassword() {
            EncryptionService service = service();
            String legacy = legacyCiphertext("old-secret");

            assertThat(service.isLegacy(legacy)).isTrue();
            assertThat(service.decrypt(legacy, ACME_SSO)).isEqualTo("old-secret");
        }

        @Test
        void shouldFailClearlyOnLegacyValueWithoutLegacyPassword() {
            EncryptionService service = EncryptionService.withKms(new FakeKmsClient(), TEMPLATE, true, null, null);
            String legacy = legacyCiphertext("old-secret");

            assertThatThrownBy(() -> service.decrypt(legacy, ACME_SSO))
                    .isInstanceOf(EncryptionException.class)
                    .hasMessageContaining("legacy");
        }

        @Test
        void shouldNotTryKmsOnALegacyValue() {
            CountingKms kms = new CountingKms();
            EncryptionService service = EncryptionService.withKms(kms, TEMPLATE, true,
                    "fedcba9876543210fedcba9876543210", SALT);
            String legacy = legacyCiphertext("old-secret");

            assertThatThrownBy(() -> service.decrypt(legacy, ACME_SSO))
                    .isInstanceOf(EncryptionException.class)
                    .hasMessageContaining("legacy");
            assertThat(kms.requestedUris).isEmpty();
        }

        @Test
        void legacyOnlyServiceWritesAndReadsTheLegacyFormat() {
            EncryptionService service = new EncryptionService(PASSWORD, SALT);

            String encrypted = service.encrypt("secret", ACME_SSO);

            assertThat(service.isLegacy(encrypted)).isTrue();
            assertThat(Encryptors.text(PASSWORD, SALT).decrypt(encrypted)).isEqualTo("secret");
            assertThat(service.decrypt(encrypted, ACME_SSO)).isEqualTo("secret");
        }

        @Test
        void legacyOnlyServiceRejectsEnvelopeValues() {
            String envelope = service().encrypt("secret", ACME_SSO);
            EncryptionService service = new EncryptionService(PASSWORD, SALT);

            assertThatThrownBy(() -> service.decrypt(envelope, ACME_SSO)).isInstanceOf(EncryptionException.class);
        }
    }

    @Nested
    class WriteFlag {

        @Test
        void shouldWriteLegacyAndReadBothWhenTinkWriteIsOff() {
            FakeKmsClient kms = new FakeKmsClient();
            EncryptionService service = EncryptionService.withKms(kms, TEMPLATE, false, PASSWORD, SALT);
            String envelope = EncryptionService.withKms(kms, TEMPLATE, true, PASSWORD, SALT).encrypt("tk", ACME_SSO);

            String written = service.encrypt("secret", ACME_SSO);

            assertThat(service.isLegacy(written)).isTrue();
            assertThat(service.decrypt(written, ACME_SSO)).isEqualTo("secret");
            assertThat(service.decrypt(envelope, ACME_SSO)).isEqualTo("tk");
        }

        @Test
        void writesTinkOnlyWithKmsAndTinkWriteOn() {
            assertThat(service().writesTink()).isTrue();
            assertThat(EncryptionService.withKms(new FakeKmsClient(), TEMPLATE, false, PASSWORD, SALT).writesTink())
                    .isFalse();
            assertThat(new EncryptionService(PASSWORD, SALT).writesTink()).isFalse();
        }

        @Test
        void shouldRefuseTinkWriteOffWithoutLegacyPassword() {
            assertThatThrownBy(() -> EncryptionService.withKms(new FakeKmsClient(), TEMPLATE, false, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Reencrypt {

        private final EncryptionService service = service();

        @Test
        void shouldTurnALegacyValueIntoAnEnvelope() {
            String reencrypted = service.reencrypt(legacyCiphertext("old-secret"), ACME_SSO);

            assertThat(reencrypted).startsWith(EncryptionService.ENVELOPE_PREFIX);
            assertThat(service.decrypt(reencrypted, ACME_SSO)).isEqualTo("old-secret");
        }

        @Test
        void shouldLeaveAnEnvelopeValueUntouched() {
            String envelope = service.encrypt("secret", ACME_SSO);

            assertThat(service.reencrypt(envelope, ACME_SSO)).isSameAs(envelope);
        }

        @Test
        void shouldReturnAnEnvelopeValueAsIsEvenWithoutKms() {
            String envelope = service.encrypt("secret", ACME_SSO);
            EncryptionService legacyOnly = new EncryptionService(PASSWORD, SALT);

            assertThat(legacyOnly.reencrypt(envelope, ACME_SSO)).isSameAs(envelope);
        }

        @Test
        void shouldRefuseWithoutKms() {
            EncryptionService legacyOnly = new EncryptionService(PASSWORD, SALT);

            assertThatThrownBy(() -> legacyOnly.reencrypt(legacyCiphertext("x"), ACME_SSO))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    class Validation {

        private final EncryptionService service = service();

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  "})
        void shouldRejectBlankInput(String input) {
            assertThatThrownBy(() -> service.encrypt(input, ACME_SSO)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.decrypt(input, ACME_SSO)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldRejectMissingContext() {
            assertThatThrownBy(() -> service.encrypt("x", null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.decrypt("x", null)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldRefuseWeakLegacyPasswordOrSalt() {
            assertThatThrownBy(() -> new EncryptionService("short", SALT)).hasMessageContaining("at least 32 characters");
            assertThatThrownBy(() -> new EncryptionService(null, SALT)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new EncryptionService(PASSWORD, "abc")).hasMessageContaining("at least 16 characters");
        }

        @Test
        void shouldRefuseMissingKmsOrTemplate() {
            assertThatThrownBy(() -> EncryptionService.withKms(null, TEMPLATE, true, PASSWORD, SALT))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> EncryptionService.withKms(new FakeKmsClient(), "", true, PASSWORD, SALT))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldRefuseATemplateWithoutTheTenantPlaceholder() {
            assertThatThrownBy(() -> EncryptionService.withKms(new FakeKmsClient(),
                    "projects/p/locations/l/keyRings/r/cryptoKeys/shared", true, PASSWORD, SALT))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("{tenantId}");
        }
    }
}
