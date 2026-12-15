package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.DiskEncryptionDevicePage;
import com.openframe.api.dto.mdm.DiskEncryptionDevicePage.Entry;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.mapper.DeviceMdmResponseMapper;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.organization.OrganizationStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.mdm.DiskEncryptionDeviceRepository;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.openframe.data.document.device.DiskEncryptionState.ENCRYPTED;
import static com.openframe.data.document.device.DiskEncryptionState.FAILED;
import static com.openframe.data.document.device.DiskEncryptionState.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WindowsDiskEncryptionDevicesTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String NORTHWIND = "org-northwind";
    private static final String HARBOR = "org-harbor";
    private static final String DELETED = "org-deleted";
    private static final Set<String> REQUIRED = Set.of(NORTHWIND, HARBOR);
    private static final Set<DiskEncryptionState> OTHERS = Set.of(ENCRYPTED, DiskEncryptionState.ENCRYPTING,
            DiskEncryptionState.VERIFYING, PENDING, DiskEncryptionState.NOT_REQUIRED);

    @Mock private DiskEncryptionDeviceRepository deviceRepository;
    @Mock private WindowsDiskEncryptionSettingsRepository settingsRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    private WindowsDiskEncryptionDevices devices;

    @BeforeEach
    void setUp() {
        DiskEncryptionOrganizations organizations = new DiskEncryptionOrganizations(organizationRepository,
                deviceRepository, tenantIdProvider);
        devices = new WindowsDiskEncryptionDevices(deviceRepository, settingsRepository, organizations,
                new DeviceMdmResponseMapper(), tenantIdProvider);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        WindowsDiskEncryptionSettings settings = WindowsDiskEncryptionSettings.builder()
                .organizationIds(List.of(NORTHWIND, HARBOR, DELETED)).build();
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings));
        when(organizationRepository.findByOrganizationIdIn(anySet())).thenReturn(List.of(
                organization(NORTHWIND, OrganizationStatus.ACTIVE), organization(HARBOR, OrganizationStatus.ACTIVE),
                organization(DELETED, OrganizationStatus.DELETED)));
    }

    @Test
    void page_failedPcsFirstThenTheRestOfTheRequiredOrganizations() {
        // setup
        Machine failed = machine("m-9", failed());
        Machine encrypted = machine("m-1", encrypted());
        when(deviceRepository.page(TENANT_ID, REQUIRED, Set.of(FAILED), null, 3)).thenReturn(List.of(failed));
        when(deviceRepository.page(TENANT_ID, REQUIRED, OTHERS, null, 2)).thenReturn(List.of(encrypted));
        when(deviceRepository.count(TENANT_ID, REQUIRED, DiskEncryptionStates.IN_MDM)).thenReturn(2L);

        // execution
        DiskEncryptionDevicePage page = devices.page(null, null, 2, null);

        // verifications
        assertThat(page.getEntries()).extracting(entry -> entry.getDevice().getMachine().getMachineId())
                .containsExactly("m-9", "m-1");
        assertThat(page.getEntries()).extracting(entry -> entry.getDevice().getState()).containsExactly(FAILED, ENCRYPTED);
        assertThat(page.getEntries().getFirst().getDevice().getError()).isEqualTo("TPM not found");
        assertThat(page.getEntries()).extracting(Entry::getCursor)
                .containsExactly(CursorCodec.encode("0:m-9"), CursorCodec.encode("1:m-1"));
        assertThat(page.isHasNextPage()).isFalse();
        assertThat(page.isHasPreviousPage()).isFalse();
        assertThat(page.getFilteredCount()).isEqualTo(2);
    }

    @Test
    void page_moreThanAPage_hasNextPageAndKeepsOnlyThePage() {
        // setup
        when(deviceRepository.page(TENANT_ID, REQUIRED, Set.of(FAILED), null, 2))
                .thenReturn(List.of(machine("m-1", failed()), machine("m-2", failed())));

        // execution
        DiskEncryptionDevicePage page = devices.page(null, null, 1, null);

        // verifications
        assertThat(page.getEntries()).hasSize(1);
        assertThat(page.isHasNextPage()).isTrue();
        verify(deviceRepository, never()).page(eq(TENANT_ID), any(), eq(OTHERS), any(), anyInt());
    }

    @Test
    void page_cursorInTheOtherGroup_skipsTheFailedPcsAndContinuesAfterIt() {
        // setup
        String after = CursorCodec.encode("1:m-4");
        when(deviceRepository.page(TENANT_ID, REQUIRED, OTHERS, "m-4", 51)).thenReturn(List.of(machine("m-5", encrypted())));

        // execution
        DiskEncryptionDevicePage page = devices.page(null, null, null, after);

        // verifications
        assertThat(page.getEntries()).extracting(entry -> entry.getDevice().getMachine().getMachineId())
                .containsExactly("m-5");
        assertThat(page.isHasPreviousPage()).isTrue();
        verify(deviceRepository, never()).page(eq(TENANT_ID), any(), eq(Set.of(FAILED)), any(), anyInt());
    }

    @Test
    void page_cursorInTheFailedGroup_continuesTheFailedPcsThenStartsTheOthers() {
        // setup
        String after = CursorCodec.encode("0:m-4");
        when(deviceRepository.page(TENANT_ID, REQUIRED, Set.of(FAILED), "m-4", 51)).thenReturn(List.of());

        // execution
        devices.page(null, null, null, after);

        // verifications
        verify(deviceRepository).page(TENANT_ID, REQUIRED, OTHERS, null, 51);
    }

    @Test
    void page_filteredByOrganizationAndState_onlyRequiredOrganizationsAndStatesInMdm() {
        // execution
        devices.page(List.of(HARBOR, "org-not-required"), List.of(PENDING, DiskEncryptionState.NOT_MANAGED), 10, null);

        // verifications
        verify(deviceRepository).page(TENANT_ID, Set.of(HARBOR), Set.of(PENDING), null, 11);
        verify(deviceRepository).count(TENANT_ID, Set.of(HARBOR), Set.of(PENDING));
        verify(deviceRepository, never()).page(eq(TENANT_ID), any(), eq(Set.of(FAILED)), isNull(), anyInt());
    }

    @Test
    void page_invalidCursorOrPageSize_refused() {
        assertThatThrownBy(() -> devices.page(null, null, null, CursorCodec.encode("m-4")))
                .isInstanceOf(BadRequestException.class)
                .hasMessage(WindowsDiskEncryptionDevices.INVALID_CURSOR);
        assertThatThrownBy(() -> devices.page(null, null, 0, null)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> devices.page(null, null, WindowsDiskEncryptionDevices.MAX_PAGE_SIZE + 1, null))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void page_largestAndSmallestPage_accepted() {
        // execution
        devices.page(null, null, WindowsDiskEncryptionDevices.MAX_PAGE_SIZE, null);
        devices.page(null, null, 1, null);

        // verifications
        verify(deviceRepository).page(TENANT_ID, REQUIRED, Set.of(FAILED), null, WindowsDiskEncryptionDevices.MAX_PAGE_SIZE + 1);
        verify(deviceRepository).page(TENANT_ID, REQUIRED, Set.of(FAILED), null, 2);
    }

    @Test
    void countByState_countsEachStateOfTheGivenOrganizations() {
        // setup
        Arrays.stream(DiskEncryptionState.values()).forEach(state ->
                when(deviceRepository.count(TENANT_ID, List.of(NORTHWIND), Set.of(state))).thenReturn((long) state.ordinal()));

        // execution
        Map<DiskEncryptionState, Integer> counts = devices.countByState(List.of(NORTHWIND));

        // verifications
        assertThat(counts).containsOnlyKeys(ENCRYPTED, DiskEncryptionState.ENCRYPTING, DiskEncryptionState.VERIFYING,
                PENDING, FAILED);
        assertThat(counts.get(FAILED)).isEqualTo(FAILED.ordinal());
    }

    private static Machine machine(String machineId, DeviceDiskEncryption encryption) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setOsType(OsType.WINDOWS);
        machine.setStatus(DeviceStatus.ONLINE);
        machine.setMdmEnrollment(DeviceMdmEnrollment.builder().state(DeviceMdmEnrollmentState.MANAGED).build());
        machine.setDiskEncryption(encryption);
        return machine;
    }

    private static DeviceDiskEncryption failed() {
        return DeviceDiskEncryption.builder().required(true).error("TPM not found").build();
    }

    private static DeviceDiskEncryption encrypted() {
        return DeviceDiskEncryption.builder().required(true)
                .conversionStatus(BitLockerConversionStatus.FULLY_ENCRYPTED).recoveryKeyStored(true).build();
    }

    private static Organization organization(String organizationId, OrganizationStatus status) {
        Organization organization = new Organization();
        organization.setOrganizationId(organizationId);
        organization.setStatus(status);
        return organization;
    }
}
