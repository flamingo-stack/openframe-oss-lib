package com.openframe.gateway.config.ws.nats.session;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketSession;

@Slf4j
@RequiredArgsConstructor
class WebSocketNatsClientConnection implements NatsClientConnection {

    private final WebSocketSession webSocketSession;

    @Override
    public String getId() {
        return webSocketSession.getId();
    }

    @Override
    public void close() {
        webSocketSession.close(CloseStatus.NORMAL)
                .subscribe(null, failure -> log.warn("Closing NATS session {} failed", getId(), failure));
    }
}
