package com.openframe.gateway.security;

import com.openframe.gateway.audit.GatewayAudit;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.server.resource.web.access.server.BearerTokenServerAccessDeniedHandler;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@RequiredArgsConstructor
public class AuditedAccessDeniedHandler implements ServerAccessDeniedHandler {

    private final GatewayAudit gatewayAudit;
    private final ServerAccessDeniedHandler delegate = new BearerTokenServerAccessDeniedHandler();

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, AccessDeniedException denied) {
        return gatewayAudit.recordAccessRefused(exchange.getRequest())
                .then(delegate.handle(exchange, denied));
    }
}
