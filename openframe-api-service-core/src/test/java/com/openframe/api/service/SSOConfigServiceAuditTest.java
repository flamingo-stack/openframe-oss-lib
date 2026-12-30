package com.openframe.api.service;

import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.service.SSOConfigService.SavedConfig;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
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
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class SSOConfigServiceAuditTest {

    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Captor private ArgumentCaptor<AuditCall> callCaptor;
    @InjectMocks private SSOConfigService ssoConfigService;

    @Test
    void upsertConfig_newProvider_storesTheSettingsItWasSavedWith() {
        // execution
        audited().upsertConfig("microsoft", ssoRequest(false, "example.com"));

        // verifications
        assertThat(capturedCall().detailsOf().apply(new SavedConfig(null, true))).containsOnly(
                entry("clientId", "client-1"), entry("msTenantId", "tenant-1"), entry("autoProvisionUsers", false),
                entry("allowedDomains", List.of("example.com")));
    }

    @Test
    void upsertConfig_existingProvider_storesNoSettings() {
        // execution
        audited().upsertConfig("microsoft", ssoRequest(false, "example.com"));

        // verifications
        assertThat(capturedCall().detailsOf().apply(new SavedConfig(null, false)))
                .containsOnly(entry("clientId", null), entry("msTenantId", null), entry("autoProvisionUsers", null),
                        entry("allowedDomains", null));
    }

    @Test
    void upsertConfig_refused_keepsTheAskedSettings() {
        // execution
        audited().upsertConfig("microsoft", ssoRequest(true, "gmail.com"));

        // verifications
        assertThat(capturedCall().detailsOf().apply(null)).containsOnly(
                entry("clientId", "client-1"), entry("msTenantId", "tenant-1"), entry("autoProvisionUsers", true),
                entry("allowedDomains", List.of("gmail.com")));
    }

    private SSOConfigService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(ssoConfigService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedCall() {
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        return callCaptor.getValue();
    }

    private static SSOConfigRequest ssoRequest(Boolean autoProvisionUsers, String domain) {
        return SSOConfigRequest.builder()
                .clientId("client-1")
                .msTenantId("tenant-1")
                .autoProvisionUsers(autoProvisionUsers)
                .allowedDomains(List.of(domain))
                .build();
    }
}
