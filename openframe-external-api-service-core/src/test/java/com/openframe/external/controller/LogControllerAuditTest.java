package com.openframe.external.controller;

import com.openframe.api.service.LogDetailsService;
import com.openframe.api.service.LogService;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.external.mapper.LogMapper;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class LogControllerAuditTest {

    private static final Instant TIMESTAMP = Instant.parse("2024-01-15T10:00:00.123Z");

    @Mock private LogService logService;
    @Mock private LogDetailsService logDetailsService;
    @Mock private LogMapper logMapper;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @InjectMocks private LogController logController;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    @Test
    void getLogDetails_eventGone_keepsTheAskedEventAsTarget() {
        audited().getLogDetails("2024-01-15", "MESHCENTRAL", "LOGIN", TIMESTAMP, "evt-1", null);

        assertThat(capturedCall().targetIdBeforeCall().get()).isEqualTo("evt-1");
    }

    @Test
    void getLogDetails_eventGone_keepsTheAskedKeysInTheDetails() {
        audited().getLogDetails("2024-01-15", "MESHCENTRAL", "LOGIN", TIMESTAMP, "evt-1", null);

        assertThat(capturedCall().detailsFromResult().apply(null)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "ingestDay", "2024-01-15", "toolType", "MESHCENTRAL", "eventType", "LOGIN"));
    }

    private LogController audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(logController);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
