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
import org.springframework.util.StringUtils;

import java.security.GeneralSecurityException;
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
        RSAPublicKey key = publicKey.toRSAPublicKey();
        return refuseCompromised(key, CompromisedJwtKey::is, PUBLIC_KEY);
    }

    public RSAPrivateKey loadPrivateKey() {
        requireConfigured(privateKey, PRIVATE_KEY);
        RSAPrivateKey key = parsePrivateKey();
        return refuseCompromised(key, CompromisedJwtKey::is, PRIVATE_KEY);
    }

    private void requireConfigured(KeyConfig key, String name) {
        if (strictSecrets && isMissing(key)) {
            throw new IllegalStateException("The JWT " + name + " is not configured");
        }
    }

    private static boolean isMissing(KeyConfig key) {
        return key == null || !StringUtils.hasText(key.getValue());
    }

    /** With the flag off a compromised key still loads, but is logged so that we see where it remains. */
    private <K> K refuseCompromised(K key, Predicate<K> compromised, String name) {
        if (!compromised.test(key)) {
            return key;
        }
        String message = "The JWT " + name
                + " is the compromised key once committed to the repositories: configure a new key pair";
        if (strictSecrets) {
            throw new IllegalStateException(message);
        }
        log.warn(message);
        return key;
    }

    private RSAPrivateKey parsePrivateKey() {
        String privateKeyPEM = privateKey.getValue()
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");

        try {
            byte[] encoded = Base64.getDecoder().decode(privateKeyPEM);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            return (RSAPrivateKey) keyFactory.generatePrivate(new PKCS8EncodedKeySpec(encoded));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot parse the JWT private key", e);
        }
    }

}
