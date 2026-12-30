package com.openframe.management.service;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.FleetHostDeletion;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolApiKey;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolCredentials;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.document.tool.ToolUrl;
import com.openframe.data.document.tool.ToolUrlType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.FleetHostDeletionRepository;
import com.openframe.data.repository.device.mdm.PendingHostMdmStateRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.model.Host;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetHostDeletionServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ENROLLMENT_ID = "enrollment-1";
    private static final long HOST_ID = 42L;
    private static final Duration DELAY = Duration.ofMinutes(15);
    private static final Duration RETRY_AFTER = Duration.ofMinutes(30);
    private static final int MAX_ATTEMPTS = 3;
    private static final int BATCH_SIZE = 50;

    @Mock private FleetHostDeletionRepository deletions;
    @Mock private PendingHostMdmStateRepository pendingStates;
    @Mock private MachineRepository machines;
    @Mock private ToolConnectionRepository toolConnections;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private FleetMdmClient fleet;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private FleetHostDeletionService service;

    @BeforeEach
    void setUp() {
        service = new FleetHostDeletionService(deletions, pendingStates, machines, toolConnections, tenantIdProvider,
                meterRegistry, DELAY, RETRY_AFTER, MAX_ATTEMPTS, BATCH_SIZE) {
            @Override
            FleetMdmClient newClient(String apiUrl, String apiToken, String tenantId) {
                return fleet;
            }
        };
        lenient().when(tenantIdProvider.isTenantRegistered()).thenReturn(true);
        lenient().when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
    }

    @Test
    void deleteDueHosts_hostSilentForTheDelay_deletesItAndItsPendingState() {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeen(Instant.now().minus(Duration.ofHours(1))));
        when(fleet.deleteHost(HOST_ID)).thenReturn(true);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet).deleteHost(HOST_ID);
        verify(pendingStates).removeHost(TENANT_ID, HOST_ID);
        verify(deletions).remove(deletion);
        assertThat(counted("deleted")).isEqualTo(1.0);
    }

    @Test
    void deleteDueHosts_queriesOnlyRequestsOlderThanTheDelay() {
        // setup
        when(deletions.findDue(eq(TENANT_ID), any(), any(), eq(BATCH_SIZE))).thenReturn(List.of());

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        ArgumentCaptor<Instant> requestedBefore = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> now = ArgumentCaptor.forClass(Instant.class);
        verify(deletions).findDue(eq(TENANT_ID), requestedBefore.capture(), now.capture(), eq(BATCH_SIZE));
        assertThat(Duration.between(requestedBefore.getValue(), now.getValue())).isEqualTo(DELAY);
        verifyNoInteractions(fleet);
    }

    @Test
    void deleteDueHosts_hostStillChecksIn_waitsAndRetriesLater() {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeen(Instant.now().minus(Duration.ofMinutes(1))));

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet, never()).deleteHost(anyLong());
        ArgumentCaptor<Instant> nextAttempt = ArgumentCaptor.forClass(Instant.class);
        verify(deletions).waitUntil(eq(deletion), nextAttempt.capture());
        assertThat(nextAttempt.getValue()).isCloseTo(Instant.now().plus(RETRY_AFTER), within(Duration.ofSeconds(5)));
        verify(deletions, never()).retryAt(any(), any());
        verify(deletions, never()).remove(any());
        assertThat(counted("still_seen")).isEqualTo(1.0);
    }

    @Test
    void deleteDueHosts_hostStillChecksInAfterTheLastFailure_keepsWaitingInsteadOfGivingUp() {
        // setup
        FleetHostDeletion deletion = givenDue(MAX_ATTEMPTS - 1);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeen(Instant.now().minus(Duration.ofMinutes(1))));

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(deletions).waitUntil(eq(deletion), any());
        verify(deletions, never()).remove(any());
        assertThat(counted("abandoned")).isZero();
    }

    @Test
    void deleteDueHosts_hostNeverSeen_deletesIt() {
        // setup
        givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeenAt(""));
        when(fleet.deleteHost(HOST_ID)).thenReturn(true);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet).deleteHost(HOST_ID);
        assertThat(counted("deleted")).isEqualTo(1.0);
    }

    @Test
    void deleteDueHosts_unreadableSeenTime_waitsAsIfTheHostStillChecksIn() {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeenAt("yesterday"));

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet, never()).deleteHost(anyLong());
        verify(deletions).waitUntil(eq(deletion), any());
    }

    @Test
    void deleteDueHosts_hostAlreadyGoneFromFleet_dropsTheRequestWithoutDeleting() {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenReturn(null);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet, never()).deleteHost(anyLong());
        verify(deletions).remove(deletion);
        assertThat(counted("gone")).isEqualTo(1.0);
    }

    @Test
    void deleteDueHosts_deviceEnrolledAgain_keepsTheHost() {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        givenMachine(DeviceStatus.ONLINE, "enrollment-2");

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verifyNoInteractions(fleet);
        verify(deletions).remove(deletion);
        assertThat(counted("kept")).isEqualTo(1.0);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"WIPED", "ARCHIVED", "MANAGED", "PENDING_DELETION"})
    void deleteDueHosts_wipedDeviceStillInTheList_deletesItsHost(DeviceStatus status) {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        Machine machine = givenMachine(status, ENROLLMENT_ID);
        machine.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeen(Instant.now().minus(Duration.ofHours(1))));
        when(fleet.deleteHost(HOST_ID)).thenReturn(true);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet).deleteHost(HOST_ID);
        verify(deletions).remove(deletion);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceWipeState.class, mode = EnumSource.Mode.EXCLUDE, names = "WIPED")
    void deleteDueHosts_wipeNotFinished_keepsTheHost(DeviceWipeState state) {
        // setup
        givenDue(0);
        Machine machine = givenMachine(DeviceStatus.MANAGED, ENROLLMENT_ID);
        machine.setWipe(DeviceWipe.builder().state(state).build());

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verifyNoInteractions(fleet);
        assertThat(counted("kept")).isEqualTo(1.0);
    }

    @Test
    void deleteDueHosts_anotherMachineIsConnectedToTheHost_keepsTheHost() {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        givenLatestConnection("machine-2", ConnectionStatus.CONNECTED);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verifyNoInteractions(fleet);
        verify(deletions).remove(deletion);
        assertThat(counted("kept")).isEqualTo(1.0);
    }

    @ParameterizedTest
    @CsvSource({"machine-1,CONNECTED", "machine-2,DISCONNECTED"})
    void deleteDueHosts_noOtherMachineUsesTheHost_deletesIt(String machineId, ConnectionStatus status) {
        // setup
        givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        givenLatestConnection(machineId, status);
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeen(null));
        when(fleet.deleteHost(HOST_ID)).thenReturn(true);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet).deleteHost(HOST_ID);
    }

    @Test
    void deleteDueHosts_deletedAgainUnderANewEnrollment_keepsTheHost() {
        // setup
        givenDue(0);
        givenMachine(DeviceStatus.DELETED, "enrollment-2");

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verifyNoInteractions(fleet);
    }

    @Test
    void deleteDueHosts_machineDocumentGone_stillDeletesTheHost() {
        // setup
        givenDue(0);
        when(machines.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeen(null));
        when(fleet.deleteHost(HOST_ID)).thenReturn(true);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(fleet).deleteHost(HOST_ID);
    }

    @Test
    void deleteDueHosts_fleetFails_retriesLater() {
        // setup
        FleetHostDeletion deletion = givenDue(0);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenReturn(hostSeen(null));
        when(fleet.deleteHost(HOST_ID)).thenThrow(new FleetMdmApiException("boom", 500, ""));

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(deletions).retryAt(eq(deletion), any());
        verify(deletions, never()).remove(any());
        verify(pendingStates, never()).removeHost(any(), anyLong());
        assertThat(counted("failed")).isEqualTo(1.0);
    }

    @Test
    void deleteDueHosts_lastAttemptFails_givesUpAndDropsTheRequest() {
        // setup
        FleetHostDeletion deletion = givenDue(MAX_ATTEMPTS - 1);
        givenMachine(DeviceStatus.DELETED, ENROLLMENT_ID);
        when(fleet.getHostById(HOST_ID)).thenThrow(new FleetMdmApiException("boom", 502, ""));

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(deletions).remove(deletion);
        verify(deletions, never()).retryAt(any(), any());
        assertThat(counted("abandoned")).isEqualTo(1.0);
    }

    @Test
    void deleteDueHosts_withoutFleetToken_doesNothing() {
        // setup
        IntegratedTool tool = fleetTool();
        tool.setCredentials(new ToolCredentials());

        // execution
        service.deleteDueHosts(tool);

        // verifications
        verifyNoInteractions(deletions, fleet);
    }

    @Test
    void deleteDueHosts_tenantNotRegistered_doesNothing() {
        // setup
        when(tenantIdProvider.isTenantRegistered()).thenReturn(false);

        // execution
        service.deleteDueHosts(fleetTool());

        // verifications
        verify(deletions, never()).findDue(any(), any(), any(), anyInt());
    }

    private FleetHostDeletion givenDue(int attempts) {
        FleetHostDeletion deletion = new FleetHostDeletion();
        deletion.setId(FleetHostDeletion.idOf(TENANT_ID, MACHINE_ID));
        deletion.setTenantId(TENANT_ID);
        deletion.setMachineId(MACHINE_ID);
        deletion.setEnrollmentId(ENROLLMENT_ID);
        deletion.setFleetHostId(HOST_ID);
        deletion.setRequestedAt(Instant.now().minus(Duration.ofHours(1)));
        deletion.setAttempts(attempts);
        when(deletions.findDue(eq(TENANT_ID), any(), any(), eq(BATCH_SIZE))).thenReturn(List.of(deletion));
        return deletion;
    }

    private void givenLatestConnection(String machineId, ConnectionStatus status) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId(machineId);
        connection.setStatus(status);
        when(toolConnections.findFirstOnPrimaryByTenantIdAndToolTypeAndAgentToolIdOrderByConnectedAtDesc(
                TENANT_ID, ToolType.FLEET_MDM, String.valueOf(HOST_ID))).thenReturn(Optional.of(connection));
    }

    private Machine givenMachine(DeviceStatus status, String enrollmentId) {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);
        machine.setStatus(status);
        machine.setEnrollmentId(enrollmentId);
        when(machines.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        return machine;
    }

    private static Host hostSeen(Instant seenAt) {
        return hostSeenAt(seenAt == null ? null : seenAt.toString());
    }

    private static Host hostSeenAt(String seenTime) {
        Host host = new Host();
        ReflectionTestUtils.setField(host, "seenTime", seenTime);
        return host;
    }

    private double counted(String result) {
        return meterRegistry.counter("openframe.fleet_mdm.host_deletion", "result", result).count();
    }

    private static IntegratedTool fleetTool() {
        ToolApiKey apiKey = new ToolApiKey();
        apiKey.setKey("token-1");
        ToolCredentials credentials = new ToolCredentials();
        credentials.setApiKey(apiKey);
        IntegratedTool tool = new IntegratedTool();
        tool.setToolUrls(List.of(ToolUrl.builder().url("http://fleet").port("8080").type(ToolUrlType.API).build()));
        tool.setCredentials(credentials);
        return tool;
    }
}
