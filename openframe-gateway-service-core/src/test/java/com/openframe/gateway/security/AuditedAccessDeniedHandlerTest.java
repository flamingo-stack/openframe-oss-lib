package com.openframe.gateway.security;

import com.openframe.gateway.audit.GatewayAudit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.access.AccessDeniedException;
import reactor.test.publisher.PublisherProbe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditedAccessDeniedHandlerTest {

    @Mock private GatewayAudit gatewayAudit;

    @InjectMocks private AuditedAccessDeniedHandler handler;

    @Test
    void handle_roleNotAllowed_recordsTheRefusalAndAnswersForbidden() {
        // setup
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/devices"));
        PublisherProbe<Void> recorded = PublisherProbe.empty();
        when(gatewayAudit.recordAccessRefused(exchange.getRequest())).thenReturn(recorded.mono());

        // execution
        handler.handle(exchange, new AccessDeniedException("Access Denied")).block();

        // verifications
        assertThat(recorded.wasSubscribed()).isTrue();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
