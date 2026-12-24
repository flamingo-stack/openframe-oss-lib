package com.openframe.gateway.service;

import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.reactive.repository.apikey.ReactiveApiKeyRepository;
import com.openframe.data.reactive.service.AuditCaller;
import com.openframe.data.reactive.service.ReactiveAuditEventWriter;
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

import java.util.List;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static com.openframe.data.model.audit.AuditConstants.SESSION_CLAIM;

@Service
@RequiredArgsConstructor
public class ReactiveAuditRecorder {

    private final ReactiveApiKeyRepository apiKeyRepository;
    private final AuditTenantResolver tenantResolver;
    private final ReactiveAuditEventWriter writer;
    @Value("${openframe.gateway.tenant-routing.enabled:false}")
    private final boolean tenantRoutingEnabled;

    public boolean isEnabled() {
        return writer.isEnabled();
    }

    Mono<AuditCaller> callerOf(ServerHttpRequest request) {
        return currentJwt()
                .map(jwt -> caller(jwt, request))
                .switchIfEmpty(Mono.defer(() -> actorOfApiKey(request)
                        .defaultIfEmpty(AuditActor.system())
                        .map(actor -> caller(actor, null, request))));
    }

    private AuditCaller caller(Jwt jwt, ServerHttpRequest request) {
        return caller(actorOf(jwt), jwt.getClaimAsString(SESSION_CLAIM), request);
    }

    private AuditCaller caller(AuditActor actor, String sessionId, ServerHttpRequest request) {
        return new AuditCaller(actor, AuditRequestInfo.fromHeaders(request.getHeaders()::getFirst, sessionId),
                servedTenantId(request));
    }

    public String servedTenantId(ServerHttpRequest request) {
        String routedTenantId = tenantRoutingEnabled ? TenantRoutingHeaders.tenantId(request) : null;
        return StringUtils.hasText(routedTenantId) ? routedTenantId : tenantResolver.servedTenantId();
    }

    private AuditActor actorOf(Jwt jwt) {
        AuthPrincipal principal = AuthPrincipal.fromJwt(jwt);
        return principal.getActorType() == ActorType.AGENT
                ? AuditActor.fromAgent(principal.getMachineId(), principal.getRoles(), principal.getTenantId())
                : AuditActor.fromUser(principal.getId(), principal.getEmail(), principal.getRoles(),
                        principal.getTenantId(), tenantResolver.superTenantId());
    }

    private Mono<AuditActor> actorOfApiKey(ServerHttpRequest request) {
        String keyId = request.getHeaders().getFirst(X_API_KEY_ID);
        if (!StringUtils.hasText(keyId)) {
            return Mono.empty();
        }
        String ownerId = request.getHeaders().getFirst(X_USER_ID);
        return ReactiveAuditEventWriter.tryFind("API key", apiKeyRepository.findById(keyId))
                .map(key -> AuditActor.fromApiKey(keyId, key.getName(), key.getRoles(), key.getTenantId(), ownerId))
                .defaultIfEmpty(AuditActor.fromApiKey(keyId, null, null, null, ownerId));
    }

    private static Mono<Jwt> currentJwt() {
        return ReactiveSecurityContextHolder.getContext()
                .mapNotNull(SecurityContext::getAuthentication)
                .ofType(JwtAuthenticationToken.class)
                .map(JwtAuthenticationToken::getToken);
    }

    public Mono<Void> record(AuditEntry entry, ServerHttpRequest request) {
        return writer.writeAll(List.of(entry), callerOf(request));
    }

    public Mono<Void> record(AuditEntry entry, ServerHttpRequest request, AuditActor actor) {
        return writer.writeAll(List.of(entry), Mono.fromSupplier(() -> caller(actor, null, request)));
    }

    public Mono<Void> recordAll(List<AuditEntry> entries, ServerHttpRequest request) {
        return entries.isEmpty() ? Mono.empty() : writer.writeAll(entries, callerOf(request));
    }

    public Mono<Void> recordOnce(AuditEntry entry, ServerHttpRequest request, String key) {
        return writer.writeOnce(entry, callerOf(request), key);
    }

    public Mono<Void> recordOnce(AuditEntry entry, ServerHttpRequest request, Jwt jwt, String key) {
        return writer.writeOnce(entry, Mono.fromSupplier(() -> caller(jwt, request)), key);
    }

    public Mono<Void> recordOnce(AuditEntry entry, ServerHttpRequest request, AuditActor actor, String key) {
        return writer.writeOnce(entry, Mono.fromSupplier(() -> caller(actor, null, request)), key);
    }
}
