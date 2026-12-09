package com.openframe.core.crypto.service;

import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.googleapis.json.GoogleJsonError;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.cloudkms.v1.CloudKMS;
import com.google.api.services.cloudkms.v1.CloudKMSScopes;
import com.google.api.services.cloudkms.v1.model.DecryptRequest;
import com.google.api.services.cloudkms.v1.model.DecryptResponse;
import com.google.api.services.cloudkms.v1.model.EncryptRequest;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.GoogleCredentials;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;

import java.io.IOException;

/**
 * {@link DekWrapper} over the Cloud KMS REST API, the client Tink's GcpKmsAead uses too: the same key and additional
 * data, so a key wrapped here unwraps through Tink and back.
 */
public class GcpDekWrapper implements DekWrapper {

    private static final String SCHEME = "gcp-kms://";
    private static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";

    private final CloudKMS kms;

    public GcpDekWrapper(CloudKMS kms) {
        this.kms = kms;
    }

    public static GcpDekWrapper withDefaultCredentials() {
        try {
            GoogleCredentials credentials = GoogleCredentials.getApplicationDefault().createScoped(CloudKMSScopes.all());
            CloudKMS client = new CloudKMS.Builder(GoogleNetHttpTransport.newTrustedTransport(),
                    GsonFactory.getDefaultInstance(), new HttpCredentialsAdapter(credentials))
                    .setApplicationName("openframe-kms-rewrap").build();
            return new GcpDekWrapper(client);
        } catch (Exception e) {
            throw new IllegalStateException("Could not create the Cloud KMS client for data key rewrap", e);
        }
    }

    @Override
    public Unwrapped unwrap(String keyUri, byte[] wrapped, byte[] associatedData) {
        String name = keyName(keyUri);
        DecryptRequest request = new DecryptRequest().encodeCiphertext(wrapped)
                .encodeAdditionalAuthenticatedData(associatedData);
        try {
            DecryptResponse response = keys().decrypt(name, request).execute();
            byte[] rawKey = response.decodePlaintext();
            // proto3 JSON leaves a false boolean out
            boolean usedPrimary = Boolean.TRUE.equals(response.getUsedPrimary());
            return new Unwrapped(rawKey, usedPrimary);
        } catch (IOException e) {
            throw failure("unwrap a data key with", name, e);
        }
    }

    @Override
    public byte[] wrap(String keyUri, byte[] rawKey, byte[] associatedData) {
        String name = keyName(keyUri);
        EncryptRequest request = new EncryptRequest().encodePlaintext(rawKey)
                .encodeAdditionalAuthenticatedData(associatedData);
        try {
            return keys().encrypt(name, request).execute().decodeCiphertext();
        } catch (IOException e) {
            throw failure("wrap a data key with", name, e);
        }
    }

    private static String keyName(String keyUri) {
        return keyUri.startsWith(SCHEME) ? keyUri.substring(SCHEME.length()) : keyUri;
    }

    // a ciphertext of another key is INVALID_ARGUMENT, as in the envelope cipher; anything else is unavailability
    private static EncryptionException failure(String action, String keyName, IOException e) {
        if (e instanceof GoogleJsonResponseException response) {
            GoogleJsonError details = response.getDetails();
            if (details != null && INVALID_ARGUMENT.equals(details.get("status"))) {
                return new EncryptionException(ErrorCode.DECRYPTION_FAILED,
                        "The data key does not unwrap under " + keyName, e);
            }
        }
        return new EncryptionException(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE,
                "Could not " + action + " the Cloud KMS key " + keyName, e);
    }

    private CloudKMS.Projects.Locations.KeyRings.CryptoKeys keys() {
        return kms.projects().locations().keyRings().cryptoKeys();
    }
}
