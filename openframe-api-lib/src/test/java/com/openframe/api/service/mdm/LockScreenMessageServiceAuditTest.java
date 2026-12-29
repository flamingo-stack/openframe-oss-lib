package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.OrganizationLockScreenMessage;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.repository.mdm.LockScreenMessageRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.ORGANIZATION_LOCK_SCREEN_MESSAGE_UPDATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class LockScreenMessageServiceAuditTest {

    @Mock private LockScreenMessageRepository lockScreenMessageRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private LockScreenMessageService lockScreenMessageService;

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"Call IT,Call IT", "null,''", "'',''", "'  ',''"})
    void setLockScreenMessage_textOrBackToTheDefault_eventHoldsTheAskedMessage(String asked, String stored) {
        // setup
        OrganizationLockScreenMessage saved = OrganizationLockScreenMessage.builder().build();

        // execution
        audited().setLockScreenMessage("org-1", asked, "user-1");

        // verifications
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        AuditCall call = callCaptor.getValue();
        assertThat(call.action()).isEqualTo(ORGANIZATION_LOCK_SCREEN_MESSAGE_UPDATE);
        assertThat(call.targetIdBeforeCall().get()).isEqualTo("org-1");
        assertThat(call.detailsOf().apply(saved)).isEqualTo(Map.of("message", stored));
        assertThat(call.detailsOf().apply(null)).isEqualTo(Map.of("message", stored));
    }

    private LockScreenMessageService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(lockScreenMessageService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }
}
