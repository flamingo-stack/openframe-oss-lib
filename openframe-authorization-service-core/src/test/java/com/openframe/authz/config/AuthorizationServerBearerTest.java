package com.openframe.authz.config;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.authz.config.tenant.TenantContextFilter;
import com.openframe.authz.keys.signing.SigningKey;
import com.openframe.authz.keys.signing.TenantSigningKeys;
import com.openframe.authz.service.user.UserService;
import com.openframe.authz.support.TestTokens;
import com.openframe.authz.util.AuthUserPrincipals;
import com.openframe.data.document.auth.AuthUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.UriComponentsBuilder;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.openframe.data.document.user.UserRole.ADMIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.when;
import static org.springframework.security.core.authority.FactorGrantedAuthority.PASSWORD_AUTHORITY;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * An access token is not a sign-in. Accepted as one on the authorize endpoint of the production
 * {@link AuthorizationServerConfig#authorizationServerSecurityFilterChain}, it would buy an authorization code and
 * with it a refresh token, so a leaked token of a few minutes would become a session of its own. The tokens here are
 * the ones the chain itself issues.
 */
@SpringJUnitWebConfig(AuthorizationServerBearerTest.Wiring.class)
class AuthorizationServerBearerTest {

    private static final String TENANT = "acme";
    private static final String AUTHORIZE = "/acme/oauth2/authorize";
    private static final String USERINFO = "/acme/userinfo";
    private static final String TOKEN_OWNER = "owner@acme.test";
    private static final String OTHER_USER = "tech@acme.test";
    private static final String CLIENT_ID = "gateway";
    private static final String CLIENT_SECRET = "gateway-secret";
    private static final String CALLBACK = "https://app.example/oauth/callback";
    private static final String CODE_VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    private static final String CODE_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
    private static final String BROWSER_PAGE = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private TenantSigningKeys tenantSigningKeys;
    @Autowired
    private RegisteredClientRepository registeredClientRepository;
    @Autowired
    private OAuth2AuthorizationService authorizationService;
    @Autowired
    private UserService userService;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private RegisteredClient client;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        KeyPair pair = TestTokens.rsaKeyPair();
        when(tenantSigningKeys.signingKey(TENANT)).thenReturn(new RsaSigningKey(pair));
        when(tenantSigningKeys.publishedKeys(TENANT)).thenReturn(new JWKSet(
                new RSAKey.Builder(TestTokens.publicKey(pair)).keyID(RsaSigningKey.KID).build()));
        client = RegisteredClient.withId(CLIENT_ID)
                .clientId(CLIENT_ID)
                .clientSecret(passwordEncoder.encode(CLIENT_SECRET))
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .redirectUri(CALLBACK)
                .scope("openid")
                .clientSettings(ClientSettings.builder().requireProofKey(true).build())
                .build();
        when(registeredClientRepository.findByClientId(CLIENT_ID)).thenReturn(client);
        List.of(TOKEN_OWNER, OTHER_USER).forEach(email ->
                when(userService.findActiveByEmailAndTenant(email, TENANT)).thenReturn(Optional.of(user(email))));
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new TenantContextFilter())
                .apply(springSecurity())
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    @DisplayName("Given a signed-in session, when it opens the authorize endpoint, then it gets a code the token endpoint exchanges for tokens")
    void signedInSession_getsCodeAndTokens(String method) throws Exception {
        MockHttpServletResponse response = perform(authorize(method).session(signedIn(TOKEN_OWNER)));

        String tokens = exchange(codeIn(response));
        assertThat(JsonPath.<String>read(tokens, "$.access_token")).isNotBlank();
        assertThat(JsonPath.<String>read(tokens, "$.refresh_token")).isNotBlank();
    }

    @ParameterizedTest
    @MethodSource("authorizeRequestsWithoutSignIn")
    @DisplayName("Given an issued access token and no sign-in, when it is sent as a Bearer to the authorize endpoint, then it gets no code")
    void accessTokenAsBearer_getsNoCode(MockHttpServletRequestBuilder authorize) throws Exception {
        MockHttpServletResponse response = perform(authorize.header("Authorization", "Bearer " + accessToken()));

        assertThat(codeIn(response)).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    @DisplayName("Given an issued access token and no sign-in, when a browser sends it to the authorize endpoint, then it is asked to sign in")
    void accessTokenAsBearerFromBrowser_isSentToSignIn(String method) throws Exception {
        MockHttpServletResponse response = perform(authorize(method)
                .header("Authorization", "Bearer " + accessToken())
                .header("Accept", BROWSER_PAGE));

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getRedirectedUrl()).doesNotStartWith(CALLBACK).endsWith("/login");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    @DisplayName("Given a pushed authorization request, when an issued access token is sent as a Bearer with its request_uri, then it gets no code")
    void accessTokenAsBearerWithPushedRequest_getsNoCode(String method) throws Exception {
        String accessToken = accessToken();

        MockHttpServletResponse response = perform(
                authorize(method, Map.of("client_id", CLIENT_ID, "request_uri", pushedRequestUri()))
                        .header("Authorization", "Bearer " + accessToken));

        assertThat(codeIn(response)).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    @DisplayName("Given a signed-in session, when another user's access token comes along as a Bearer, then the code belongs to the session's user")
    void accessTokenBesideAnotherUsersSession_codeBelongsToTheSession(String method) throws Exception {
        MockHttpServletResponse response = perform(authorize(method)
                .session(signedIn(OTHER_USER))
                .header("Authorization", "Bearer " + accessToken()));

        String issued = JsonPath.read(exchange(codeIn(response)), "$.access_token");
        assertThat(subjectAtUserinfo("GET", issued)).isEqualTo(OTHER_USER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    @DisplayName("Given an issued access token, when it is sent as a Bearer to userinfo, then it names its user")
    void accessTokenAsBearer_isAcceptedByUserinfo(String method) throws Exception {
        assertThat(subjectAtUserinfo(method, accessToken())).isEqualTo(TOKEN_OWNER);
    }

    @Test
    @DisplayName("Given a token this server did not issue, when it is sent as a Bearer to userinfo, then it is refused as invalid")
    void foreignTokenAsBearer_isRefusedByUserinfo() throws Exception {
        String foreign = TestTokens.idToken(TestTokens.rsaKeyPair(), "https://other.example", CLIENT_ID, TOKEN_OWNER, Map.of());

        MockHttpServletResponse response = perform(request(HttpMethod.GET, USERINFO).header("Authorization", "Bearer " + foreign));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).startsWith("Bearer").contains("invalid_token");
    }

    private static Stream<Arguments> authorizeRequestsWithoutSignIn() {
        return Stream.of("GET", "POST").flatMap(method -> Stream.of(
                arguments(named(method + " without a session", authorize(method))),
                arguments(named(method + " with a session", authorize(method).session(new MockHttpSession())))));
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder authorize(String method) {
        return authorize(method, Map.of(
                "response_type", "code",
                "client_id", CLIENT_ID,
                "scope", "openid",
                "redirect_uri", CALLBACK,
                "code_challenge", CODE_CHALLENGE,
                "code_challenge_method", "S256"));
    }

    private static MockHttpServletRequestBuilder authorize(String method, Map<String, String> parameters) {
        MockHttpServletRequestBuilder request = request(HttpMethod.valueOf(method), AUTHORIZE);
        if ("GET".equals(method)) {
            parameters.forEach(request::queryParam);
        } else {
            parameters.forEach(request::param);
        }
        return request;
    }

    private static String codeIn(MockHttpServletResponse response) {
        String location = response.getRedirectedUrl();
        return location == null ? null
                : UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("code");
    }

    private String exchange(String code) throws Exception {
        MockHttpServletResponse response = perform(post("/acme/oauth2/token")
                .with(httpBasic(CLIENT_ID, CLIENT_SECRET))
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("redirect_uri", CALLBACK)
                .param("code_verifier", CODE_VERIFIER));
        assertThat(response.getStatus()).isEqualTo(200);
        return response.getContentAsString();
    }

    /** Issued to {@link #TOKEN_OWNER} by the chain under test, from a signed-in session. */
    private String accessToken() throws Exception {
        MockHttpServletResponse response = perform(authorize("GET").session(signedIn(TOKEN_OWNER)));
        return JsonPath.read(exchange(codeIn(response)), "$.access_token");
    }

    private String subjectAtUserinfo(String method, String accessToken) throws Exception {
        MockHttpServletResponse response = perform(request(HttpMethod.valueOf(method), USERINFO)
                .header("Authorization", "Bearer " + accessToken));
        assertThat(response.getStatus()).isEqualTo(200);
        return JsonPath.read(response.getContentAsString(), "$.sub");
    }

    /**
     * Stores what Spring's pushed authorization request endpoint stores. That endpoint is off here, but a request_uri
     * takes a different way through the authorize endpoint: Spring reads its caller after the Bearer filter has run.
     */
    private String pushedRequestUri() {
        String state = "pushed___" + Instant.now().plusSeconds(300).toEpochMilli();
        OAuth2AuthorizationRequest pushed = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("http://localhost" + AUTHORIZE)
                .clientId(CLIENT_ID)
                .redirectUri(CALLBACK)
                .scope("openid")
                .additionalParameters(Map.of("code_challenge", CODE_CHALLENGE, "code_challenge_method", "S256"))
                .build();
        authorizationService.save(OAuth2Authorization.withRegisteredClient(client)
                .principalName(CLIENT_ID)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .attribute(OAuth2AuthorizationRequest.class.getName(), pushed)
                .attribute("state", state)
                .build());
        return "urn:ietf:params:oauth:request_uri:" + state;
    }

    /** As the password form leaves it: with the password factor, whose time becomes the ID token's auth_time. */
    private static MockHttpSession signedIn(String email) {
        UserDetails principal = AuthUserPrincipals.userDetails(user(email));
        List<GrantedAuthority> authorities = new ArrayList<>(principal.getAuthorities());
        authorities.add(FactorGrantedAuthority.fromAuthority(PASSWORD_AUTHORITY));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities)));
        return session;
    }

    private static AuthUser user(String email) {
        return AuthUser.builder().id("id-" + email).email(email).tenantId(TENANT).passwordHash("hash")
                .roles(List.of(ADMIN)).build();
    }

    private record RsaSigningKey(KeyPair pair) implements SigningKey {

        private static final String KID = "kid-test";

        @Override
        public String kid() {
            return KID;
        }

        @Override
        public byte[] sign(byte[] signingInput) {
            try {
                Signature rsa = Signature.getInstance("SHA256withRSA");
                rsa.initSign(pair.getPrivate());
                rsa.update(signingInput);
                return rsa.sign();
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Configuration
    @Import(AuthorizationServerSessionTest.Wiring.class)
    static class Wiring {

        @Bean
        OAuth2AuthorizationService authorizationService() {
            return new InMemoryOAuth2AuthorizationService();
        }
    }
}
