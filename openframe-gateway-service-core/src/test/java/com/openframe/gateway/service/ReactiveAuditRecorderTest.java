package com.openframe.gateway.service;

import com.openframe.audit.reactive.AuditCaller;
import com.openframe.audit.reactive.ReactiveAuditEventWriter;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.service.AuditTenantResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Mono;
import reactor.test.publisher.PublisherProbe;
import reactor.util.context.Context;

import java.util.List;

import static com.openframe.data.document.audit.AuditAction.API_KEY_RATE_LIMIT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_TOKEN_FAIL;
import static com.openframe.data.document.audit.AuditActorType.DEVICE;
import static com.openframe.data.document.audit.AuditActorType.END_USER;
import static com.openframe.data.document.audit.AuditActorType.SYSTEM;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReactiveAuditRecorderTest {

    private static final String SUPER_TENANT_ID = "super-tenant";
    private static final String ACTOR_TENANT_ID = "actor-tenant";
    private static final String ROUTED_TENANT_ID = "routed-tenant";
    private static final String USER_ID = "user-1";
    private static final String EMAIL = "anna@acme.com";
    private static final String MACHINE_ID = "machine-1";
    private static final String KEY_ID = "key-1";
    private static final String CLIENT_IP = "203.0.113.24";
    private static final AuditActor SYSTEM_ACTOR = new AuditActor(SYSTEM, null, null, null, List.of(), null, null, null);
    private static final AuditActor USER_ACTOR =
            new AuditActor(USER, USER_ID, null, EMAIL, List.of("ADMIN"), ACTOR_TENANT_ID, null, null);
    private static final ApiKey KEY = ApiKey.builder().keyId(KEY_ID).name("Billing sync").userId(USER_ID).build();
    private static final AuditRequestInfo REQUEST_SOURCE = new AuditRequestInfo(CLIENT_IP, "Chrome", "request-1", null);

    @Mock private AuditTenantResolver tenantResolver;
    @Mock private ReactiveAuditEventWriter writer;

    @Captor private ArgumentCaptor<Mono<AuditCaller>> caller;

    private ReactiveAuditRecorder recorder;

    @BeforeEach
    void setUp() {
        recorder = new ReactiveAuditRecorder(tenantResolver, writer, true);
    }

    @Test
    void callerOf_userToken_findsTheUserAndTheirSignIn() {
        when(tenantResolver.superTenantId()).thenReturn(SUPER_TENANT_ID);

        AuditCaller caller = callerOf(request(), userToken());

        assertThat(caller)
                .extracting(AuditCaller::actor, AuditCaller::requestInfo)
                .containsExactly(USER_ACTOR, REQUEST_SOURCE.withSessionId("session-1"));
    }

    @Test
    void callerOf_tokenAndCheckedApiKey_takesTheToken() {
        when(tenantResolver.superTenantId()).thenReturn(SUPER_TENANT_ID);

        AuditCaller caller = recorder.callerOf(request())
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new JwtAuthenticationToken(userToken())))
                .contextWrite(Context.of(ApiKey.class, KEY))
                .block();

        assertThat(caller.actor()).isEqualTo(USER_ACTOR);
    }

    @Test
    void callerOf_routedTenantHeader_servesTheRoutedTenant() {
        AuditCaller caller = recorder.callerOf(request()).block();

        assertThat(caller.servedTenantId()).isEqualTo(ROUTED_TENANT_ID);
    }

    @Test
    void callerOf_agentToken_findsTheDevice() {
        AuditCaller caller = callerOf(request(), agentToken());

        assertThat(caller.actor())
                .isEqualTo(new AuditActor(DEVICE, MACHINE_ID, null, null, List.of("AGENT"), ACTOR_TENANT_ID, null, null));
    }

    @Test
    void callerOf_agentTokenOnTheChat_findsTheEndUserAtTheDevice() {
        // setup
        ServerHttpRequest request = MockServerHttpRequest.post("/chat/graphql").build();

        // execution
        AuditCaller caller = callerOf(request, agentToken());

        // verifications
        AuditActor endUser =
                new AuditActor(END_USER, MACHINE_ID, null, null, List.of("AGENT"), ACTOR_TENANT_ID, null, null);
        assertThat(caller.actor()).isEqualTo(endUser);
    }

    @Test
    void callerOf_checkedApiKey_findsTheKey() {
        // execution
        AuditCaller caller = recorder.callerOf(request())
                .contextWrite(Context.of(ApiKey.class, KEY))
                .block();

        // verifications
        assertThat(caller)
                .extracting(AuditCaller::actor, AuditCaller::requestInfo)
                .containsExactly(AuditActor.fromApiKey(KEY), REQUEST_SOURCE);
    }

    @Test
    void callerOf_noTokenAndNoApiKey_findsTheSystem() {
        AuditCaller caller = recorder.callerOf(request()).block();

        assertThat(caller.actor()).isEqualTo(SYSTEM_ACTOR);
    }

    @Test
    void callerOf_tenantRoutingOff_servesTheGatewaysOwnTenantWhateverTheHeaderSays() {
        ReactiveAuditRecorder edge = new ReactiveAuditRecorder(tenantResolver, writer, false);
        when(tenantResolver.servedTenantId()).thenReturn("served-tenant");

        AuditCaller caller = edge.callerOf(request()).block();

        assertThat(caller.servedTenantId()).isEqualTo("served-tenant");
    }

    @Test
    void callerOf_noRoutedTenantHeader_servesTheGatewaysOwnTenant() {
        when(tenantResolver.servedTenantId()).thenReturn("served-tenant");

        AuditCaller caller = recorder.callerOf(MockServerHttpRequest.get("/tools/fleet").build()).block();

        assertThat(caller.servedTenantId()).isEqualTo("served-tenant");
    }

    @ParameterizedTest
    @MethodSource("contextsWithoutJwt")
    void callerOf_securityContextWithoutJwt_findsTheSystem(SecurityContext context) {
        AuditCaller caller = recorder.callerOf(request())
                .contextWrite(ReactiveSecurityContextHolder.withSecurityContext(Mono.just(context)))
                .block();

        assertThat(caller.actor()).isEqualTo(SYSTEM_ACTOR);
    }

    @Test
    void recordOnce_tokenRefusedBeforeSignIn_isRecordedForTheTokensUser() {
        // setup
        ServerHttpRequest request = request();
        AuditEntry entry = AuditEntry.builder().action(AUTH_TOKEN_FAIL).outcome(REFUSED).build();
        PublisherProbe<Void> recorded = recordsOnce(entry, "The user is not active");
        when(tenantResolver.superTenantId()).thenReturn(SUPER_TENANT_ID);

        // execution
        recorder.recordOnce(entry, request, userToken(), "The user is not active").block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
        AuditCaller expected = new AuditCaller(USER_ACTOR, REQUEST_SOURCE.withSessionId("session-1"), ROUTED_TENANT_ID);
        assertThat(caller.getValue().block()).isEqualTo(expected);
    }

    @Test
    void recordOnce_actorGiven_isRecordedForThatActorWithoutASession() {
        // setup
        ServerHttpRequest request = request();
        AuditEntry entry = AuditEntry.builder().action(API_KEY_RATE_LIMIT_REFUSE).outcome(REFUSED).build();
        AuditActor key = AuditActor.fromApiKey(KEY);
        PublisherProbe<Void> recorded = recordsOnce(entry, "minute");

        // execution
        recorder.recordOnce(entry, request, key, "minute").block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
        assertThat(caller.getValue().block()).isEqualTo(new AuditCaller(key, REQUEST_SOURCE, ROUTED_TENANT_ID));
    }

    private AuditCaller callerOf(ServerHttpRequest request, Jwt token) {
        return recorder.callerOf(request)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new JwtAuthenticationToken(token)))
                .block();
    }

    private PublisherProbe<Void> recordsOnce(AuditEntry entry, String key) {
        PublisherProbe<Void> recorded = PublisherProbe.empty();
        when(writer.writeOnce(eq(entry), caller.capture(), eq(key))).thenReturn(recorded.mono());
        return recorded;
    }

    private static List<SecurityContext> contextsWithoutJwt() {
        return List.of(new SecurityContextImpl(), new SecurityContextImpl(new AnonymousAuthenticationToken("key",
                "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"))));
    }

    private static ServerHttpRequest request() {
        return MockServerHttpRequest.get("/tools/fleet")
                .header("X-Client-Ip", CLIENT_IP)
                .header("User-Agent", "Chrome")
                .header("X-Request-Id", "request-1")
                .header("X-Tenant-Id", ROUTED_TENANT_ID)
                .build();
    }

    private static Jwt userToken() {
        return Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(EMAIL)
                .claim("userId", USER_ID)
                .claim("roles", List.of("ADMIN"))
                .claim("tenant_id", ACTOR_TENANT_ID)
                .claim("sid", "session-1")
                .build();
    }

    private static Jwt agentToken() {
        return Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("agent-client-1")
                .claim("roles", List.of("AGENT"))
                .claim("tenant_id", ACTOR_TENANT_ID)
                .claim("machine_id", MACHINE_ID)
                .build();
    }
}
