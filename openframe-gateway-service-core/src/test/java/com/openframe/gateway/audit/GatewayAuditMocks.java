package com.openframe.gateway.audit;

import com.openframe.gateway.audit.GatewayAudit.TunnelAudit;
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
        lenient().when(gatewayAudit.recordInvalidTokenRefused(any(), any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordVerifiedTokenRefused(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordAccessRefused(any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordApiKeyRefused(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordRateLimitExceeded(any(), any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordMeshCommand(any(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.recordCommandRefused(any(), any())).thenReturn(Mono.empty());
        TunnelAudit tunnelAudit = mock(TunnelAudit.class);
        lenient().when(tunnelAudit.recordStart()).thenReturn(Mono.empty());
        lenient().when(tunnelAudit.recordEnd(anyLong(), any())).thenReturn(Mono.empty());
        lenient().when(gatewayAudit.newTunnelAudit(any())).thenReturn(tunnelAudit);
        return gatewayAudit;
    }
}
