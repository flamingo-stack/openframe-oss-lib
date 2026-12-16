package com.openframe.authz.keys.signing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.IndexOptions;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.authz.config.AuthorizationServerConfig;
import com.openframe.authz.config.tenant.TenantContextFilter;
import com.openframe.authz.keys.KeyGeneratorProperties;
import com.openframe.authz.keys.RsaAuthenticationKeyPairGenerator;
import com.openframe.authz.repository.MongoRegisteredClientRepository;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.service.auth.TenantServiceClients;
import com.openframe.authz.service.auth.strategy.SsoProviderRegistry;
import com.openframe.authz.service.ratelimit.LoginAttemptLimiter;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.sso.SignupTicketService;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.sso.SsoOidcUserService;
import com.openframe.authz.service.sso.apple.AppleAuthorizationCodeClient;
import com.openframe.authz.service.sso.apple.AppleNativeTokenVerifier;
import com.openframe.authz.service.sso.apple.AppleTokenService;
import com.openframe.authz.service.tenant.TenantService;
import com.openframe.authz.service.user.UserService;
import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.crypto.service.SecretPurpose;
import com.openframe.data.document.oauth.MongoRegisteredClient;
import com.openframe.data.document.tenant.TenantKey;
import com.openframe.data.document.tenant.TenantServiceClient;
import com.openframe.data.repository.oauth.RegisteredClientMongoRepository;
import com.openframe.data.repository.tenant.TenantServiceClientRepository;
import org.bson.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A tenant service's internal-api token end to end: the production authorization server chain, the service client
 * as {@link TenantServiceClients} stores it in Mongo, and the tenant's current key, local or in Cloud KMS.
 */
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
@SpringJUnitWebConfig(ServiceTokenEndpointIT.Wiring.class)
class ServiceTokenEndpointIT {

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7"));
    private static final String TEMPLATE = "projects/p/locations/l/keyRings/signing/cryptoKeys/{tenantId}";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static MongoTemplate mongo;
    private static TenantServiceClientRepository serviceClientRepository;
    private static RegisteredClientMongoRepository registeredClients;

    private final EncryptionService encryption =
            EncryptionService.withKms(new FakeKmsClient(), "fake-kms://tenant-{tenantId}", true, null, null);
    private final FakeKmsSigningClient kms = new FakeKmsSigningClient();

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private TenantSigningKeys tenantSigningKeys;
    @Autowired
    private TenantService tenantService;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private TenantServiceClients serviceClients;
    private MockMvc mvc;

    @BeforeAll
    static void connect() {
        mongo = new MongoTemplate(MongoClients.create(MONGO.getConnectionString()), "service_token_it");
        MongoRepositoryFactory factory = new MongoRepositoryFactory(mongo);
        serviceClientRepository = factory.getRepository(TenantServiceClientRepository.class);
        registeredClients = factory.getRepository(RegisteredClientMongoRepository.class);
    }

