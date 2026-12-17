package com.openframe.api.mapper;

import com.openframe.api.dto.AvailableDeviceEdge;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.device.DeviceEnrollmentResponse;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilterInput;
import com.openframe.api.dto.device.MachineChocolateyResponse;
import com.openframe.api.dto.device.MachinePackageManagersResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesInput;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DirectorySource;
import com.openframe.data.document.device.DirectoryUserLink;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.device.chocolatey.ChocolateyAdminOption;
import com.openframe.data.document.device.chocolatey.ChocolateyDecision;
import com.openframe.data.document.device.chocolatey.ChocolateyStatus;
import com.openframe.data.document.device.chocolatey.MachineChocolatey;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.cursor.KeysetCursor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The setup wizard's enrollment milestones are derived here, from the machine document and its tool
 * connections: registered (machine exists), connected (first NATS connection), inventory connected
 * (Fleet confirmed the host, i.e. the FLEET_MDM connection is CONNECTED with a numeric Fleet host id),
 * ready (the device has left PENDING, i.e. it was promoted to MANAGED).
 */
class GraphQLDeviceMapperTest {

    private static final Instant REGISTERED = Instant.parse("2026-10-12T10:00:00Z");
    private static final Instant CONNECTED = Instant.parse("2026-10-12T10:00:20Z");
    private static final Instant INVENTORY = Instant.parse("2026-10-12T10:02:30Z");
    private static final String FIRST_ROW = "64f000000000000000000001";
    private static final String LAST_ROW = "64f000000000000000000002";

    private final GraphQLDeviceMapper mapper = new GraphQLDeviceMapper();

    private static Machine machine(Instant firstConnectedAt) {
        Machine machine = new Machine();
        machine.setMachineId("m-1");
        machine.setRegisteredAt(REGISTERED);
        machine.setFirstConnectedAt(firstConnectedAt);
        return machine;
    }

    private static ToolConnection connection(ToolType toolType, ConnectionStatus status, String agentToolId) {
        ToolConnection connection = new ToolConnection();
        connection.setMachineId("m-1");
        connection.setToolType(toolType);
        connection.setStatus(status);
        connection.setAgentToolId(agentToolId);
        connection.setConnectedAt(INVENTORY);
        return connection;
    }

    private static ToolConnection fleet(ConnectionStatus status, String agentToolId) {
        return connection(ToolType.FLEET_MDM, status, agentToolId);
    }

    @Test
    void toOsUpdatePolicyAllAssignableDevicesCriteria_noInput_null() {
        // execution
        OsUpdatePolicyAllAssignableDevicesCriteria criteria = mapper.toOsUpdatePolicyAllAssignableDevicesCriteria(null);

        // verifications
        assertThat(criteria).isNull();
    }

    @Test
    void toOsUpdatePolicyAllAssignableDevicesCriteria_filterAndSearch_theFilterMappedAsTheDeviceFilterAndTheSearchKept() {
        // setup
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder()
                .organizationIds(List.of("org-1"))
                .statuses(List.of(DeviceStatus.ONLINE))
                .build();
        OsUpdatePolicyAllAssignableDevicesInput input = OsUpdatePolicyAllAssignableDevicesInput.builder()
                .filter(deviceFilterInput).search("host")
                .build();
        DeviceFilterCriteria expectedDeviceFilterCriteria = mapper.toDeviceFilterCriteria(deviceFilterInput);

        // execution
        OsUpdatePolicyAllAssignableDevicesCriteria criteria = mapper.toOsUpdatePolicyAllAssignableDevicesCriteria(input);

        // verifications
        assertThat(criteria.getDeviceFilterCriteria()).isEqualTo(expectedDeviceFilterCriteria);
        assertThat(criteria.getDeviceFilterCriteria().getOrganizationIds()).containsExactly("org-1");
        assertThat(criteria.getSearch()).isEqualTo("host");
    }

    @Test
    void toOsUpdatePolicyAllAssignableDevicesCriteria_neitherFilterNorSearch_criteriaOfEveryAssignableDevice() {
        // setup
        OsUpdatePolicyAllAssignableDevicesInput input = new OsUpdatePolicyAllAssignableDevicesInput();
        DeviceFilterCriteria noDeviceFilter = mapper.toDeviceFilterCriteria(null);

        // execution
        OsUpdatePolicyAllAssignableDevicesCriteria criteria = mapper.toOsUpdatePolicyAllAssignableDevicesCriteria(input);

        // verifications
        assertThat(criteria).isNotNull();
        assertThat(criteria.getDeviceFilterCriteria()).isEqualTo(noDeviceFilter);
        assertThat(criteria.getSearch()).isNull();
    }

