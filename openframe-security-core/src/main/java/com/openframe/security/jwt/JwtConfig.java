package com.openframe.security.jwt;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.function.Predicate;

@Setter
@Getter
@Service
@RequiredArgsConstructor
@Slf4j
@EnableConfigurationProperties
@ConfigurationProperties(prefix = "jwt")
public class JwtConfig {

    private static final String PUBLIC_KEY = "public key";
    private static final String PRIVATE_KEY = "private key";

    private KeyConfig publicKey;
    private KeyConfig privateKey;
    private String issuer;
    private String audience;

    /** With it on, a missing key or the compromised committed one stops the service instead of loading. */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @Value("${openframe.security.strict-secrets.enabled:false}")
    private boolean strictSecrets;

    public RSAPublicKey loadPublicKey() throws Exception {
        requireConfigured(publicKey, PUBLIC_KEY);
        return refuseCompromised(publicKey.toRSAPublicKey(), CompromisedJwtKey::is, PUBLIC_KEY);
    }

    public RSAPrivateKey loadPrivateKey() throws Exception {
        requireConfigured(privateKey, PRIVATE_KEY);
        return refuseCompromised(parsePrivateKey(), CompromisedJwtKey::is, PRIVATE_KEY);
    }

    private void requireConfigured(KeyConfig key, String name) {
        if (strictSecrets && (key == null || key.getValue() == null || key.getValue().isBlank())) {
            throw new IllegalStateException("The JWT " + name + " is not configured");
        }
    }

    private <K> K refuseCompromised(K key, Predicate<K> compromised, String name) {
        if (strictSecrets && compromised.test(key)) {
            throw new IllegalStateException("The JWT " + name
                    + " is the compromised key once committed to the repositories: configure a new key pair");
        }
        return key;
    }

    private RSAPrivateKey parsePrivateKey() throws Exception {
        String privateKeyPEM = privateKey.getValue()
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");

        byte[] encoded = Base64.getDecoder().decode(privateKeyPEM);
        KeyFactory keyFactory = KeyFactory.getInstance("RSA");
        PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(encoded);
        return (RSAPrivateKey) keyFactory.generatePrivate(keySpec);
    }

}
