package com.openframe.api.service.mdm;

import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.repository.device.mdm.WindowsMdmProfileStore;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class WindowsMdmProfileServiceAuditTest {

    private static final String PROFILE_ID = "profile-1";
    private static final MdmProfileIncidentRule RULE = MdmProfileIncidentRule.DEFAULT;

    @Mock private WindowsMdmProfileStore store;
    @Mock private WindowsProfileTargetResolver targets;
    @Mock private FleetMdmClientProvider fleetProvider;
    @Mock private TenantIdProvider tenants;
    @Mock private WindowsProfilePayloadValidator payloadValidator;
    @Mock private WindowsProfileTicketRuleValidator ticketRules;
    @Mock private WindowsMdmProfileReservationMapper mapper;
    @Mock private WindowsProfileDeviceStatusRepository deviceStatuses;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private WindowsMdmProfileService profileService;

    @Test
    void updateDefaults_ruleGiven_eventKeepsTheRuleAsText() {
        // execution
        audited().updateDefaults(RULE, true);

        // verifications
        assertThat(capturedCall().detailsOf().apply(RULE)).containsEntry("incidentRule", RULE.toString());
    }

    @Test
    void update_refused_eventKeepsTheAskedRuleAsText() {
        // execution
        audited().update(PROFILE_ID, List.of("org-1"), RULE);

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).containsEntry("incidentRule", RULE.toString());
    }

    @Test
    void update_refusedWithoutARule_eventHasNoRule() {
        // execution
        audited().update(PROFILE_ID, List.of("org-1"), null);

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).containsEntry("incidentRule", null);
    }

    @Test
    void updateIncidentRule_refused_eventKeepsTheAskedRuleAsText() {
        // execution
        audited().updateIncidentRule(PROFILE_ID, RULE);

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).containsEntry("incidentRule", RULE.toString());
    }

    private WindowsMdmProfileService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(profileService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