    @BeforeEach
    void setUp() {
        mongo.dropCollection(TenantKey.class);
        mongo.dropCollection(TenantServiceClient.class);
        mongo.dropCollection(MongoRegisteredClient.class);
        mongo.getCollection("tenant_keys").createIndex(new Document("tenantId", 1).append("active", 1),
                new IndexOptions().unique(true).partialFilterExpression(new Document("active", true)));
        mongo.getCollection("tenant_service_clients").createIndex(new Document("tenantId", 1),
                new IndexOptions().unique(true));
        when(tenantService.exists(anyString())).thenReturn(true);
        serviceClients = new TenantServiceClients(serviceClientRepository, registeredClients, encryption,
                passwordEncoder);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new TenantContextFilter())
                .apply(springSecurity())
                .build();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theTenantsServiceClientGetsAFiveMinuteServiceTokenSignedWithAPublishedKey(boolean kmsSigning) throws Exception {
        signWith(kmsSigning);
        serviceClients.ensure("acme");

        MvcResult result = mvc.perform(tokenRequest("acme", "tenant-service-acme", secretOf("acme"))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        assertThat(body.get("expires_in").asLong()).isBetween(295L, 300L);
        Jwt token = verifiedWithJwks("acme", body.get("access_token").asText());
        assertThat(token.getClaimAsString("tenant_id")).isEqualTo("acme");
        assertThat(token.getClaimAsString("token_use")).isEqualTo("internal-service");
        assertThat(token.getSubject()).isEqualTo("tenant-service-acme");
        assertThat(Duration.between(token.getIssuedAt(), token.getExpiresAt())).isEqualTo(Duration.ofMinutes(5));
        TenantKey active = mongo.findOne(new Query(), TenantKey.class);
        assertThat(token.getHeaders()).containsEntry("kid", active.getKeyId());
        if (kmsSigning) {
            assertThat(active.getKmsKeyVersion()).isNotNull();
            assertThat(active.getPrivateEncrypted()).isNull();
            assertThat(kms.signedWith).containsExactly(active.getKmsKeyVersion());
        } else {
            assertThat(active.getKmsKeyVersion()).isNull();
            assertThat(kms.signedWith).isEmpty();
        }
    }

    @Test
    void theFirstKmsKeyOfATenantComesWithItsServiceClient() throws Exception {
        signWith(true);
        tenantSigningKeys.signingKey("acme");

        MvcResult result = mvc.perform(tokenRequest("acme", "tenant-service-acme", secretOf("acme"))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void aTenantsServiceClientGetsNoTokenOnAnotherTenantsEndpoint() throws Exception {
        signWith(true);
        serviceClients.ensure("acme");
        serviceClients.ensure("globex");

        MvcResult result = mvc.perform(tokenRequest("globex", "tenant-service-acme", secretOf("acme"))).andReturn();

        assertThat(result.getResponse().getStatus()).isBetween(400, 401);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("access_token");
        assertThat(kms.signedWith).isEmpty();
    }

    @Test
    void aWrongSecretGetsNoToken() throws Exception {
        signWith(false);
        serviceClients.ensure("acme");

        MvcResult result = mvc.perform(tokenRequest("acme", "tenant-service-acme", "not-the-secret")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("access_token");
    }

    private void signWith(boolean kmsSigning) {
        SigningProperties properties = new SigningProperties();
        if (kmsSigning) {
            properties.getKms().setEnabled(true);
            properties.setKmsKeyTemplate(TEMPLATE);
        }
        KeyGeneratorProperties generatorProperties = new KeyGeneratorProperties();
        generatorProperties.setSecureRandomAlgorithm("SHA1PRNG");
        LocalSigningKeys local = new LocalSigningKeys(encryption, new RsaAuthenticationKeyPairGenerator(generatorProperties));
        TenantSigningKeys real = new TenantSigningKeys(mongo, local, kmsSigning ? kms : KmsSigningClient.UNAVAILABLE,
                properties, tenantService, serviceClients, Clock.systemUTC());
        doAnswer(call -> real.signingKey(call.getArgument(0))).when(tenantSigningKeys).signingKey(anyString());
        doAnswer(call -> real.publishedKeys(call.getArgument(0))).when(tenantSigningKeys).publishedKeys(anyString());
    }

    private String secretOf(String tenantId) {
        TenantServiceClient stored = serviceClientRepository.findByTenantId(tenantId).orElseThrow();
        return encryption.decrypt(stored.getSecretEncrypted(),
                EncryptionContext.forTenant(tenantId, SecretPurpose.INTERNAL_SERVICE_CLIENT_SECRET));
    }

    private static RequestBuilder tokenRequest(String tenantId, String clientId,
                                                                                     String secret) {
        return post("/" + tenantId + "/oauth2/token")
                .accept(MediaType.APPLICATION_JSON)
                .with(httpBasic(clientId, secret))
                .param("grant_type", "client_credentials");
    }

    private Jwt verifiedWithJwks(String tenantId, String token) throws Exception {
        String jwks = mvc.perform(get("/" + tenantId + "/oauth2/jwks")).andReturn().getResponse().getContentAsString();
        String kid = SignedJWT.parse(token).getHeader().getKeyID();
        RSAPublicKey key = ((RSAKey) JWKSet.parse(jwks).getKeyByKeyId(kid)).toRSAPublicKey();
        return NimbusJwtDecoder.withPublicKey(key).build().decode(token);
    }

    @Configuration
    @EnableWebMvc
    @Import(AuthorizationServerConfig.class)
    static class Wiring {

        @Bean TenantSigningKeys tenantSigningKeys() { return mock(TenantSigningKeys.class); }
        @Bean RegisteredClientRepository registeredClientRepository() {
            return new MongoRegisteredClientRepository(registeredClients);
        }
        @Bean OAuth2AuthorizationService authorizationService() { return mock(OAuth2AuthorizationService.class); }
        @Bean SsoProviderRegistry ssoProviderRegistry() { return mock(SsoProviderRegistry.class); }
        @Bean AppleNativeTokenVerifier appleNativeTokenVerifier() { return mock(AppleNativeTokenVerifier.class); }
        @Bean AppleAuthorizationCodeClient appleAuthorizationCodeClient() { return mock(AppleAuthorizationCodeClient.class); }
        @Bean AppleTokenService appleTokenService() { return mock(AppleTokenService.class); }
        @Bean SignupTicketService signupTicketService() { return mock(SignupTicketService.class); }
        @Bean SsoIdentityService ssoIdentityService() { return mock(SsoIdentityService.class); }
        @Bean SsoOidcUserService ssoOidcUserService() { return mock(SsoOidcUserService.class); }
        @Bean UserService userService() { return mock(UserService.class); }
        @Bean TenantService tenantService() { return mock(TenantService.class); }
        @Bean SSOConfigService ssoConfigService() { return mock(SSOConfigService.class); }
        @Bean LoginAttemptLimiter loginAttemptLimiter() { return mock(LoginAttemptLimiter.class); }
        @Bean AuthAudit authAudit() { return mock(AuthAudit.class); }
    }
}