    @Test
    void toOsUpdatePolicyAllAssignableDevicesCriteria_mdmStateFilter_carriedAsTheDeviceFilterIs() {
        // setup
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().mdmStatuses(List.of(DeviceMdmStatus.LOCKED)).build();
        OsUpdatePolicyAllAssignableDevicesInput input =
                OsUpdatePolicyAllAssignableDevicesInput.builder().filter(deviceFilterInput).build();

        // execution
        OsUpdatePolicyAllAssignableDevicesCriteria criteria = mapper.toOsUpdatePolicyAllAssignableDevicesCriteria(input);

        // verifications
        assertThat(criteria.getDeviceFilterCriteria().getMdmStatuses()).containsExactly(DeviceMdmStatus.LOCKED);
    }

    @Test
    void toDeviceFilterCriteria_mdmStatuses_carriedAsStatuses() {
        // setup
        DeviceFilterInput input = DeviceFilterInput.builder().mdmStatuses(List.of(DeviceMdmStatus.LOCKED, DeviceMdmStatus.WIPE_PENDING)).build();

        // execution
        DeviceFilterCriteria criteria = mapper.toDeviceFilterCriteria(input);

        // verifications
        assertThat(criteria.getMdmStatuses()).containsExactly(DeviceMdmStatus.LOCKED, DeviceMdmStatus.WIPE_PENDING);
        assertThat(criteria.getDiskEncryptionStates()).isNull();
    }

    @Test
    void toDeviceFilterCriteria_diskEncryptionStates_carriedAsStates() {
        // setup
        DeviceFilterInput input = DeviceFilterInput.builder().diskEncryptionStates(List.of(DiskEncryptionState.FAILED, DiskEncryptionState.NOT_MANAGED)).build();

        // execution
        DeviceFilterCriteria criteria = mapper.toDeviceFilterCriteria(input);

        // verifications
        assertThat(criteria.getDiskEncryptionStates())
                .containsExactly(DiskEncryptionState.FAILED, DiskEncryptionState.NOT_MANAGED);
        assertThat(criteria.getMdmStatuses()).isNull();
    }

    @Test
    @DisplayName("toDeviceFilterCriteria accepts empty MDM and disk encryption filters")
    void toDeviceFilterCriteria_acceptsEmptyMdmFilters() {
        // setup
        DeviceFilterInput input = DeviceFilterInput.builder()
                .statuses(List.of(DeviceStatus.ONLINE))
                .mdmStatuses(List.of())
                .diskEncryptionStates(List.of())
                .build();

        // execution
        DeviceFilterCriteria criteria = mapper.toDeviceFilterCriteria(input);

        // verifications
        assertThat(criteria.getStatuses()).containsExactly(DeviceStatus.ONLINE);
    }

    @Test
    @DisplayName("toDeviceFilterCriteria carries connectivity next to statuses")
    void toDeviceFilterCriteria_carriesConnectivity() {
        // setup
        DeviceFilterInput input = DeviceFilterInput.builder()
                .statuses(List.of(DeviceStatus.ONLINE))
                .connectivity(List.of(TelemetryStatus.OFFLINE))
                .build();

        // execution
        DeviceFilterCriteria criteria = mapper.toDeviceFilterCriteria(input);

        // verifications
        assertThat(criteria.getStatuses()).containsExactly(DeviceStatus.ONLINE);
        assertThat(criteria.getConnectivity()).containsExactly(TelemetryStatus.OFFLINE);
    }

    @Test
    @DisplayName("available-device cursor buckets by telemetryStatus: status ONLINE with telemetry OFFLINE is the not-online bucket")
    void toAvailableDeviceConnection_bucketReadsTelemetryStatus() {
        // setup
        Machine staleStatus = machine(CONNECTED);
        staleStatus.setId("64f000000000000000000001");
        staleStatus.setStatus(DeviceStatus.ONLINE);
        staleStatus.setTelemetryStatus(TelemetryStatus.OFFLINE);
        Machine online = machine(CONNECTED);
        online.setId("64f000000000000000000002");
        online.setMachineId("m-2");
        online.setStatus(DeviceStatus.OFFLINE);
        online.setTelemetryStatus(TelemetryStatus.ONLINE);
        CountedGenericQueryResult<Machine> result = CountedGenericQueryResult.<Machine>builder()
                .items(List.of(staleStatus, online)).build();

        // execution
        CountedGenericConnection<AvailableDeviceEdge> connection = mapper.toAvailableDeviceConnection(result, Set.of("m-1"));

        // verifications
        assertThat(connection.getEdges())
                .extracting(edge -> CursorCodec.decode(edge.getCursor()))
                .containsExactly("1|64f000000000000000000001", "2|64f000000000000000000002");
    }

