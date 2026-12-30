package com.openframe.gateway.config.ws;

import com.openframe.gateway.audit.GatewayAudit.TunnelAudit;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.server.ServerWebExchange;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class SecuredWebSocket {

    private final Instant createdAt = Instant.now();
    private final ServerWebExchange exchange;
    private final WebSocketSession session;
    private final String path;
    private final String sub;
    private final boolean debugPath;
    private final TunnelAudit tunnelAudit;

    public String getSessionId() {
        return session.getId();
    }
}
