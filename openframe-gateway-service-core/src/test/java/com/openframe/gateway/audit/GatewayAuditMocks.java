package com.openframe.gateway.audit;

import com.openframe.gateway.audit.GatewayAudit.Tunnel;
import lombok.experimental.UtilityClass;
import reactor.core.publisher.Mono;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

@UtilityClass
public class GatewayAuditMocks {

    public static GatewayAudit gatewayAudit() {
        GatewayAudit gatewayAudit = mock(GatewayAudit.class);
        lenient().when(gatewayAudit.recordTokenRefused(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordVerifiedTokenRefused(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordAccessRefused(any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordApiKeyRefused(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordRateLimitExceeded(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.runToolProxyCall(any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> call.getArgument(5));
        lenient().when(gatewayAudit.recordToolEndpointRefused(any(), any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordToolSessionStart(any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordMeshCommand(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordCommandRefused(any(), any())).thenReturn(Mono.empty());
        Tunnel tunnel = mock(Tunnel.class);
        lenient().when(tunnel.recordStart()).thenReturn(Mono.empty());
        lenient().when(tunnel.recordEnd(anyLong(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.openTunnel(any())).thenReturn(tunnel);
        return gatewayAudit;
    }
}