    @Test
    void toDeviceConnection_pageInfoOfTheService_cursorsPassedOnAsTheyAreAndEdgeCursorsStayRowIds() {
        // setup
        Machine first = machine(CONNECTED);
        first.setId(FIRST_ROW);
        Machine last = machine(CONNECTED);
        last.setId(LAST_ROW);
        String startCursor = KeysetCursor.ofString("hostname", Sort.Direction.ASC, "host-a", FIRST_ROW).encode();
        String endCursor = KeysetCursor.ofString("hostname", Sort.Direction.ASC, "host-b", LAST_ROW).encode();
        PageInfo servicePageInfo = PageInfo.builder()
                .hasNextPage(true).hasPreviousPage(true).startCursor(startCursor).endCursor(endCursor).build();
        CountedGenericQueryResult<Machine> result = CountedGenericQueryResult.<Machine>builder()
                .items(List.of(first, last)).pageInfo(servicePageInfo).filteredCount(7).build();

        // execution
        CountedGenericConnection<GenericEdge<Machine>> connection = mapper.toDeviceConnection(result);

        // verifications
        assertThat(connection.getPageInfo())
                .returns(startCursor, PageInfo::getStartCursor)
                .returns(endCursor, PageInfo::getEndCursor)
                .returns(true, PageInfo::isHasNextPage)
                .returns(true, PageInfo::isHasPreviousPage);
        assertThat(connection.getEdges())
                .extracting(edge -> CursorCodec.decode(edge.getCursor()))
                .containsExactly(FIRST_ROW, LAST_ROW);
        assertThat(connection.getFilteredCount()).isEqualTo(7);
    }

    @Test
    void toAvailableDeviceConnection_pageInfoOfTheService_cursorsPassedOnAsTheyAreAndEdgeCursorsStayBucketAndId() {
        // setup
        Machine first = machine(CONNECTED);
        first.setId(FIRST_ROW);
        first.setTelemetryStatus(TelemetryStatus.ONLINE);
        Machine last = machine(CONNECTED);
        last.setId(LAST_ROW);
        last.setMachineId("m-2");
        last.setTelemetryStatus(TelemetryStatus.OFFLINE);
        String startCursor = new KeysetCursor("bucket", Sort.Direction.ASC, "0", FIRST_ROW).encode();
        String endCursor = new KeysetCursor("bucket", Sort.Direction.ASC, "3", LAST_ROW).encode();
        PageInfo servicePageInfo = PageInfo.builder()
                .hasNextPage(false).hasPreviousPage(true).startCursor(startCursor).endCursor(endCursor).build();
        CountedGenericQueryResult<Machine> result = CountedGenericQueryResult.<Machine>builder()
                .items(List.of(first, last)).pageInfo(servicePageInfo).filteredCount(2).build();

        // execution
        CountedGenericConnection<AvailableDeviceEdge> connection = mapper.toAvailableDeviceConnection(result, Set.of("m-1"));

        // verifications
        assertThat(connection.getPageInfo())
                .returns(startCursor, PageInfo::getStartCursor)
                .returns(endCursor, PageInfo::getEndCursor)
                .returns(false, PageInfo::isHasNextPage)
                .returns(true, PageInfo::isHasPreviousPage);
        assertThat(connection.getEdges())
                .extracting(edge -> CursorCodec.decode(edge.getCursor()))
                .containsExactly("0|" + FIRST_ROW, "3|" + LAST_ROW);
    }

    @Test
    void toAvailableDeviceConnection_emptyPage_noCursors() {
        // setup
        PageInfo servicePageInfo = PageInfo.builder().hasNextPage(false).hasPreviousPage(true).build();
        CountedGenericQueryResult<Machine> result = CountedGenericQueryResult.<Machine>builder()
                .items(List.of()).pageInfo(servicePageInfo).filteredCount(0).build();

        // execution
        CountedGenericConnection<AvailableDeviceEdge> connection = mapper.toAvailableDeviceConnection(result, Set.of());

        // verifications
        assertThat(connection.getEdges()).isEmpty();
        assertThat(connection.getPageInfo())
                .returns(null, PageInfo::getStartCursor)
                .returns(null, PageInfo::getEndCursor)
                .returns(true, PageInfo::isHasPreviousPage);
    }

