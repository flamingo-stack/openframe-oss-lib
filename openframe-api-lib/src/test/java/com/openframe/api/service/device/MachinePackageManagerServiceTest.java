package com.openframe.api.service.device;

import com.openframe.api.dto.device.MachinePackageManagerResponse;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MachinePackageManagerDetails;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.data.document.packagesearch.PackageManagerState.MISSING;
import static com.openframe.data.document.packagesearch.PackageManagerState.PRESENT;
import static com.openframe.data.document.packagesearch.PackageManagerState.UNSUPPORTED;
import static com.openframe.data.document.packagesearch.PackageManagerType.BREW;
import static com.openframe.data.document.packagesearch.PackageManagerType.CHOCO;
import static com.openframe.data.document.packagesearch.PackageManagerType.WINGET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MachinePackageManagerServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String VERSION = "1.9.25200";
    private static final String EXECUTION_ID = "execution-1";
    private static final String OTHER_EXECUTION_ID = "execution-2";
    private static final Instant VERSION_CHANGED_AT = Instant.parse("2026-12-08T10:00:00Z");

    @Mock private PackageManagerAvailability packageManagerAvailability;
    @Mock private ScriptExecutionRepository scriptExecutionRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    @InjectMocks private MachinePackageManagerService service;

    private Machine machine;

    @BeforeEach
    void setUp() {
        machine = new Machine();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void detailsOf_noReportedStates_empty(Map<PackageManagerType, PackageManagerState> states) {
        // setup
        machine.setPackageManagers(states);

        // execution
        List<MachinePackageManagerResponse> details = service.detailsOf(machine);

        // verifications
        assertThat(details).isEmpty();
    }

    @Test
    void detailsOf_supportedEnabledManager_managedWithStoredVersion() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        MachinePackageManagerDetails stored = MachinePackageManagerDetails.builder()
                .supported(true)
                .version(VERSION)
                .versionChangedAt(VERSION_CHANGED_AT)
                .bootstrapExecutionId(EXECUTION_ID)
                .build();
        machine.setPackageManagerDetails(Map.of(WINGET, stored));
        when(packageManagerAvailability.isEnabled(WINGET)).thenReturn(true);

        // execution
        List<MachinePackageManagerResponse> details = service.detailsOf(machine);

        // verifications
        MachinePackageManagerResponse expected = MachinePackageManagerResponse.builder()
                .type(WINGET)
                .state(PRESENT)
                .managed(true)
                .version(VERSION)
                .versionChangedAt(VERSION_CHANGED_AT)
                .bootstrapExecutionId(EXECUTION_ID)
                .build();
        assertThat(details).containsExactly(expected);
    }

    @Test
    void detailsOf_supportedDisabledManager_notManaged() {
        // setup
        machine.setPackageManagers(Map.of(CHOCO, PRESENT));
        machine.setPackageManagerDetails(Map.of(CHOCO, supported(true)));
        when(packageManagerAvailability.isEnabled(CHOCO)).thenReturn(false);

        // execution
        List<MachinePackageManagerResponse> details = service.detailsOf(machine);

        // verifications
        assertThat(details)
                .extracting(MachinePackageManagerResponse::getState, MachinePackageManagerResponse::isManaged)
                .containsExactly(tuple(PRESENT, false));
    }

    @Test
    void detailsOf_presentButUnsupportedManager_notManagedStateAsReported() {
        // setup
        machine.setPackageManagers(Map.of(BREW, PRESENT));
        machine.setPackageManagerDetails(Map.of(BREW, supported(false)));

        // execution
        List<MachinePackageManagerResponse> details = service.detailsOf(machine);

        // verifications
        assertThat(details)
                .extracting(MachinePackageManagerResponse::getState, MachinePackageManagerResponse::isManaged)
                .containsExactly(tuple(PRESENT, false));
        verifyNoInteractions(packageManagerAvailability);
    }

    @Test
    void detailsOf_supportNeverReported_notManaged() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, new MachinePackageManagerDetails()));

        // execution
        List<MachinePackageManagerResponse> details = service.detailsOf(machine);

        // verifications
        assertThat(details).extracting(MachinePackageManagerResponse::isManaged).containsExactly(false);
    }

    @Test
    void detailsOf_noStoredDetails_entryPerReportedManagerWithoutVersion() {
        // setup
        Map<PackageManagerType, PackageManagerState> states = new EnumMap<>(PackageManagerType.class);
        states.put(WINGET, MISSING);
        states.put(BREW, UNSUPPORTED);
        machine.setPackageManagers(states);

        // execution
        List<MachinePackageManagerResponse> details = service.detailsOf(machine);

        // verifications
        assertThat(details)
                .extracting(MachinePackageManagerResponse::getType, MachinePackageManagerResponse::getState,
                        MachinePackageManagerResponse::isManaged, MachinePackageManagerResponse::getVersion)
                .containsExactly(tuple(BREW, UNSUPPORTED, false, null), tuple(WINGET, MISSING, false, null));
    }

    @Test
    void detailsOf_detailsOfManagerNotInStates_leftOut() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(BREW, supported(true)));

        // execution
        List<MachinePackageManagerResponse> details = service.detailsOf(machine);

        // verifications
        assertThat(details).extracting(MachinePackageManagerResponse::getType).containsExactly(WINGET);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void installingAmong_noExecutionIds_emptyWithoutQuery(List<String> executionIds) {
        // execution
        Set<String> installing = service.installingAmong(executionIds);

        // verifications
        assertThat(installing).isEmpty();
        verifyNoInteractions(scriptExecutionRepository, tenantIdProvider);
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionStatus.class, names = {"QUEUED", "RUNNING", "SUCCESS"})
    void installingAmong_executionNotFailed_installing(ExecutionStatus status) {
        // setup
        List<String> executionIds = List.of(EXECUTION_ID);
        stubExecutions(executionIds, execution(EXECUTION_ID, status));

        // execution
        Set<String> installing = service.installingAmong(executionIds);

        // verifications
        assertThat(installing).containsExactly(EXECUTION_ID);
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionStatus.class, names = {"SCRIPT_ERROR", "FAILED"})
    void installingAmong_executionFailed_notInstalling(ExecutionStatus status) {
        // setup
        List<String> executionIds = List.of(EXECUTION_ID);
        stubExecutions(executionIds, execution(EXECUTION_ID, status));

        // execution
        Set<String> installing = service.installingAmong(executionIds);

        // verifications
        assertThat(installing).isEmpty();
    }

    @Test
    void installingAmong_executionNotFoundInTenant_notInstalling() {
        // setup
        List<String> executionIds = List.of(EXECUTION_ID, OTHER_EXECUTION_ID);
        stubExecutions(executionIds, execution(OTHER_EXECUTION_ID, ExecutionStatus.RUNNING));

        // execution
        Set<String> installing = service.installingAmong(executionIds);

        // verifications
        assertThat(installing).containsExactly(OTHER_EXECUTION_ID);
    }

    private void stubExecutions(List<String> executionIds, ScriptExecution execution) {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(scriptExecutionRepository.findByTenantIdAndExecutionIdIn(TENANT_ID, executionIds))
                .thenReturn(List.of(execution));
    }

    private static ScriptExecution execution(String executionId, ExecutionStatus status) {
        return ScriptExecution.builder().executionId(executionId).status(status).build();
    }

    private static MachinePackageManagerDetails supported(boolean supported) {
        return MachinePackageManagerDetails.builder().supported(supported).build();
    }
}
