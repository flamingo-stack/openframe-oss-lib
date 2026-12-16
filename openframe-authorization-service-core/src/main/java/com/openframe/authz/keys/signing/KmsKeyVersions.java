package com.openframe.authz.keys.signing;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.authz.keys.PemUtil;
import com.openframe.authz.service.auth.TenantServiceClients;
import com.openframe.data.document.tenant.TenantKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Clock;
import java.time.Instant;

import static java.util.UUID.randomUUID;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/** Cloud KMS versions behind a tenant's signing keys: created for a new key, disabled once nothing verifies with them. */
@Slf4j
class KmsKeyVersions {

    private static final String ID = "_id";
    private static final String TENANT_ID = "tenantId";
    private static final String ACTIVE = "active";
    private static final String PENDING = "pending";
    private static final String RETIRED_AT = "retiredAt";
    private static final String KMS_KEY_VERSION = "kmsKeyVersion";
    private static final String KMS_DISABLED_AT = "kmsDisabledAt";

    private final MongoTemplate mongo;
    private final KmsSigningClient kms;
    private final SigningProperties properties;
    private final TenantServiceClients serviceClients;
    private final Clock clock;
    private final SigningKeyTemplate template;

    KmsKeyVersions(MongoTemplate mongo, KmsSigningClient kms, SigningProperties properties,
                   TenantServiceClients serviceClients, Clock clock) {
        this.mongo = mongo;
        this.kms = kms;
        this.properties = properties;
        this.serviceClients = serviceClients;
        this.clock = clock;
        this.template = properties.getKms().isEnabled() ? new SigningKeyTemplate(properties.getKmsKeyTemplate()) : null;
    }

    /** A key on a new version; the tenant gets its service client first, since it cannot sign service tokens after. */
    TenantKey newKey(String tenantId) {
        serviceClients.ensure(tenantId);
        disableRetiredVersions(tenantId);
        String version = kms.createVersion(template.keyName(tenantId));
        String publicPem;
        try {
            publicPem = kms.publicKeyPem(version);
        } catch (RuntimeException e) {
            disableQuietly(version, tenantId);
            throw e;
        }
        TenantKey key = new TenantKey();
        key.setId(randomUUID().toString());
        key.setTenantId(tenantId);
        key.setKeyId(thumbprint(publicPem));
        key.setPublicPem(publicPem);
        key.setKmsKeyVersion(version);
        return key;
    }

    SigningKey signingKey(TenantKey key) {
        return new KmsSigningKey(key.getTenantId(), key.getKeyId(), key.getKmsKeyVersion(), kms);
    }

    /** Disables the version of a key nothing stored; false when it is not a KMS key or KMS refused. */
    boolean disableQuietly(TenantKey key) {
        return isKms(key) && disableQuietly(key.getKmsKeyVersion(), key.getTenantId());
    }

    // Versions of revoked keys and of rotated keys past their grace no longer sign or verify anything
    private void disableRetiredVersions(String tenantId) {
        Instant now = clock.instant();
        Criteria retired = new Criteria().orOperator(where(RETIRED_AT).is(null),
                where(RETIRED_AT).lte(now.minus(properties.getRetiredKeyGrace())));
        Criteria stillEnabled = new Criteria().andOperator(where(TENANT_ID).is(tenantId), where(ACTIVE).is(false),
                where(PENDING).ne(true), where(KMS_KEY_VERSION).ne(null), where(KMS_DISABLED_AT).is(null), retired);
        for (TenantKey key : mongo.find(query(stillEnabled), TenantKey.class)) {
            if (disableQuietly(key)) {
                mongo.updateFirst(query(where(ID).is(key.getId())), new Update().set(KMS_DISABLED_AT, now),
                        TenantKey.class);
            }
        }
    }

    private boolean disableQuietly(String version, String tenantId) {
        try {
            kms.disableVersion(version);
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not disable Cloud KMS version '{}' of tenantId='{}'", version, tenantId, e);
            return false;
        }
    }

    static boolean isKms(TenantKey key) {
        return key.getKmsKeyVersion() != null;
    }

    private static String thumbprint(String publicPem) {
        try {
            return new RSAKey.Builder(PemUtil.parsePublicKey(publicPem)).build().computeThumbprint().toString();
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot compute the kid of a Cloud KMS public key", e);
        }
    }
}
