package com.openframe.authz.keys.signing;

import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.http.HttpRequest;
import com.google.api.client.http.HttpRequestInitializer;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.cloudkms.v1.CloudKMS;
import com.google.api.services.cloudkms.v1.CloudKMSScopes;
import com.google.api.services.cloudkms.v1.model.AsymmetricSignRequest;
import com.google.api.services.cloudkms.v1.model.CryptoKeyVersion;
import com.google.api.services.cloudkms.v1.model.Digest;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.GoogleCredentials;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;

/**
 * Cloud KMS through its REST API (the client tink-gcpkms already brings), with Workload Identity credentials, read on
 * the first call. Tenant keys are RSA_SIGN_PKCS1_2048_SHA256 versions (anything else would not verify as RS256); the
 * Apple client secret key is one EC_SIGN_P256_SHA256 version, used through {@link KmsEcClient}.
 */
@Slf4j
@RequiredArgsConstructor
class GcpKmsSigningClient implements KmsSigningClient, KmsEcClient {

    private static final String ENABLED = "ENABLED";
    private static final String DISABLED = "DISABLED";
    static final String RS256_ALGORITHM = "RSA_SIGN_PKCS1_2048_SHA256";
    private static final Duration GENERATION_WAIT = Duration.ofSeconds(30);
    private static final Duration FIRST_POLL = Duration.ofMillis(500);
    private static final Duration MAX_POLL = Duration.ofSeconds(2);

    private final CloudKMS kms;

    static GcpKmsSigningClient withDefaultCredentials(Duration timeout) {
        DefaultCredentials auth = new DefaultCredentials();
        int millis = (int) timeout.toMillis();
        HttpRequestInitializer initializer = request -> authorizeWithTimeout(request, auth.get(), millis);
        try {
            CloudKMS client = new CloudKMS.Builder(GoogleNetHttpTransport.newTrustedTransport(),
                    GsonFactory.getDefaultInstance(), initializer).setApplicationName("openframe-auth").build();
            return new GcpKmsSigningClient(client);
        } catch (Exception e) {
            throw new IllegalStateException("Cloud KMS signing client could not be created", e);
        }
    }

    private static void authorizeWithTimeout(HttpRequest request, HttpCredentialsAdapter credentials, int millis)
            throws IOException {
        credentials.initialize(request);
        request.setConnectTimeout(millis);
        request.setReadTimeout(millis);
    }

    // Read on the first call, not at startup: a pod without credentials starts, and fails only when it uses KMS
    private static final class DefaultCredentials {

        private volatile HttpCredentialsAdapter adapter;

        HttpCredentialsAdapter get() {
            HttpCredentialsAdapter read = adapter;
            if (read == null) {
                synchronized (this) {
                    read = adapter;
                    if (read == null) {
                        read = applicationDefault();
                        adapter = read;
                    }
                }
            }
            return read;
        }

        private static HttpCredentialsAdapter applicationDefault() {
            try {
                GoogleCredentials credentials = GoogleCredentials.getApplicationDefault();
                return new HttpCredentialsAdapter(credentials.createScoped(CloudKMSScopes.all()));
            } catch (IOException e) {
                throw new UncheckedIOException("No Google credentials for Cloud KMS signing", e);
            }
        }
    }

    @Override
    public String createVersion(String keyName) {
        String created;
        try {
            created = versions().create(keyName, new CryptoKeyVersion()).execute().getName();
        } catch (IOException e) {
            throw new UncheckedIOException("Cloud KMS could not create a version of " + keyName, e);
        }
        try {
            return awaitEnabled(created);
        } catch (UncheckedIOException e) {
            disableAbandoned(created);
            throw new UncheckedIOException("Cloud KMS version " + created + " did not become usable", e.getCause());
        }
    }

    // Nothing stores a version that never became usable, so nothing would ever disable it
    private void disableAbandoned(String versionName) {
        try {
            disableVersion(versionName);
            log.warn("Disabled Cloud KMS version {}: it did not become usable", versionName);
        } catch (RuntimeException e) {
            log.error("Cloud KMS version {} did not become usable and could not be disabled: disable it by hand",
                    versionName, e);
        }
    }

    @Override
    public String publicKeyPem(String versionName) {
        try {
            return versions().getPublicKey(versionName).execute().getPem();
        } catch (IOException e) {
            throw new UncheckedIOException("Cloud KMS could not return the public key of " + versionName, e);
        }
    }

    @Override
    public byte[] sign(String versionName, byte[] sha256Digest) {
        AsymmetricSignRequest request = new AsymmetricSignRequest().setDigest(new Digest().encodeSha256(sha256Digest));
        try {
            return versions().asymmetricSign(versionName, request).execute().decodeSignature();
        } catch (IOException e) {
            throw new UncheckedIOException("Cloud KMS could not sign with " + versionName, e);
        }
    }

    @Override
    public KmsKeyVersion version(String versionName) {
        try {
            CryptoKeyVersion version = versions().get(versionName).execute();
            String state = version.getState();
            String algorithm = version.getAlgorithm();
            return new KmsKeyVersion(state, algorithm);
        } catch (IOException e) {
            throw new UncheckedIOException("Cloud KMS could not read " + versionName, e);
        }
    }

    @Override
    public void disableVersion(String versionName) {
        CryptoKeyVersion disabled = new CryptoKeyVersion().setState(DISABLED);
        try {
            versions().patch(versionName, disabled).setUpdateMask("state").execute();
        } catch (IOException e) {
            throw new UncheckedIOException("Cloud KMS could not disable " + versionName, e);
        }
    }

    // An asymmetric version is generated asynchronously; it cannot sign or show its public key before ENABLED.
    // The pause between polls grows, so a slow generation costs a few reads, not one every quarter second.
    private String awaitEnabled(String versionName) {
        long deadline = System.nanoTime() + GENERATION_WAIT.toNanos();
        Duration pause = FIRST_POLL;
        CryptoKeyVersion version = readVersion(versionName);
        while (!ENABLED.equals(version.getState())) {
            if (System.nanoTime() > deadline) {
                throw new UncheckedIOException(new IOException(
                        "Cloud KMS version " + versionName + " is not enabled after " + GENERATION_WAIT));
            }
            sleep(pause);
            pause = nextPause(pause);
            version = readVersion(versionName);
        }
        if (!RS256_ALGORITHM.equals(version.getAlgorithm())) {
            disableVersion(versionName);
            throw new IllegalStateException("Cloud KMS version " + versionName + " is " + version.getAlgorithm()
                    + ", tenant tokens need " + RS256_ALGORITHM + ": check the signing key's version template");
        }
        return versionName;
    }

    static Duration nextPause(Duration pause) {
        Duration doubled = pause.multipliedBy(2);
        return doubled.compareTo(MAX_POLL) < 0 ? doubled : MAX_POLL;
    }

    private CryptoKeyVersion readVersion(String versionName) {
        try {
            return versions().get(versionName).execute();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sleep(Duration pause) {
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException("Interrupted while waiting for a Cloud KMS version", e));
        }
    }

    private CloudKMS.Projects.Locations.KeyRings.CryptoKeys.CryptoKeyVersions versions() {
        return kms.projects().locations().keyRings().cryptoKeys().cryptoKeyVersions();
    }
}
