package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSettingsInput;
import com.openframe.api.mapper.OsUpdateSettingsResponseMapper;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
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

import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_SETTINGS_UPDATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class OsUpdateSettingsServiceAuditTest {

    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private OsUpdateSettingsRepository osUpdateSettingsRepository;
    @Mock private OsUpdateSettingsResponseMapper osUpdateSettingsResponseMapper;
    @Mock private OsUpdatePolicyValidator osUpdatePolicyValidator;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private OsUpdateSettingsService osUpdateSettingsService;

    @Test
    void updateSettings_switchAndIncidentDefaultsGiven_eventKeepsBothAsPlainValues() {
        // setup
        OsUpdateIncidentSettings incidentDefaults = OsUpdateIncidentSettings.builder().createIncident(true).build();
        OsUpdateSettingsInput input = OsUpdateSettingsInput.builder()
                .addNewDevicesAutomatically(false)
                .incidentDefaults(incidentDefaults)
                .build();

        // execution
        audited().updateSettings(input);

        // verifications
        AuditCall call = capturedCall();
        assertThat(call.action()).isEqualTo(OS_UPDATE_SETTINGS_UPDATE);
        assertThat(call.detailsOf().apply(null))
                .containsEntry("addNewDevicesAutomatically", false)
                .containsEntry("incidentRule", incidentDefaults.toString());
    }

    @Test
    void updateSettings_noIncidentDefaultsGiven_eventKeepsTheSwitchWithoutARule() {
        // setup
        OsUpdateSettingsInput input = OsUpdateSettingsInput.builder().addNewDevicesAutomatically(true).build();

        // execution
        audited().updateSettings(input);

        // verifications
        assertThat(capturedCall().detailsOf().apply(null))
                .containsEntry("addNewDevicesAutomatically", true)
                .containsEntry("incidentRule", null);
    }

    private OsUpdateSettingsService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(osUpdateSettingsService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }
}
