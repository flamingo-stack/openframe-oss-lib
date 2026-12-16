package com.openframe.api.service.mdm;

import com.openframe.api.dto.shared.FailedFirstCursor;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceState;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.Row;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static com.openframe.data.document.device.BitLockerConversionStatus.FULLY_DECRYPTED;
import static com.openframe.data.document.device.BitLockerConversionStatus.FULLY_ENCRYPTED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFYING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsMdmProfileReaderTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String PROFILE_ID = "profile-1";
    private static final Instant ENROLLED_AT = Instant.parse("2026-12-14T08:00:00Z");
    private static final Instant REQUIRED_AT = Instant.parse("2026-12-15T10:00:00Z");

    @Mock private WindowsMdmProfileService profiles;
    @Mock private WindowsProfileStatusReadRepository statuses;
    @Mock private MachineRepository machines;
    @Mock private TenantIdProvider tenants;
    @Mock private WindowsMdmProfileViewMapper mapper;

    private WindowsMdmProfileReader reader;

    @BeforeEach
    void setUp() {
        reader = new WindowsMdmProfileReader(profiles, statuses, machines, tenants, mapper);
    }

    @Test
    void deviceProfiles_encryptionFailed_listsDiskEncryptionFirstWithItsError() {
        // setup
        Machine machine = managed(TENANT_ID, encryption(true, FULLY_DECRYPTED, "TPM not found"));
        Row wifi = row("Office Wi-Fi");
        DeviceProfile wifiProfile = new DeviceProfile("profile-1", MACHINE_ID, "Office Wi-Fi", VERIFIED, null, REQUIRED_AT);
        when(tenants.getTenantId()).thenReturn(TENANT_ID);
        when(statuses.deviceRows(TENANT_ID, MACHINE_ID, ORGANIZATION_ID)).thenReturn(List.of(wifi, row(" ")));
        when(mapper.toDeviceProfile(wifi)).thenReturn(wifiProfile);

        // execution
        List<DeviceProfile> result = reader.deviceProfiles(machine);

        // verifications
        assertThat(result).containsExactly(new DeviceProfile(null, MACHINE_ID,
                WindowsMdmProfileReader.DISK_ENCRYPTION_PROFILE, FAILED, "TPM not found", REQUIRED_AT), wifiProfile);
    }

    @Test
    void deviceProfiles_encryptedWithKey_verifiedWithoutTheOldError() {
        // setup
        DeviceDiskEncryption encryption = encryption(true, FULLY_ENCRYPTED, "TPM not found");
        encryption.setRecoveryKeyStored(true);
        Machine machine = managed(TENANT_ID, encryption);
        when(tenants.getTenantId()).thenReturn(TENANT_ID);
        when(statuses.deviceRows(TENANT_ID, MACHINE_ID, ORGANIZATION_ID)).thenReturn(List.of());

        // execution
        List<DeviceProfile> result = reader.deviceProfiles(machine);

        // verifications
        assertThat(result).containsExactly(new DeviceProfile(null, MACHINE_ID,
                WindowsMdmProfileReader.DISK_ENCRYPTION_PROFILE, VERIFIED, null, REQUIRED_AT));
    }

    @Test
    void deviceProfiles_encryptionNotRequired_noDiskEncryptionRow() {
        // setup
        Machine machine = managed(TENANT_ID, encryption(false, FULLY_ENCRYPTED, null));
        when(tenants.getTenantId()).thenReturn(TENANT_ID);
        when(statuses.deviceRows(TENANT_ID, MACHINE_ID, ORGANIZATION_ID)).thenReturn(List.of());

        // execution
        List<DeviceProfile> result = reader.deviceProfiles(machine);

        // verifications
        assertThat(result).isEmpty();
    }

    @Test
    void deviceProfiles_pcOfAnotherTenant_nothingIsRead() {
        // setup
        Machine machine = managed("tenant-2", encryption(true, FULLY_DECRYPTED, "TPM not found"));
        when(tenants.getTenantId()).thenReturn(TENANT_ID);

        // execution
        List<DeviceProfile> result = reader.deviceProfiles(machine);

        // verifications
        assertThat(result).isEmpty();
        verify(statuses, never()).deviceRows(anyString(), anyString(), anyString());
    }

    @Test
    void devicesPage_cursorNotIssuedByTheList_refused() {
        // execution & verifications
        assertThatThrownBy(() -> reader.devicesPage("profile-1", List.of(), "not-a-cursor", 20))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Invalid MDM profile device cursor");
        verifyNoInteractions(profiles, statuses);
    }

    @Test
    void devicesPage_firstPage_readsFailedPcsBeforeTheOthers() {
        // setup
        Row failed = row("Wi-Fi");
        Row verified = row("VPN");
        when(profiles.get(PROFILE_ID)).thenReturn(profile());
        when(statuses.page(TENANT_ID, PROFILE_ID, List.of(FAILED), List.of(), "", 2)).thenReturn(List.of(failed));
        when(statuses.page(TENANT_ID, PROFILE_ID, List.of(VERIFIED, VERIFYING, PENDING), List.of(), "", 1))
                .thenReturn(List.of(verified));
        DeviceState failedState = new DeviceState(PROFILE_ID, null, FAILED, null, REQUIRED_AT);
        DeviceState verifiedState = new DeviceState(PROFILE_ID, null, VERIFIED, null, REQUIRED_AT);
        when(mapper.toDeviceState(failed)).thenReturn(failedState);
        when(mapper.toDeviceState(verified)).thenReturn(verifiedState);

        // execution
        List<DeviceState> page = reader.devicesPage(PROFILE_ID, List.of(), null, 2);

        // verifications
        assertThat(page).containsExactly(failedState, verifiedState);
    }

    @Test
    void devicesPage_failedPcsFillThePage_othersAreNotRead() {
        // setup
        Row failed = row("Wi-Fi");
        when(profiles.get(PROFILE_ID)).thenReturn(profile());
        when(statuses.page(TENANT_ID, PROFILE_ID, List.of(FAILED), List.of(), "pc-0", 1)).thenReturn(List.of(failed));
        DeviceState failedState = new DeviceState(PROFILE_ID, null, FAILED, null, REQUIRED_AT);
        when(mapper.toDeviceState(failed)).thenReturn(failedState);

        // execution
        List<DeviceState> page = reader.devicesPage(PROFILE_ID, null, FailedFirstCursor.of(true, "pc-0"), 1);

        // verifications
        assertThat(page).containsExactly(failedState);
        verify(statuses, never()).page(eq(TENANT_ID), eq(PROFILE_ID), eq(List.of(VERIFIED, VERIFYING, PENDING)),
                anyList(), anyString(), anyInt());
    }

    @Test
    void devicesPage_cursorPastTheFailedPcs_readsOnlyTheOthersAfterIt() {
        // setup
        when(profiles.get(PROFILE_ID)).thenReturn(profile());
        when(statuses.page(TENANT_ID, PROFILE_ID, List.of(VERIFIED, VERIFYING, PENDING), List.of(), "pc-5", 3)).thenReturn(List.of());

        // execution
        List<DeviceState> page = reader.devicesPage(PROFILE_ID, List.of(), FailedFirstCursor.of(false, "pc-5"), 3);

        // verifications
        assertThat(page).isEmpty();
        verify(statuses, never()).page(eq(TENANT_ID), eq(PROFILE_ID), eq(List.of(FAILED)), anyList(), anyString(), anyInt());
    }

    @Test
    void devicesPage_filterWithoutFailed_skipsTheFailedGroup() {
        // setup
        when(profiles.get(PROFILE_ID)).thenReturn(profile());
        when(statuses.page(TENANT_ID, PROFILE_ID, List.of(VERIFIED), List.of(), "", 3)).thenReturn(List.of());

        // execution
        List<DeviceState> page = reader.devicesPage(PROFILE_ID, List.of(VERIFIED), null, 3);

        // verifications
        assertThat(page).isEmpty();
        verify(statuses, never()).page(eq(TENANT_ID), eq(PROFILE_ID), eq(List.of(FAILED)), anyList(), anyString(), anyInt());
    }

    @Test
    void devicesPage_onlyFailedRequested_readsNoOtherGroup() {
        // setup
        when(profiles.get(PROFILE_ID)).thenReturn(profile());
        when(statuses.page(TENANT_ID, PROFILE_ID, List.of(FAILED), List.of(), "", 3)).thenReturn(List.of());

        // execution
        List<DeviceState> page = reader.devicesPage(PROFILE_ID, List.of(FAILED), null, 3);

        // verifications
        assertThat(page).isEmpty();
        verify(statuses).page(TENANT_ID, PROFILE_ID, List.of(FAILED), List.of(), "", 3);
        verifyNoMoreInteractions(statuses);
    }

    @Test
    void sortKey_failedPc_sortsInTheFailedGroup() {
        // setup
        Machine machine = managed(TENANT_ID, null);

        // execution
        String failed = new DeviceState("profile-1", machine, FAILED, "error", REQUIRED_AT).sortKey();
        String verified = new DeviceState("profile-1", machine, VERIFIED, null, REQUIRED_AT).sortKey();

        // verifications
        assertThat(failed).isEqualTo(FailedFirstCursor.of(true, MACHINE_ID));
        assertThat(verified).isEqualTo(FailedFirstCursor.of(false, MACHINE_ID));
    }

    private static Machine managed(String tenantId, DeviceDiskEncryption encryption) {
        Machine machine = new Machine();
        machine.setTenantId(tenantId);
        machine.setMachineId(MACHINE_ID);
        machine.setOrganizationId(ORGANIZATION_ID);
        machine.setOsType(OsType.WINDOWS);
        machine.setStatus(DeviceStatus.ONLINE);
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment();
        enrollment.setState(DeviceMdmEnrollmentState.MANAGED);
        enrollment.setFleetUpdatedAt(ENROLLED_AT);
        machine.setMdmEnrollment(enrollment);
        machine.setDiskEncryption(encryption);
        return machine;
    }

    private static DeviceDiskEncryption encryption(boolean required, BitLockerConversionStatus conversion, String error) {
        return DeviceDiskEncryption.builder()
                .required(required)
                .conversionStatus(conversion)
                .error(error)
                .requirementUpdatedAt(REQUIRED_AT)
                .build();
    }

    private static WindowsMdmProfile profile() {
        return WindowsMdmProfile.builder().id(PROFILE_ID).tenantId(TENANT_ID).build();
    }

    private static Row row(String profileName) {
        return new Row("uuid", "profile-1", profileName, MACHINE_ID, null, VERIFIED, null, REQUIRED_AT);
    }
}
