package com.openframe.client.service.rmm;

import com.openframe.data.config.PackageManagerProperties;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MachinePackageManagerDetails;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.bootstrap.SystemScriptCode;
import com.openframe.data.nats.rmm.model.MachinePackageManagersMessage;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.openframe.data.document.packagesearch.PackageManagerState.MISSING;
import static com.openframe.data.document.packagesearch.PackageManagerState.PRESENT;
import static com.openframe.data.document.packagesearch.PackageManagerState.UNSUPPORTED;
import static com.openframe.data.document.packagesearch.PackageManagerType.BREW;
import static com.openframe.data.document.packagesearch.PackageManagerType.CHOCO;
import static com.openframe.data.document.packagesearch.PackageManagerType.WINGET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MachinePackageManagersServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String EXECUTION_ID = "execution-1";
    private static final Instant REPORTED_AT = Instant.parse("2026-12-08T10:00:00Z");

    @Mock private MachineRepository machineRepository;
    @Mock private MachineWriter machineWriter;
    @Mock private PackageManagerBootstrapService bootstrapService;

    @Captor private ArgumentCaptor<MachineUpdate> updateCaptor;

    private PackageManagerProperties packageManagerProperties;
    private MachinePackageManagersService service;

    private Machine machine;

    @BeforeEach
    void setUp() {
        packageManagerProperties = new PackageManagerProperties();
        service = new MachinePackageManagersService(machineRepository, machineWriter, packageManagerProperties, bootstrapService,
                new PackageManagerDetailsTracker());
        machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setStatus(DeviceStatus.ONLINE);
    }

    @Test
    void apply_unknownMachine_ignored() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", MISSING)), REPORTED_AT);

        // verifications
        verifyNoInteractions(machineWriter, bootstrapService);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING_DELETION", "DELETED"})
    void apply_goneMachine_ignored(DeviceStatus status) {
        // setup
        machine.setStatus(status);
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", MISSING)), REPORTED_AT);

        // verifications
        verifyNoInteractions(machineWriter, bootstrapService);
    }

    @Test
    void apply_changedSnapshot_writtenAsOneField() {
        // setup
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", UNSUPPORTED, "WINGET", UNSUPPORTED, "CHOCO", MISSING)), REPORTED_AT);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        Machine applied = new Machine();
        updateCaptor.getValue().applyTo(applied);
        assertThat(applied.getPackageManagers())
                .containsOnly(entry(BREW, UNSUPPORTED), entry(WINGET, UNSUPPORTED), entry(CHOCO, MISSING));
        assertThat(updateCaptor.getValue().paths()).containsExactly("packageManagers");
    }

    @Test
    void apply_unchangedSnapshot_notWritten() {
        // setup
        machine.setPackageManagers(Map.of(BREW, PRESENT, WINGET, UNSUPPORTED, CHOCO, UNSUPPORTED));
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", PRESENT, "WINGET", UNSUPPORTED, "CHOCO", UNSUPPORTED)), REPORTED_AT);

        // verifications
        verify(machineWriter, never()).update(eq(MACHINE_ID), any(MachineUpdate.class));
    }

    @Test
    void apply_missingEnabledManager_bootstrapped() {
        // setup
        stubMachine();
        when(bootstrapService.dispatchInstall(MACHINE_ID, BREW)).thenReturn(BootstrapDispatch.notRunning());

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", MISSING, "WINGET", UNSUPPORTED, "CHOCO", UNSUPPORTED)), REPORTED_AT);

        // verifications
        verify(bootstrapService).dispatchInstall(MACHINE_ID, BREW);
        verify(bootstrapService, never()).dispatchInstall(MACHINE_ID, WINGET);
        verify(bootstrapService, never()).dispatchInstall(MACHINE_ID, CHOCO);
    }

    @Test
    void apply_missingDisabledChoco_notBootstrapped() {
        // setup
        packageManagerProperties.setChocoEnabled(false);
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("CHOCO", MISSING)), REPORTED_AT);

        // verifications
        verify(bootstrapService, never()).dispatchInstall(MACHINE_ID, CHOCO);
    }

    @Test
    void apply_missingEnabledChoco_bootstrapped() {
        // setup
        packageManagerProperties.setChocoEnabled(true);
        stubMachine();
        when(bootstrapService.dispatchInstall(MACHINE_ID, CHOCO)).thenReturn(BootstrapDispatch.notRunning());

        // execution
        service.apply(MACHINE_ID, report(Map.of("CHOCO", MISSING)), REPORTED_AT);

        // verifications
        verify(bootstrapService).dispatchInstall(MACHINE_ID, CHOCO);
    }

    @ParameterizedTest
    @EnumSource(value = PackageManagerState.class, names = {"PRESENT", "UNSUPPORTED", "UNKNOWN"})
    void apply_nonMissingState_notBootstrapped(PackageManagerState state) {
        // setup
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", state)), REPORTED_AT);

        // verifications
        verify(bootstrapService, never()).dispatchInstall(MACHINE_ID, BREW);
    }

    @Test
    void apply_unknownManagerKey_skippedRestApplied() {
        // setup
        stubMachine();
        Map<String, PackageManagerState> reported = new HashMap<>();
        reported.put("APT", MISSING);
        reported.put("BREW", PRESENT);

        // execution
        service.apply(MACHINE_ID, report(reported), REPORTED_AT);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        Machine applied = new Machine();
        updateCaptor.getValue().applyTo(applied);
        assertThat(applied.getPackageManagers()).containsOnly(entry(BREW, PRESENT));
        verify(bootstrapService, never()).dispatchInstall(eq(MACHINE_ID), any(PackageManagerType.class));
    }

    @Test
    void apply_nullState_skippedRestApplied() {
        // setup
        stubMachine();
        Map<String, PackageManagerState> reported = new HashMap<>();
        reported.put("BREW", null);
        reported.put("WINGET", UNSUPPORTED);

        // execution
        service.apply(MACHINE_ID, report(reported), REPORTED_AT);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        Machine applied = new Machine();
        updateCaptor.getValue().applyTo(applied);
        assertThat(applied.getPackageManagers()).containsOnly(entry(WINGET, UNSUPPORTED));
    }

    @Test
    void apply_missingDependency_bootstrappedWithItsOwnScript() {
        // setup
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("WINGET", PRESENT), dependency("WINGET_CLIENT_MODULE", MISSING)), REPORTED_AT);

        // verifications
        verify(bootstrapService).dispatchInstall(MACHINE_ID, WINGET, SystemScriptCode.INSTALL_WINGET_CLIENT_MODULE);
        verify(bootstrapService, never()).dispatchInstall(MACHINE_ID, WINGET);
    }

    @ParameterizedTest
    @EnumSource(value = PackageManagerState.class, names = {"PRESENT", "UNSUPPORTED", "UNKNOWN"})
    void apply_nonMissingDependency_notBootstrapped(PackageManagerState state) {
        // setup
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("WINGET", PRESENT), dependency("WINGET_CLIENT_MODULE", state)), REPORTED_AT);

        // verifications
        verify(bootstrapService, never()).dispatchInstall(eq(MACHINE_ID), any(), any());
    }

    @Test
    void apply_unknownDependency_skipped() {
        // setup
        stubMachine();

        // execution
        service.apply(MACHINE_ID, report(Map.of("WINGET", PRESENT), dependency("WINGET_SOURCE_CACHE", MISSING)), REPORTED_AT);

        // verifications
        verify(bootstrapService, never()).dispatchInstall(eq(MACHINE_ID), any(), any());
    }

    @Test
    void apply_detailsReported_supportedAndVersionStored() {
        // setup
        stubMachine();
        MachinePackageManagersMessage report = report(Map.of("BREW", UNSUPPORTED, "WINGET", PRESENT));
        report.setDetails(Map.of("BREW", details(false, null), "WINGET", details(true, "1.9.25200")));

        // execution
        service.apply(MACHINE_ID, report, REPORTED_AT);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        Machine applied = new Machine();
        updateCaptor.getValue().applyTo(applied);
        assertThat(applied.getPackageManagerDetails()).containsOnly(
                entry(BREW, MachinePackageManagerDetails.builder().supported(false).build()),
                entry(WINGET, MachinePackageManagerDetails.builder().supported(true).version("1.9.25200").build()));
        assertThat(updateCaptor.getValue().paths()).containsExactly("packageManagers", "packageManagerDetails");
    }

    @Test
    void apply_unchangedStatesAndDetails_notWritten() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET,
                MachinePackageManagerDetails.builder().supported(true).version("1.9.25200").build()));
        stubMachine();
        MachinePackageManagersMessage report = report(Map.of("WINGET", PRESENT));
        report.setDetails(Map.of("WINGET", details(true, "1.9.25200")));

        // execution
        service.apply(MACHINE_ID, report, REPORTED_AT);

        // verifications
        verify(machineWriter, never()).update(eq(MACHINE_ID), any(MachineUpdate.class));
    }

    @Test
    void apply_onlyDetailsChanged_statesNotRewritten() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        stubMachine();
        MachinePackageManagersMessage report = report(Map.of("WINGET", PRESENT));
        report.setDetails(Map.of("WINGET", details(true, "1.9.25200")));

        // execution
        service.apply(MACHINE_ID, report, REPORTED_AT);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        assertThat(updateCaptor.getValue().paths()).containsExactly("packageManagerDetails");
    }

    @Test
    void apply_nullDetails_treatedAsNoDetails() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        stubMachine();
        MachinePackageManagersMessage report = report(Map.of("WINGET", PRESENT));
        report.setDetails(null);

        // execution
        service.apply(MACHINE_ID, report, REPORTED_AT);

        // verifications
        verify(machineWriter, never()).update(eq(MACHINE_ID), any(MachineUpdate.class));
    }

    @Test
    void apply_bootstrapRunning_executionIdStored() {
        // setup
        stubMachine();
        when(bootstrapService.dispatchInstall(MACHINE_ID, BREW)).thenReturn(BootstrapDispatch.running(EXECUTION_ID));

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", MISSING)), REPORTED_AT);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        Machine applied = new Machine();
        updateCaptor.getValue().applyTo(applied);
        assertThat(applied.getPackageManagerDetails()).containsOnly(
                entry(BREW, MachinePackageManagerDetails.builder().bootstrapExecutionId(EXECUTION_ID).build()));
    }

    @Test
    void apply_bootstrapNotRunning_storedExecutionIdCleared() {
        // setup
        machine.setPackageManagers(Map.of(BREW, MISSING));
        machine.setPackageManagerDetails(Map.of(BREW,
                MachinePackageManagerDetails.builder().bootstrapExecutionId(EXECUTION_ID).build()));
        stubMachine();
        when(bootstrapService.dispatchInstall(MACHINE_ID, BREW)).thenReturn(BootstrapDispatch.notRunning());

        // execution
        service.apply(MACHINE_ID, report(Map.of("BREW", MISSING)), REPORTED_AT);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        Machine applied = new Machine();
        updateCaptor.getValue().applyTo(applied);
        assertThat(applied.getPackageManagerDetails()).isEmpty();
    }

    @Test
    void apply_bootstrapFails_statesStillWrittenAndFailurePropagated() {
        // setup
        stubMachine();
        IllegalStateException failure = new IllegalStateException("mongo down");
        when(bootstrapService.dispatchInstall(MACHINE_ID, BREW)).thenThrow(failure);
        MachinePackageManagersMessage report = report(Map.of("BREW", MISSING));

        // execution
        IllegalStateException thrown =
                assertThrows(IllegalStateException.class, () -> service.apply(MACHINE_ID, report, REPORTED_AT));

        // verifications
        assertThat(thrown.getMessage()).isEqualTo("mongo down");
        verify(machineWriter).update(eq(MACHINE_ID), updateCaptor.capture());
        Machine applied = new Machine();
        updateCaptor.getValue().applyTo(applied);
        assertThat(applied.getPackageManagers()).containsOnly(entry(BREW, MISSING));
    }

    @Test
    void apply_dependencyBootstrapRunning_managerExecutionIdNotStored() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        stubMachine();
        when(bootstrapService.dispatchInstall(MACHINE_ID, WINGET, SystemScriptCode.INSTALL_WINGET_CLIENT_MODULE))
                .thenReturn(BootstrapDispatch.running(EXECUTION_ID));

        // execution
        service.apply(MACHINE_ID, report(Map.of("WINGET", PRESENT), dependency("WINGET_CLIENT_MODULE", MISSING)),
                REPORTED_AT);

        // verifications
        verify(machineWriter, never()).update(eq(MACHINE_ID), any(MachineUpdate.class));
    }

    private void stubMachine() {
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
    }

    private static MachinePackageManagersMessage report(Map<String, PackageManagerState> packageManagers) {
        MachinePackageManagersMessage report = new MachinePackageManagersMessage();
        report.setPackageManagers(packageManagers);
        return report;
    }

    private static MachinePackageManagersMessage report(Map<String, PackageManagerState> packageManagers,
                                                        MachinePackageManagersMessage.Dependency dependency) {
        MachinePackageManagersMessage report = report(packageManagers);
        report.setDependencies(List.of(dependency));
        return report;
    }

    private static MachinePackageManagersMessage.Details details(Boolean supported, String version) {
        MachinePackageManagersMessage.Details details = new MachinePackageManagersMessage.Details();
        details.setSupported(supported);
        details.setVersion(version);
        return details;
    }

    private static MachinePackageManagersMessage.Dependency dependency(String name, PackageManagerState state) {
        MachinePackageManagersMessage.Dependency dependency = new MachinePackageManagersMessage.Dependency();
        dependency.setName(name);
        dependency.setState(state);
        return dependency;
    }
}