    @Test
    void toCursorPaginationCriteria_lastAndBefore_backwardPageWithTheCursorDecodedOnce() {
        // setup
        KeysetCursor cursor = KeysetCursor.ofString("hostname", Sort.Direction.ASC, "host-a", FIRST_ROW);
        ConnectionArgs args = ConnectionArgs.builder().last(7).before(cursor.encode()).build();

        // execution
        CursorPaginationCriteria criteria = mapper.toCursorPaginationCriteria(args);

        // verifications
        assertThat(criteria)
                .returns(true, CursorPaginationCriteria::isBackward)
                .returns(7, CursorPaginationCriteria::getLimit);
        assertThat(KeysetCursor.parseDecoded(criteria.getCursor())).isEqualTo(cursor);
    }

    @Test
    @DisplayName("registeredAt is the machine's registeredAt")
    void toEnrollment_registeredAtIsTheMachineRegisteredAt() {
        DeviceEnrollmentResponse enrollment = mapper.toEnrollment(machine(null), List.of());

        assertThat(enrollment.getRegisteredAt()).isEqualTo(REGISTERED);
    }

    @Test
    @DisplayName("connectedAt is the machine's firstConnectedAt, null while still PENDING")
    void toEnrollment_connectedAtIsFirstConnectedAt() {
        assertThat(mapper.toEnrollment(machine(CONNECTED), List.of()).getConnectedAt()).isEqualTo(CONNECTED);
        assertThat(mapper.toEnrollment(machine(null), List.of()).getConnectedAt()).isNull();
    }

    @Test
    @DisplayName("a CONNECTED FLEET_MDM connection with a numeric Fleet host id sets inventoryConnectedAt")
    void toEnrollment_fleetConnectedWithNumericHostId_setsInventoryConnectedAt() {
        DeviceEnrollmentResponse enrollment = mapper.toEnrollment(machine(CONNECTED),
                List.of(fleet(ConnectionStatus.CONNECTED, "42")));

        assertThat(enrollment.getInventoryConnectedAt()).isEqualTo(INVENTORY);
    }

    @Test
    @DisplayName("a FLEET_MDM connection that fell back to the raw UUID (Fleet never confirmed) leaves inventoryConnectedAt null")
    void toEnrollment_fleetConnectedWithRawUuid_leavesInventoryNull() {
        DeviceEnrollmentResponse enrollment = mapper.toEnrollment(machine(CONNECTED),
                List.of(fleet(ConnectionStatus.CONNECTED, "0f1d4c2e-7b3a-4c1d-9e2f-5a6b7c8d9e0f")));

        assertThat(enrollment.getInventoryConnectedAt()).isNull();
    }

    @Test
    @DisplayName("a DISCONNECTED FLEET_MDM connection leaves inventoryConnectedAt null")
    void toEnrollment_fleetDisconnected_leavesInventoryNull() {
        DeviceEnrollmentResponse enrollment = mapper.toEnrollment(machine(CONNECTED),
                List.of(fleet(ConnectionStatus.DISCONNECTED, "42")));

        assertThat(enrollment.getInventoryConnectedAt()).isNull();
    }

    @Test
    @DisplayName("without a FLEET_MDM row (MeshCentral only, even with a numeric id) inventoryConnectedAt is null")
    void toEnrollment_noFleetRow_leavesInventoryNull() {
        DeviceEnrollmentResponse enrollment = mapper.toEnrollment(machine(CONNECTED),
                List.of(connection(ToolType.MESHCENTRAL, ConnectionStatus.CONNECTED, "7")));

        assertThat(enrollment.getInventoryConnectedAt()).isNull();
    }

    @Test
    @DisplayName("a null connection list is the same as no connections")
    void toEnrollment_nullConnections_leavesInventoryNull() {
        DeviceEnrollmentResponse enrollment = mapper.toEnrollment(machine(CONNECTED), null);

        assertThat(enrollment.getInventoryConnectedAt()).isNull();
    }

