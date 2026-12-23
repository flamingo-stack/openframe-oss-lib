package com.openframe.management.service;

import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolCredentials;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmSetupServiceTest {

    @Mock private FleetApiKeyResolver fleetApiKeyResolver;
    @Mock private IntegratedToolRepository toolRepository;
    @Mock private ManagementAudit managementAudit;

    @InjectMocks private FleetMdmSetupService service;

    @Test
    void setupAndSaveApiToken_toolWithoutAToken_savedWithTheNewTokenThroughTheAudit() {
        // setup
        IntegratedTool tool = IntegratedTool.builder().id("tool-1").credentials(new ToolCredentials()).build();
        when(managementAudit.registerTool(eq(tool), any()))
                .thenAnswer(call -> call.<Supplier<IntegratedTool>>getArgument(1).get());
        when(fleetApiKeyResolver.resolve(tool)).thenReturn("new-token");

        // execution
        service.setupAndSaveApiToken(tool);

        // verifications
        verify(toolRepository).save(tool);
        assertThat(tool.getCredentials().getApiKey().getKey()).isEqualTo("new-token");
    }
}
