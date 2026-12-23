package com.openframe.api.service.mdm;

import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.Row;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFYING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class WindowsMdmProfilePaginationTest {

    private static final String TENANT = "workspace";
    private static final String PROFILE = "profile-id";
    private static final List<WindowsProfileStatus> OTHER_STATUSES = List.of(VERIFIED, VERIFYING, PENDING);
    private static final AuthPrincipal TECHNICIAN = AuthPrincipal.builder().id("technician")
            .tenantId(TENANT).actorType(ActorType.ADMIN).build();

    private final WindowsMdmProfileService profiles = mock(WindowsMdmProfileService.class);
    private final WindowsProfileStatusReadRepository statuses = mock(WindowsProfileStatusReadRepository.class);
    private final WindowsMdmProfileReader reader = new WindowsMdmProfileReader(profiles, statuses, null, () -> TENANT,
            new WindowsMdmProfileViewMapperImpl());
    private final WindowsMdmProfilesFlag availability = mock(WindowsMdmProfilesFlag.class);
    private final WindowsMdmProfileDashboardService dashboard = new WindowsMdmProfileDashboardService(profiles, reader,
            null, () -> TENANT, null, availability);

    @BeforeEach
    void setUp() {
        when(availability.isEnabled()).thenReturn(true);
        when(profiles.get(PROFILE)).thenReturn(WindowsMdmProfile.builder().id(PROFILE).tenantId(TENANT).build());
    }

    @Test
    void rejectsProfileOperationsBeforeReadingWhenTheFlagIsOff() {
        when(availability.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> dashboard.getWindowsProfilePage(
                "WINDOWS", null, null, null, null, null, null, TECHNICIAN))
                .hasMessage("Windows MDM profiles are disabled");
        assertThatThrownBy(() -> dashboard.getWindowsProfileDevicePage(PROFILE, List.of(), 2, null, TECHNICIAN))
                .hasMessage("Windows MDM profiles are disabled");
        verifyNoMoreInteractions(statuses);
    }

    @Test
    void leavesOptionalDeviceAndCustomerFieldsEmptyWhenTheFlagIsOff() {
        when(availability.isEnabled()).thenReturn(false);

        assertThat(dashboard.findWindowsDeviceProfiles(pc(OsType.WINDOWS), TECHNICIAN)).isEmpty();
        assertThat(dashboard.loadCustomerEnrolledWindowsDeviceCount(null, TECHNICIAN, ignored -> {
            throw new AssertionError("Enrollment counts must not load");
        })).isCompletedWithValue(null);
    }

    @Test
    void readsTheProfilesOfAWindowsPc() {
        Instant updatedAt = Instant.parse("2026-12-11T10:00:00Z");
        when(statuses.deviceRows(TENANT, "pc-1", "customer-1")).thenReturn(List.of(
                new Row("fleet-uuid", PROFILE, "Camera off", "pc-1", null, FAILED, "Refused", updatedAt)));

        List<DeviceProfile> found = dashboard.findWindowsDeviceProfiles(pc(OsType.WINDOWS), TECHNICIAN);

        assertThat(found).containsExactly(new DeviceProfile(PROFILE, "pc-1", "Camera off", FAILED, "Refused", updatedAt));
    }

    @Test
    void listsTheBuiltInDiskEncryptionProfileFirstWhileThePcMustEncrypt() {
        Instant updatedAt = Instant.parse("2026-12-11T10:00:00Z");
        Machine pc = pc(OsType.WINDOWS);
        pc.setStatus(DeviceStatus.ONLINE);
        pc.setMdmEnrollment(DeviceMdmEnrollment.builder().state(DeviceMdmEnrollmentState.MANAGED).build());
        pc.setDiskEncryption(DeviceDiskEncryption.builder().required(true).error("TPM not found")
                .requirementUpdatedAt(updatedAt).build());
        when(statuses.deviceRows(TENANT, "pc-1", "customer-1")).thenReturn(List.of(
                new Row("fleet-uuid", PROFILE, "Camera off", "pc-1", null, VERIFIED, null, updatedAt)));

        List<DeviceProfile> found = dashboard.findWindowsDeviceProfiles(pc, TECHNICIAN);

        assertThat(found).containsExactly(
                new DeviceProfile(null, "pc-1", "Disk encryption", FAILED, "TPM not found", updatedAt),
                new DeviceProfile(PROFILE, "pc-1", "Camera off", VERIFIED, null, updatedAt));
    }

    @Test
    void leavesTheBuiltInDiskEncryptionProfileOutWhenThePcNeedNotEncrypt() {
        Machine pc = pc(OsType.WINDOWS);
        pc.setStatus(DeviceStatus.ONLINE);
        pc.setMdmEnrollment(DeviceMdmEnrollment.builder().state(DeviceMdmEnrollmentState.MANAGED).build());
        pc.setDiskEncryption(DeviceDiskEncryption.builder().required(false).build());
        when(statuses.deviceRows(TENANT, "pc-1", "customer-1")).thenReturn(List.of());

        assertThat(dashboard.findWindowsDeviceProfiles(pc, TECHNICIAN)).isEmpty();
    }

    @Test
    void refusesTheProfilesOfAPcToAnAgent() {
        AuthPrincipal agent = AuthPrincipal.builder().id("pc-1").tenantId(TENANT).actorType(ActorType.AGENT).build();

        assertThatThrownBy(() -> dashboard.findWindowsDeviceProfiles(pc(OsType.WINDOWS), agent))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoMoreInteractions(statuses);
    }

    @Test
    void refusesTheProfilesOfAPcToAnotherTenantsUser() {
        AuthPrincipal foreign = AuthPrincipal.builder().id("technician").tenantId("other").actorType(ActorType.ADMIN).build();

        assertThatThrownBy(() -> dashboard.findWindowsDeviceProfiles(pc(OsType.WINDOWS), foreign))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoMoreInteractions(statuses);
    }

    @Test
    void readsNoProfilesForAnotherOs() {
        assertThat(dashboard.findWindowsDeviceProfiles(pc(OsType.MAC_OS), TECHNICIAN)).isEmpty();

        verifyNoMoreInteractions(statuses);
    }

    @Test
    void pageUsesTheVisibleEdgesWhenTheLookaheadCrossesStatusGroups() {
        when(statuses.page(TENANT, PROFILE, List.of(FAILED), List.of(), "previous", 3))
                .thenReturn(List.of(row("failed", FAILED)));
        when(statuses.page(TENANT, PROFILE, OTHER_STATUSES, List.of(), "", 2))
                .thenReturn(List.of(row("pending", PENDING), row("lookahead", VERIFIED)));

        var page = dashboard.getWindowsProfileDevicePage(PROFILE, List.of(), 2, CursorCodec.encode("0:previous"), TECHNICIAN);

        assertThat(page.getEdges()).extracting(edge -> edge.getNode().status()).containsExactly(FAILED, PENDING);
        assertThat(CursorCodec.decode(page.getPageInfo().getStartCursor().getValue())).isEqualTo("0:failed");
        assertThat(CursorCodec.decode(page.getPageInfo().getEndCursor().getValue())).isEqualTo("1:pending");
        assertThat(page.getPageInfo().isHasPreviousPage()).isTrue();
        assertThat(page.getPageInfo().isHasNextPage()).isTrue();
    }

    @Test
    void firstPageExactlyFullHasNoNextOrPreviousPage() {
        when(statuses.page(TENANT, PROFILE, List.of(FAILED), List.of(), "", 3)).thenReturn(List.of(row("failed", FAILED)));
        when(statuses.page(TENANT, PROFILE, OTHER_STATUSES, List.of(), "", 2)).thenReturn(List.of(row("pending", PENDING)));

        var page = dashboard.getWindowsProfileDevicePage(PROFILE, List.of(), 2, null, TECHNICIAN);

        assertThat(page.getEdges()).extracting(edge -> edge.getNode().status()).containsExactly(FAILED, PENDING);
        assertThat(page.getPageInfo().isHasPreviousPage()).isFalse();
        assertThat(page.getPageInfo().isHasNextPage()).isFalse();
    }

    @Test
    void emptyPageAfterACursorHasNullBoundaryCursorsAndNoNextPage() {
        when(statuses.page(TENANT, PROFILE, OTHER_STATUSES, List.of(), "last", 3)).thenReturn(List.of());

        var page = dashboard.getWindowsProfileDevicePage(PROFILE, List.of(), 2, CursorCodec.encode("1:last"), TECHNICIAN);

        assertThat(page.getEdges()).isEmpty();
        assertThat(page.getPageInfo().getStartCursor()).isNull();
        assertThat(page.getPageInfo().getEndCursor()).isNull();
        assertThat(page.getPageInfo().isHasPreviousPage()).isTrue();
        assertThat(page.getPageInfo().isHasNextPage()).isFalse();
        verify(statuses).page(TENANT, PROFILE, OTHER_STATUSES, List.of(), "last", 3);
        verifyNoMoreInteractions(statuses);
    }

    private static Row row(String machineId, WindowsProfileStatus status) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return new Row(PROFILE, null, null, machineId, machine, status, null, null);
    }

    private static Machine pc(OsType osType) {
        Machine machine = new Machine();
        machine.setTenantId(TENANT);
        machine.setMachineId("pc-1");
        machine.setOrganizationId("customer-1");
        machine.setOsType(osType);
        return machine;
    }
}