    @Test
    @DisplayName("ready is false while the device is PENDING, whatever its timestamps and tool connections say")
    void toEnrollment_pendingDevice_notReady() {
        List<ToolConnection> inventory = List.of(fleet(ConnectionStatus.CONNECTED, "42"));
        Machine pending = machine(CONNECTED);
        pending.setStatus(DeviceStatus.PENDING);

        assertThat(mapper.toEnrollment(pending, inventory).isReady()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING"}, mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("ready follows the lifecycle status: anything promoted past PENDING is ready, even without a Fleet row")
    void toEnrollment_promotedDevice_readyRegardlessOfConnections(DeviceStatus status) {
        Machine promoted = machine(null);
        promoted.setStatus(status);

        assertThat(mapper.toEnrollment(promoted, List.of()).isReady()).isTrue();
    }

    @Test
    @DisplayName("directorySources: a machine no directory integration wrote (every OSS machine) reads []")
    void toDirectorySources_nullStored_emptyList() {
        assertThat(mapper.toDirectorySources(machine(null))).isEmpty();
    }

    @Test
    @DisplayName("directorySources: stored sources are returned as they are")
    void toDirectorySources_stored_returned() {
        Machine machine = machine(null);
        machine.setDirectorySources(List.of(DirectorySource.MICROSOFT_365));

        assertThat(mapper.toDirectorySources(machine)).containsExactly(DirectorySource.MICROSOFT_365);
    }

    @Test
    @DisplayName("directoryUserLink: a machine without a link reads NONE")
    void toDirectoryUserLink_nullStored_none() {
        assertThat(mapper.toDirectoryUserLink(machine(null))).isEqualTo(DirectoryUserLink.NONE);
    }

    @Test
    @DisplayName("directoryUserLink: a stored link is returned")
    void toDirectoryUserLink_stored_returned() {
        Machine machine = machine(null);
        machine.setDirectoryUserLink(DirectoryUserLink.SHARED);

        assertThat(mapper.toDirectoryUserLink(machine)).isEqualTo(DirectoryUserLink.SHARED);
    }

    @Test
    @DisplayName("directoryUserIds: null reads [], stored ids keep their order (the primary user first)")
    void toDirectoryUserIds_nullAndStored() {
        Machine stored = machine(null);
        stored.setDirectoryUserIds(List.of("acc-2", "acc-1"));

        assertThat(mapper.toDirectoryUserIds(machine(null))).isEmpty();
        assertThat(mapper.toDirectoryUserIds(stored)).containsExactly("acc-2", "acc-1");
    }

    @Test
    @DisplayName("toDeviceFilterCriteria: the SOURCES and USER filters are copied from the input")
    void toDeviceFilterCriteria_directoryFilters_copied() {
        DeviceFilterInput input = DeviceFilterInput.builder()
                .directorySources(List.of(DirectorySource.MICROSOFT_365))
                .userLinks(List.of(DirectoryUserLink.PRIMARY, DirectoryUserLink.NONE))
                .build();

        DeviceFilterCriteria criteria = mapper.toDeviceFilterCriteria(input);

        assertThat(criteria.getDirectorySources()).containsExactly(DirectorySource.MICROSOFT_365);
        assertThat(criteria.getUserLinks()).containsExactly(DirectoryUserLink.PRIMARY, DirectoryUserLink.NONE);
    }

    @Test
    void toPackageManagers_neitherStatesNorChocolatey_null() {
        // setup
        Machine neverReported = machine(null);

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(neverReported);

        // verifications
        assertThat(response).isNull();
    }

    @Test
    void toPackageManagers_statesWithoutChocolatey_statesMappedAndChocolateyNull() {
        // setup
        Machine machine = machine(null);
        machine.setPackageManagers(Map.of(
                PackageManagerType.BREW, PackageManagerState.UNSUPPORTED,
                PackageManagerType.WINGET, PackageManagerState.PRESENT,
                PackageManagerType.CHOCO, PackageManagerState.MISSING));

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response)
                .extracting(MachinePackageManagersResponse::getBrew, MachinePackageManagersResponse::getWinget,
                        MachinePackageManagersResponse::getChoco, MachinePackageManagersResponse::getChocolatey)
                .containsExactly(PackageManagerState.UNSUPPORTED, PackageManagerState.PRESENT,
                        PackageManagerState.MISSING, null);
    }

    @Test
    void toPackageManagers_chocolateyReported_fieldsMappedNextToTheStates() {
        // setup
        Machine machine = machine(null);
        machine.setPackageManagers(Map.of(PackageManagerType.CHOCO, PackageManagerState.PRESENT));
        machine.setChocolatey(MachineChocolatey.builder()
                .version("1.4.0")
                .edition("OPEN_SOURCE")
                .ours(true)
                .status(ChocolateyStatus.ACTION_REQUIRED)
                .reason("VERSION_1")
                .packages(List.of("7zip"))
                .existingPackages(List.of("GoogleChrome"))
                .build());

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response.getChoco()).isEqualTo(PackageManagerState.PRESENT);
        assertThat(response.getChocolatey())
                .extracting(MachineChocolateyResponse::getVersion, MachineChocolateyResponse::getEdition,
                        MachineChocolateyResponse::isOurs, MachineChocolateyResponse::getStatus,
                        MachineChocolateyResponse::getReason)
                .containsExactly("1.4.0", "OPEN_SOURCE", true, ChocolateyStatus.ACTION_REQUIRED, "VERSION_1");
    }

