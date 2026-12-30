package com.openframe.gateway.service;

import com.openframe.audit.reactive.AuditCaller;
import com.openframe.audit.reactive.ReactiveAuditEventWriter;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.service.AuditTenantResolver;
import com.openframe.gateway.tenant.TenantRoutingHeaders;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

import java.util.List;

import static com.openframe.data.model.audit.AuditConstants.SESSION_CLAIM;
import static com.openframe.gateway.security.PathConstants.CHAT_PREFIX;

@Service
@RequiredArgsConstructor
public class ReactiveAuditRecorder {

    private final AuditTenantResolver tenantResolver;
    private final ReactiveAuditEventWriter writer;
    @Value("${openframe.gateway.tenant-routing.enabled:false}")
    private final boolean tenantRoutingEnabled;

    public boolean isEnabled() {
        return writer.isEnabled();
    }

    /** Stores one audit event with the actor, IP address, session and tenant of the request */
    public Mono<Void> record(AuditEntry entry, ServerHttpRequest request) {
        return writer.write(Mono.just(List.of(entry)), callerOf(request));
    }

    /** The same for several events that still have to be read, for example the devices of a Fleet call */
    public Mono<Void> recordAll(Mono<List<AuditEntry>> entries, ServerHttpRequest request) {
        return writer.write(entries, callerOf(request));
    }

    /** Stores the audit event only if this actor had none with the same action, outcome and key in the last hour */
    public Mono<Void> recordOnce(AuditEntry entry, ServerHttpRequest request, String key) {
        return writer.writeOnce(entry, callerOf(request), key);
    }

    /** The same for a refused JWT: Spring Security does not keep it, so it is passed in as a parameter */
    public Mono<Void> recordOnce(AuditEntry entry, ServerHttpRequest request, Jwt jwt, String key) {
        return writer.writeOnce(entry, Mono.fromSupplier(() -> callerFromToken(jwt, request)), key);
    }

    /** The same with a given actor, for example an API key over its rate limit */
    public Mono<Void> recordOnce(AuditEntry entry, ServerHttpRequest request, AuditActor actor, String key) {
        return writer.writeOnce(entry, Mono.fromSupplier(() -> newCaller(actor, null, request)), key);
    }

    /** Like {@code recordOnce}, but the first event in the hour reads and stores these entries, not the given one */
    public Mono<Void> recordAllOnce(AuditEntry entry, ServerHttpRequest request, String key,
                                    Mono<List<AuditEntry>> entriesToStore) {
        return writer.writeAllOnce(entry, callerOf(request), key, entriesToStore);
    }

    /** The caller of a request: the actor plus the IP address, session and tenant */
    Mono<AuditCaller> callerOf(ServerHttpRequest request) {
        return currentJwt()
                .map(jwt -> callerFromToken(jwt, request))
                .switchIfEmpty(callerWithoutToken(request));
    }

    /** The JWT of the signed-in user or device. Empty when the request has no JWT */
    private static Mono<Jwt> currentJwt() {
        return ReactiveSecurityContextHolder.getContext()
                .mapNotNull(SecurityContext::getAuthentication)
                .ofType(JwtAuthenticationToken.class)
                .map(JwtAuthenticationToken::getToken);
    }

    /** Caller = (actor + session) from the JWT + IP address + tenant id */
    private AuditCaller callerFromToken(Jwt jwt, ServerHttpRequest request) {
        return newCaller(actorOf(jwt, request), jwt.getClaimAsString(SESSION_CLAIM), request);
    }

    /** The user or device of the JWT. For a device calling {@code /chat} it is the end user at that device */
    private AuditActor actorOf(Jwt jwt, ServerHttpRequest request) {
        AuthPrincipal principal = AuthPrincipal.fromJwt(jwt);
        if (principal.getActorType() != ActorType.AGENT) {
            return AuditActor.fromUser(principal.getId(), principal.getEmail(), principal.getRoles(),
                    principal.getTenantId(), tenantResolver.superTenantId());
        }
        boolean chat = request.getPath().value().startsWith(CHAT_PREFIX + "/");
        return chat
                ? AuditActor.endUser(principal.getMachineId(), principal.getRoles(), principal.getTenantId())
                : AuditActor.fromAgent(principal.getMachineId(), principal.getRoles(), principal.getTenantId());
    }

    /** Caller = actor + session + IP address + tenant id */
    private AuditCaller newCaller(AuditActor actor, String sessionId, ServerHttpRequest request) {
        AuditRequestInfo requestInfo = AuditRequestInfo.fromHeaders(request.getHeaders()::getFirst, sessionId);
        return new AuditCaller(actor, requestInfo, tenantIdOf(request));
    }

    /** The tenant id from the {@code X-Tenant-Id} header, or the gateway's own if there is none or routing is off */
    public String tenantIdOf(ServerHttpRequest request) {
        String routedTenantId = tenantRoutingEnabled ? TenantRoutingHeaders.tenantId(request) : null;
        return StringUtils.hasText(routedTenantId) ? routedTenantId : tenantResolver.servedTenantId();
    }

    /** Caller = actor (the API key, or the System without a key) + IP address + tenant id */
    private Mono<AuditCaller> callerWithoutToken(ServerHttpRequest request) {
        return Mono.deferContextual(Mono::just)
                .map(context -> newCaller(apiKeyOrSystem(context), null, request));
    }

    /** The API key that {@code ApiKeyAuthenticationFilter} checked, or the System if the request has no key */
    private static AuditActor apiKeyOrSystem(ContextView context) {
        return context.<ApiKey>getOrEmpty(ApiKey.class)
                .map(AuditActor::fromApiKey)
                .orElseGet(AuditActor::system);
    }
}
