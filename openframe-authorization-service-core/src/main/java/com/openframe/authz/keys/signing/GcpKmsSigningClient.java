package com.openframe.authz.keys.signing;

import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;

/** Cloud KMS through its REST API (the client tink-gcpkms already brings), with Workload Identity credentials. */
@RequiredArgsConstructor
class GcpKmsSigningClient implements KmsSigningClient {

    private static final String ENABLED = "ENABLED";
    private static final String DISABLED = "DISABLED";
    private static final Duration GENERATION_WAIT = Duration.ofSeconds(30);
    private static final long POLL_MILLIS = 250;

    private final CloudKMS kms;

    static GcpKmsSigningClient withDefaultCredentials(Duration timeout) {
        try {
            GoogleCredentials credentials = GoogleCredentials.getApplicationDefault().createScoped(CloudKMSScopes.all());
            HttpCredentialsAdapter auth = new HttpCredentialsAdapter(credentials);
            int millis = (int) timeout.toMillis();
            HttpRequestInitializer initializer = request -> {
                auth.initialize(request);
                request.setConnectTimeout(millis);
                request.setReadTimeout(millis);
            };
            CloudKMS client = new CloudKMS.Builder(GoogleNetHttpTransport.newTrustedTransport(),
                    GsonFactory.getDefaultInstance(), initializer).setApplicationName("openframe-auth").build();
            return new GcpKmsSigningClient(client);
        } catch (Exception e) {
            throw new IllegalStateException("Cloud KMS signing client could not be created", e);
        }
    }

    @Override
    public String createVersion(String keyName) {
        try {
            CryptoKeyVersion created = versions().create(keyName, new CryptoKeyVersion()).execute();
            return awaitEnabled(created.getName());
        } catch (IOException e) {
            throw new UncheckedIOException("Cloud KMS could not create a version of " + keyName, e);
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
    public void disableVersion(String versionName) {
        CryptoKeyVersion disabled = new CryptoKeyVersion().setState(DISABLED);
        try {
            versions().patch(versionName, disabled).setUpdateMask("state").execute();
        } catch (IOException e) {
            throw new UncheckedIOException("Cloud KMS could not disable " + versionName, e);
        }
    }

    // An asymmetric version is generated asynchronously; it cannot sign or show its public key before ENABLED
    private String awaitEnabled(String versionName) throws IOException {
        long deadline = System.nanoTime() + GENERATION_WAIT.toNanos();
        while (!ENABLED.equals(versions().get(versionName).execute().getState())) {
            if (System.nanoTime() > deadline) {
                throw new IOException("Cloud KMS version " + versionName + " is not enabled after " + GENERATION_WAIT);
            }
            sleep();
        }
        return versionName;
    }

    private static void sleep() throws IOException {
        try {
            Thread.sleep(POLL_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for a Cloud KMS version", e);
        }
    }

    private CloudKMS.Projects.Locations.KeyRings.CryptoKeys.CryptoKeyVersions versions() {
        return kms.projects().locations().keyRings().cryptoKeys().cryptoKeyVersions();
    }
}
