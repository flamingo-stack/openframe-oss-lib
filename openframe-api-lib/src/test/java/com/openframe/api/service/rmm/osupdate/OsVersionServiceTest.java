package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsVersionDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsVersionResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.mapper.OsVersionResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.osupdate.release.WindowsRelease;
import com.openframe.api.service.rmm.osupdate.release.WindowsEditionGroupResolver;
import com.openframe.api.service.rmm.osupdate.release.WindowsReleaseClient;
import com.openframe.api.service.rmm.osupdate.release.WindowsReleaseMatcher;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsVersionBuild;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsVersionBuildRepository;
import com.openframe.data.repository.rmm.osupdate.OsVersionBuildCount;
import com.openframe.data.repository.rmm.osupdate.OsVersionDeviceCounts;
import com.openframe.data.repository.rmm.osupdate.OsVersionProductNameCount;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Limit;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsVersionServiceTest {

    private static final String TENANT_ID = "tenant-a";
    private static final List<String> ORGANIZATIONS = List.of("org-1");
    private static final List<String> ORGANIZATION_MACHINE_IDS = List.of("machine-1", "machine-2");
    private static final WindowsRelease WINDOWS_11_24H2 = WindowsRelease.builder()
            .cycle("11-24h2-w").latestBuild("26100").endOfSupportAt(LocalDate.parse("2026-10-13")).build();
    private static final WindowsRelease WINDOWS_11_24H2_ENTERPRISE = WindowsRelease.builder()
            .cycle("11-24h2-e").latestBuild("26100").endOfSupportAt(LocalDate.parse("2999-10-12")).build();
    private static final List<OsVersionBuild> OS_VERSION_BUILDS = List.of(
            OsVersionBuild.builder().osVersion("11 25H2").latestBuild("26200.9974").build(),
            OsVersionBuild.builder().osVersion("11 24H2").latestBuild("26100.4061").hotpatchBuild("26099.10")
                    .build());

    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsVersionBuildRepository osVersionBuildRepository;
    @Mock private DeviceService deviceService;
    @Mock private ObjectProvider<WindowsReleaseClient> windowsReleaseClientProvider;
    @Mock private WindowsReleaseClient windowsReleaseClient;
    @Mock private TenantIdProvider tenantIdProvider;

    private OsVersionService osVersionService;

    @BeforeEach
    void createTheService() {
        lenient().when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        osVersionService = new OsVersionService(deviceOsStateRepository, osVersionBuildRepository, deviceService,
                windowsReleaseClientProvider, new WindowsReleaseMatcher(), new WindowsEditionGroupResolver(),
                new CursorPageAssembler(), new OsVersionResponseMapper(), tenantIdProvider);
    }

    @Test
    void listOsVersions_releasesAndAStoredBuild_bothEndsOfSupportTheDevicesBehindTheHotpatchAndANextPage() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(1).build();
        OsVersionDeviceCounts windows11 = new OsVersionDeviceCounts("11 24H2", List.of(
                new OsVersionBuildCount("26100.4061", 3), new OsVersionBuildCount("26099.10", 2),
                new OsVersionBuildCount("26099.9", 4), new OsVersionBuildCount(null, 1)),
                List.of(new OsVersionProductNameCount("Windows 11 Pro", 10)));
        OsVersionDeviceCounts windows10 = new OsVersionDeviceCounts("10 22H2", List.of(
                new OsVersionBuildCount("19045.1", 1)), List.of());
        when(deviceOsStateRepository.findOsVersionPage(OsPlatform.WINDOWS, null, null, 2, TENANT_ID))
                .thenReturn(List.of(windows11, windows10));
        when(windowsReleaseClientProvider.getIfAvailable()).thenReturn(windowsReleaseClient);
        when(windowsReleaseClient.listWindowsReleases())
                .thenReturn(List.of(WINDOWS_11_24H2_ENTERPRISE, WINDOWS_11_24H2));
        when(osVersionBuildRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(OS_VERSION_BUILDS);

        // execution
        GenericQueryResult<OsVersionResponse> osVersions = osVersionService.listOsVersions(List.of(), pagination);

        // verifications
        assertThat(osVersions.getItems()).singleElement().isEqualTo(OsVersionResponse.builder()
                .osVersion("11 24H2")
                .deviceCount(10)
                .osProductNames(List.of("Windows 11 Pro"))
                .devicesBehindCount(4)
                .currentBuild("26100.4061")
                .endOfSupportAt(LocalDate.parse("2026-10-13"))
                .supportEnded(true)
                .enterpriseEndOfSupportAt(LocalDate.parse("2999-10-12"))
                .enterpriseSupportEnded(false)
                .cursor(CursorCodec.encode("11 24H2"))
                .build());
        assertThat(osVersions.getPageInfo().isHasNextPage()).isTrue();
        verify(osVersionBuildRepository).findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS);
        verifyNoMoreInteractions(osVersionBuildRepository);
        verifyNoInteractions(deviceService);
    }

    @Test
    void listOsVersions_referenceOffAndNoStoredBuildForOrganizations_countsOfTheirDevicesOnly() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().cursor("11 24H2").build();
        OsVersionDeviceCounts windows10 = new OsVersionDeviceCounts("10 22H2", List.of(
                new OsVersionBuildCount("19045.1", 2)), List.of());
        when(deviceService.findDeviceIdsOfOrganizations(ORGANIZATIONS)).thenReturn(ORGANIZATION_MACHINE_IDS);
        when(deviceOsStateRepository.findOsVersionPage(
                OsPlatform.WINDOWS, ORGANIZATION_MACHINE_IDS, "11 24H2", 21, TENANT_ID))
                .thenReturn(List.of(windows10));

        // execution
        GenericQueryResult<OsVersionResponse> osVersions = osVersionService.listOsVersions(ORGANIZATIONS, pagination);

        // verifications
        assertThat(osVersions.getItems())
                .extracting(OsVersionResponse::getOsVersion, OsVersionResponse::getDeviceCount,
                        OsVersionResponse::getDevicesBehindCount, OsVersionResponse::getCurrentBuild,
                        OsVersionResponse::getSupportEnded, OsVersionResponse::getEnterpriseSupportEnded)
                .containsExactly(tuple("10 22H2", 2, null, null, null, null));
        assertThat(osVersions.getPageInfo().isHasPreviousPage()).isTrue();
    }

    @Test
    void listOsVersionDevices_firstPage_devicesWithTheFlagAndTheEndOfSupportOfTheirEdition() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(5).build();
        when(deviceOsStateRepository.findOsVersionDevicePage(
                TENANT_ID, OsPlatform.WINDOWS, "11 24H2", "", Limit.of(6)))
                .thenReturn(List.of(state("machine-1", "26100.4061", "Windows 11 Pro"),
                        state("machine-2", "26099.1", "Windows 11 Enterprise"),
                        state("machine-3", null, "Windows 11 Enterprise LTSC 2024"),
                        state("machine-4", "26099.10", "Windows 11 Enterprise")));
        when(windowsReleaseClientProvider.getIfAvailable()).thenReturn(windowsReleaseClient);
        when(windowsReleaseClient.listWindowsReleases())
                .thenReturn(List.of(WINDOWS_11_24H2_ENTERPRISE, WINDOWS_11_24H2));
        when(osVersionBuildRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(OS_VERSION_BUILDS);

        // execution
        GenericQueryResult<OsVersionDeviceResponse> devices =
                osVersionService.listOsVersionDevices("11 24H2", null, pagination);

        // verifications
        assertThat(devices.getItems())
                .extracting(OsVersionDeviceResponse::getMachineId, OsVersionDeviceResponse::getUpToDate,
                        OsVersionDeviceResponse::getEndOfSupportAt, OsVersionDeviceResponse::getSupportEnded,
                        OsVersionDeviceResponse::getCursor)
                .containsExactly(
                        tuple("machine-1", true, LocalDate.parse("2026-10-13"), true,
                                CursorCodec.encode("machine-1")),
                        tuple("machine-2", false, LocalDate.parse("2999-10-12"), false,
                                CursorCodec.encode("machine-2")),
                        tuple("machine-3", null, null, null, CursorCodec.encode("machine-3")),
                        tuple("machine-4", true, LocalDate.parse("2999-10-12"), false,
                                CursorCodec.encode("machine-4")));
        assertThat(devices.getPageInfo().isHasNextPage()).isFalse();
        verify(osVersionBuildRepository).findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS);
        verifyNoMoreInteractions(osVersionBuildRepository);
    }

    @Test
    void listOsVersionDevices_organizationsAfterACursorWithoutReference_theirDevicesAndNoFlag() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(1).cursor("machine-1").build();
        when(deviceService.findDeviceIdsOfOrganizations(ORGANIZATIONS)).thenReturn(ORGANIZATION_MACHINE_IDS);
        when(deviceOsStateRepository.findOsVersionDevicePageOnMachines(
                TENANT_ID, OsPlatform.WINDOWS, "11 24H2", "machine-1", ORGANIZATION_MACHINE_IDS, Limit.of(2)))
                .thenReturn(List.of(state("machine-2", "26100.1", "Windows 11 Pro")));

        // execution
        GenericQueryResult<OsVersionDeviceResponse> devices =
                osVersionService.listOsVersionDevices("11 24H2", ORGANIZATIONS, pagination);

        // verifications
        assertThat(devices.getItems()).extracting(OsVersionDeviceResponse::getMachineId,
                OsVersionDeviceResponse::getUpToDate, OsVersionDeviceResponse::getEndOfSupportAt)
                .containsExactly(tuple("machine-2", null, null));
        assertThat(devices.getPageInfo().isHasPreviousPage()).isTrue();
    }

    @Test
    void findWindowsRelease_windowsDevice_releaseOfItsVersionForItsEditionGroup() {
        // setup
        DeviceOsState enterpriseDevice = DeviceOsState.builder().platform(OsPlatform.WINDOWS)
                .osVersion("11 24H2").osProductName("Windows 11 Enterprise").build();
        when(windowsReleaseClientProvider.getIfAvailable()).thenReturn(windowsReleaseClient);
        when(windowsReleaseClient.listWindowsReleases())
                .thenReturn(List.of(WINDOWS_11_24H2_ENTERPRISE, WINDOWS_11_24H2));

        // execution
        WindowsRelease windowsRelease = osVersionService.findWindowsRelease(enterpriseDevice);

        // verifications
        assertThat(windowsRelease).isSameAs(WINDOWS_11_24H2_ENTERPRISE);
    }

    @Test
    void findWindowsRelease_windowsDeviceWithoutReference_null() {
        // setup
        DeviceOsState windowsDevice = DeviceOsState.builder().platform(OsPlatform.WINDOWS)
                .osVersion("11 24H2").osProductName("Windows 11 Pro").build();

        // execution
        WindowsRelease windowsRelease = osVersionService.findWindowsRelease(windowsDevice);

        // verifications
        assertThat(windowsRelease).isNull();
    }

    @Test
    void findWindowsRelease_macDevice_nullWithoutReadingTheReference() {
        // setup
        DeviceOsState macDevice = DeviceOsState.builder().platform(OsPlatform.MACOS).osVersion("15.1").build();

        // execution
        WindowsRelease windowsRelease = osVersionService.findWindowsRelease(macDevice);

        // verifications
        assertThat(windowsRelease).isNull();
        verifyNoInteractions(windowsReleaseClientProvider);
    }

    private static DeviceOsState state(String machineId, String osBuild, String osProductName) {
        return DeviceOsState.builder().machineId(machineId).osBuild(osBuild).osProductName(osProductName).build();
    }
}
