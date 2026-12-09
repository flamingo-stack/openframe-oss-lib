package com.openframe.authz.keys.signing;

import com.openframe.authz.keys.AuthenticationKeyPair;
import com.openframe.authz.keys.AuthenticationKeyPairGenerator;
import com.openframe.authz.keys.PemUtil;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.tenant.TenantKey;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;

import static com.openframe.core.crypto.service.SecretPurpose.TENANT_SIGNING_KEY;
import static java.util.UUID.randomUUID;

/** Signing keys generated here and stored encrypted, used while KMS signing is off. */
@Component
@RequiredArgsConstructor
public class LocalSigningKeys {

    private static final String RS256 = "SHA256withRSA";

    private final EncryptionService encryptionService;
    private final AuthenticationKeyPairGenerator keyPairGenerator;

    /** A new key for the tenant, not stored yet. */
    TenantKey newKey(String tenantId) {
        AuthenticationKeyPair pair = keyPairGenerator.generate();
        TenantKey doc = new TenantKey();
        doc.setId(randomUUID().toString());
        doc.setTenantId(tenantId);
        doc.setKeyId(pair.kid());
        doc.setPublicPem(pair.publicPem());
        doc.setPrivateEncrypted(encryptionService.encrypt(pair.privatePem(), context(tenantId)));
        return doc;
    }

    SigningKey signingKey(TenantKey doc) {
        String privatePem = encryptionService.decrypt(doc.getPrivateEncrypted(), context(doc.getTenantId()));
        RSAPrivateKey privateKey = PemUtil.parsePrivateKey(privatePem);
        String kid = doc.getKeyId();
        return new SigningKey() {
            @Override
            public String kid() {
                return kid;
            }

            @Override
            public byte[] sign(byte[] signingInput) {
                try {
                    Signature rsa = Signature.getInstance(RS256);
                    rsa.initSign(privateKey);
                    rsa.update(signingInput);
                    return rsa.sign();
                } catch (GeneralSecurityException e) {
                    throw new IllegalStateException("Local signing failed for kid " + kid, e);
                }
            }
        };
    }

    private static EncryptionContext context(String tenantId) {
        return EncryptionContext.forTenant(tenantId, TENANT_SIGNING_KEY);
    }
}
