package com.openframe.client.support;

import com.openframe.audit.AuditOutcomeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.delivery.audit.DeliveryFailureReason;

import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

public final class TestAgentAudit {

    private TestAgentAudit() {
    }

    public static AgentAudit switchedOff() {
        return new AgentAudit(mock(AuditRecorder.class, CALLS_REAL_METHODS), mock(AuditOutcomeResolver.class),
                mock(AuditedMethodRunner.class, CALLS_REAL_METHODS), mock(DeliveryFailureReason.class));
    }
}
