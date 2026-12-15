package com.openframe.authz.service.auth;

import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.oauth.MongoRegisteredClient;
import com.openframe.data.document.tenant.TenantServiceClient;
import com.openframe.data.repository.oauth.RegisteredClientMongoRepository;
import com.openframe.data.repository.tenant.TenantServiceClientRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

import static com.openframe.core.crypto.service.SecretPurpose.INTERNAL_SERVICE_CLIENT_SECRET;
import static java.util.UUID.randomUUID;

/**
 * The OAuth client a tenant's services trade for a short-lived internal-api service token (client_credentials). A
 * tenant gets one before its first Cloud KMS signing key: from then on no private key exists outside KMS, so the
 * tenant can no longer sign those tokens itself. The secret is stored encrypted under the tenant's key for the tenant
 * to read, and as a hash in the registered client.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantServiceClients {

    public static final Duration SERVICE_TOKEN_TTL = Duration.ofMinutes(5);

    private static final String CLIENT_ID_PREFIX = "tenant-service-";
    private static final int SECRET_BYTES = 32;

    private final TenantServiceClientRepository serviceClients;
    private final RegisteredClientMongoRepository registeredClients;
    private final EncryptionService encryptionService;
    private final PasswordEncoder passwordEncoder;
    private final SecureRandom random = new SecureRandom();

    public static String clientId(String tenantId) {
        return CLIENT_ID_PREFIX + tenantId;
    }

    /** Creates the tenant's service client unless it has one; also repairs a registration lost halfway. */
    public void ensure(String tenantId) {
        TenantServiceClient client = serviceClients.findByTenantId(tenantId).orElseGet(() -> create(tenantId));
        if (registeredClients.findByClientId(client.getClientId()).isEmpty()) {
            register(client);
        }
    }

    private TenantServiceClient create(String tenantId) {
        String secretEncrypted = encryptionService.encrypt(newSecret(), context(tenantId));
        TenantServiceClient client = TenantServiceClient.builder()
                .id(randomUUID().toString())
                .tenantId(tenantId)
                .clientId(clientId(tenantId))
                .secretEncrypted(secretEncrypted)
                .build();
        try {
            TenantServiceClient created = serviceClients.insert(client);
            log.info("Created the internal service client of tenantId='{}'", tenantId);
            return created;
        } catch (DuplicateKeyException e) {
            log.debug("Internal service client of tenantId='{}' was created concurrently", tenantId);
            return serviceClients.findByTenantId(tenantId).orElseThrow(() -> e);
        }
    }

    private void register(TenantServiceClient client) {
        String secret = encryptionService.decrypt(client.getSecretEncrypted(), context(client.getTenantId()));
        MongoRegisteredClient registered = MongoRegisteredClient.builder()
                .id(client.getId())
                .tenantId(client.getTenantId())
                .clientId(client.getClientId())
                .clientSecret(passwordEncoder.encode(secret))
                .authenticationMethods(Set.of(ClientAuthenticationMethod.CLIENT_SECRET_BASIC.getValue()))
                .grantTypes(Set.of(AuthorizationGrantType.CLIENT_CREDENTIALS.getValue()))
                .redirectUris(Set.of())
                .scopes(Set.of())
                .accessTokenTtlSeconds(SERVICE_TOKEN_TTL.toSeconds())
                .refreshTokenTtlSeconds(SERVICE_TOKEN_TTL.toSeconds())
                .build();
        registeredClients.save(registered);
        log.info("Registered the internal service client of tenantId='{}'", client.getTenantId());
    }

    private String newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static EncryptionContext context(String tenantId) {
        return EncryptionContext.forTenant(tenantId, INTERNAL_SERVICE_CLIENT_SECRET);
    }
}
