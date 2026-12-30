package com.openframe.stream.service.software;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetHostTenantResolverTest {

    @Mock private ToolConnectionRepository toolConnectionRepository;

    @InjectMocks private FleetHostTenantResolver resolver;

    @Test
    void tenantIdOf_connectedHost_tenantOfItsConnection() {
        // setup
        ToolConnection connection = new ToolConnection();
        connection.setTenantId("t1");
        when(toolConnectionRepository.findFirstByAgentToolIdAndToolTypeOrderByConnectedAtDesc("100", ToolType.FLEET_MDM))
                .thenReturn(Optional.of(connection));

        // execution
        Optional<String> result = resolver.tenantIdOf(100L);

        // verifications
        assertThat(result).contains("t1");
    }

    @Test
    void tenantIdOf_unknownHost_empty() {
        // setup
        when(toolConnectionRepository.findFirstByAgentToolIdAndToolTypeOrderByConnectedAtDesc("100", ToolType.FLEET_MDM))
                .thenReturn(Optional.empty());

        // execution
        Optional<String> result = resolver.tenantIdOf(100L);

        // verifications
        assertThat(result).isEmpty();
    }
}
