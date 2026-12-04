package com.openframe.api.service.mdm;

import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.model.Host;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static com.openframe.data.document.tool.ConnectionStatus.CONNECTED;
import static com.openframe.data.document.tool.ToolType.FLEET_MDM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsDeviceMdmReaderTest {

    private static final String TENANT = "workspace";
    private static final String MACHINE = "windows-pc";
    private static final long HOST = 27L;

    @Mock
    private WindowsMdmProfileReader profiles;
    @Mock
    private FleetMdmClientProvider fleet;
    @Mock
    private FleetMdmClient client;
    @Mock
    private ToolConnectionRepository connections;
    @Mock
    private TenantIdProvider tenants;
    @InjectMocks
    private WindowsDeviceMdmReader reader;

    private Machine machine;

    @BeforeEach
    void setUp() {
        machine = new Machine();
        machine.setMachineId(MACHINE);
        machine.setTenantId(TENANT);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "Off")
    void read_fleetConfirmsHostIsUnmanaged_returnsUnenrolled(String status) {
        configureFleetHostLookup();
        Host host = mock(Host.class);
        when(client.getHostById(HOST)).thenReturn(host);
        when(host.getMdm()).thenReturn(new Host.Mdm(false, status, null));

        WindowsDeviceMdmReader.View view = reader.read(machine);

        assertThat(view).isNotNull();
        assertThat(view.state()).isEqualTo("UNENROLLED");
        assertThat(view.profiles()).isEmpty();
    }

    @Test
    void read_fleetUnavailable_doesNotReportUnenrolled() {
        configureFleetHostLookup();
        when(client.getHostById(HOST)).thenThrow(new FleetMdmException("Fleet unavailable"));

        assertThat(reader.read(machine)).isNull();
    }

    private void configureFleetHostLookup() {
        ToolConnection connection = new ToolConnection();
        connection.setAgentToolId(Long.toString(HOST));
        when(tenants.getTenantId()).thenReturn(TENANT);
        when(profiles.deviceProfiles(machine)).thenReturn(List.of());
        when(connections.findOnPrimaryByTenantIdAndMachineIdInAndToolTypeAndStatus(
                TENANT, List.of(MACHINE), FLEET_MDM, CONNECTED))
                .thenReturn(List.of(connection));
        when(fleet.client()).thenReturn(client);
    }
}
