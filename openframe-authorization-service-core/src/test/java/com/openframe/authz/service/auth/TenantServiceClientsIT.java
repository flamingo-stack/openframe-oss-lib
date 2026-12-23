package com.openframe.authz.service.auth;

import com.mongodb.client.MongoClients;
import com.mongodb.client.model.IndexOptions;
import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.crypto.service.SecretPurpose;
import com.openframe.core.exception.EncryptionException;
import com.openframe.data.document.oauth.MongoRegisteredClient;
import com.openframe.data.document.tenant.TenantServiceClient;
import com.openframe.data.repository.oauth.RegisteredClientMongoRepository;
import com.openframe.data.repository.tenant.TenantServiceClientRepository;
import org.bson.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The internal service client a tenant gets before its first Cloud KMS signing key (CU-86afmtvhg review, finding 1). */
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TenantServiceClientsIT {

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7"));
    private static MongoTemplate mongo;
    private static TenantServiceClientRepository serviceClientRepository;
    private static RegisteredClientMongoRepository registeredClientRepository;

    private final EncryptionService encryption =
            EncryptionService.withKms(new FakeKmsClient(), "fake-kms://tenant-{tenantId}", true, null, null);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final TenantServiceClients clients =
            new TenantServiceClients(serviceClientRepository, registeredClientRepository, encryption, passwordEncoder);

    @BeforeAll
    static void connect() {
        mongo = new MongoTemplate(MongoClients.create(MONGO.getConnectionString()), "service_clients_it");
        MongoRepositoryFactory factory = new MongoRepositoryFactory(mongo);
        serviceClientRepository = factory.getRepository(TenantServiceClientRepository.class);
        registeredClientRepository = factory.getRepository(RegisteredClientMongoRepository.class);
    }


    @BeforeEach
    void setUp() {
        mongo.dropCollection(TenantServiceClient.class);
        mongo.dropCollection(MongoRegisteredClient.class);
        mongo.getCollection("tenant_service_clients").createIndex(new Document("tenantId", 1),
                new IndexOptions().unique(true).name("tenant_service_clients_tenant_unique"));
    }

    @Test
    void aTenantGetsAClientCredentialsClientWhoseSecretOnlyItsOwnKeyDecrypts() {
        clients.ensure("acme");

        TenantServiceClient stored = serviceClientRepository.findByTenantId("acme").orElseThrow();
        assertThat(stored.getClientId()).isEqualTo("tenant-service-acme");
        String secret = encryption.decrypt(stored.getSecretEncrypted(), context("acme"));
        assertThat(secret).hasSizeGreaterThanOrEqualTo(43);
        assertThat(stored.getSecretEncrypted()).doesNotContain(secret);
        assertThatThrownBy(() -> encryption.decrypt(stored.getSecretEncrypted(), context("other")))
                .isInstanceOf(EncryptionException.class);

        MongoRegisteredClient registered = registeredClientRepository.findByClientId("tenant-service-acme").orElseThrow();
        assertThat(registered.getTenantId()).isEqualTo("acme");
        assertThat(registered.getGrantTypes()).containsExactly("client_credentials");
        assertThat(registered.getAuthenticationMethods()).containsExactly("client_secret_basic");
        assertThat(registered.getRedirectUris()).isEmpty();
        assertThat(registered.getAccessTokenTtlSeconds()).isEqualTo(300);
        assertThat(passwordEncoder.matches(secret, registered.getClientSecret())).isTrue();
    }

    @Test
    void ensuringTwiceKeepsTheFirstSecret() {
        clients.ensure("acme");
        String first = serviceClientRepository.findByTenantId("acme").orElseThrow().getSecretEncrypted();
        String firstHash = registeredClientRepository.findByClientId("tenant-service-acme").orElseThrow().getClientSecret();

        clients.ensure("acme");

        assertThat(serviceClientRepository.findByTenantId("acme").orElseThrow().getSecretEncrypted()).isEqualTo(first);
        assertThat(registeredClientRepository.findByClientId("tenant-service-acme").orElseThrow().getClientSecret())
                .isEqualTo(firstHash);
        assertThat(mongo.count(new org.springframework.data.mongodb.core.query.Query(), MongoRegisteredClient.class))
                .isOne();
    }

    @Test
    void aRegistrationLostHalfwayIsRepairedWithTheStoredSecret() {
        clients.ensure("acme");
        registeredClientRepository.deleteAll();

        clients.ensure("acme");

        TenantServiceClient stored = serviceClientRepository.findByTenantId("acme").orElseThrow();
        String secret = encryption.decrypt(stored.getSecretEncrypted(), context("acme"));
        MongoRegisteredClient registered = registeredClientRepository.findByClientId("tenant-service-acme").orElseThrow();
        assertThat(passwordEncoder.matches(secret, registered.getClientSecret())).isTrue();
    }

    @Test
    void twoPodsEnsuringAtOnceEndWithOneClientAndAMatchingRegistration() throws Exception {
        Callable<Void> pod = () -> {
            new TenantServiceClients(serviceClientRepository, registeredClientRepository, encryption, passwordEncoder)
                    .ensure("acme");
            return null;
        };
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (var future : pool.invokeAll(List.of(pod, pod, pod, pod))) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(serviceClientRepository.count()).isOne();
        String secret = encryption.decrypt(serviceClientRepository.findByTenantId("acme").orElseThrow()
                .getSecretEncrypted(), context("acme"));
        MongoRegisteredClient registered = registeredClientRepository.findByClientId("tenant-service-acme").orElseThrow();
        assertThat(passwordEncoder.matches(secret, registered.getClientSecret())).isTrue();
    }

    private static EncryptionContext context(String tenantId) {
        return EncryptionContext.forTenant(tenantId, SecretPurpose.INTERNAL_SERVICE_CLIENT_SECRET);
    }
}