    @Test
    void toPackageManagers_chocolateyNotOurs_oursFalseAndAbsentVersionKeptNull() {
        // setup
        Machine machine = machine(null);
        machine.setPackageManagers(Map.of(PackageManagerType.CHOCO, PackageManagerState.PRESENT));
        machine.setChocolatey(chocolatey(ChocolateyStatus.ACTION_REQUIRED, "BROKEN"));

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response.getChocolatey())
                .extracting(MachineChocolateyResponse::getVersion, MachineChocolateyResponse::isOurs)
                .containsExactly(null, false);
    }

    @Test
    void toPackageManagers_chocolateyWithoutStates_chocolateyMappedAndStatesNull() {
        // setup
        Machine machine = machine(null);
        machine.setChocolatey(chocolatey(ChocolateyStatus.MANAGED, null));

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response)
                .extracting(MachinePackageManagersResponse::getBrew, MachinePackageManagersResponse::getWinget,
                        MachinePackageManagersResponse::getChoco)
                .containsExactly(null, null, null);
        assertThat(response.getChocolatey().getStatus()).isEqualTo(ChocolateyStatus.MANAGED);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"VERSION_1", "UPGRADE_BLOCKED", "PINNED", "LICENSED", "BROKEN", "UNSIGNED", "WEAK_ACL",
            "SEVERAL_INSTALLS", "A_REASON_OF_A_NEWER_AGENT"})
    void toPackageManagers_actionRequiredWhateverTheReason_dontTouchThenAdminFixesOffered(String reason) {
        // setup
        Machine machine = machine(null);
        machine.setChocolatey(chocolatey(ChocolateyStatus.ACTION_REQUIRED, reason));

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response.getChocolatey().getOptions())
                .containsExactly(ChocolateyAdminOption.DONT_TOUCH, ChocolateyAdminOption.ADMIN_FIXES);
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = ChocolateyStatus.class, names = {"ACTION_REQUIRED"}, mode = EnumSource.Mode.EXCLUDE)
    void toPackageManagers_statusOtherThanActionRequired_emptyOptions(ChocolateyStatus status) {
        // setup
        Machine machine = machine(null);
        machine.setChocolatey(chocolatey(status, null));

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response.getChocolatey().getOptions()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(ChocolateyAdminOption.class)
    void toPackageManagers_decisionStored_decisionIsItsOption(ChocolateyAdminOption option) {
        // setup
        Machine machine = machine(null);
        machine.setChocolatey(chocolatey(ChocolateyStatus.ACTION_REQUIRED, "PINNED"));
        machine.setChocolateyDecision(ChocolateyDecision.builder()
                .option(option)
                .reason("PINNED")
                .decidedAt(REGISTERED)
                .decidedBy("user-1")
                .build());

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response.getChocolatey().getDecision()).isEqualTo(option);
    }

    @Test
    void toPackageManagers_noDecision_decisionNull() {
        // setup
        Machine machine = machine(null);
        machine.setChocolatey(chocolatey(ChocolateyStatus.ACTION_REQUIRED, "PINNED"));

        // execution
        MachinePackageManagersResponse response = mapper.toPackageManagers(machine);

        // verifications
        assertThat(response.getChocolatey().getDecision()).isNull();
    }

    private static MachineChocolatey chocolatey(ChocolateyStatus status, String reason) {
        return MachineChocolatey.builder()
                .status(status)
                .reason(reason)
                .packages(List.of())
                .existingPackages(List.of())
                .build();
    }
}
