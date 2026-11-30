package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.exception.OsUpdatePolicyNotFoundException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OsUpdatePolicyServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final Instant CREATED_AT = Instant.parse("2026-10-01T00:00:00Z");

    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private OsUpdatePolicyValidator osUpdatePolicyValidator;
    @Mock private DeviceService deviceService;
    @Captor private ArgumentCaptor<OsUpdatePolicy> savedOsUpdatePolicy;

    private OsUpdatePolicyService osUpdatePolicyService;
    private OsUpdatePolicy laptopsPolicy;
    private OsUpdatePolicy kiosksPolicy;
    private OsUpdatePolicyCommand command;

    @BeforeEach
    void setUp() {
        osUpdatePolicyService = new OsUpdatePolicyService(tenantIdProvider, osUpdatePolicyRepository,
                osUpdatePolicyValidator, new OsUpdatePolicyResponseMapper(), deviceService);
        laptopsPolicy = policy("policy-laptops", "Laptops", List.of("machine-2"));
        kiosksPolicy = policy("policy-kiosks", "Kiosks", List.of("machine-1"));
        command = OsUpdatePolicyCommand.builder()
                .name("Servers")
                .machineIds(List.of("machine-3", "machine-4"))
                .build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy));
        when(osUpdatePolicyRepository.findByTenantIdAndId(TENANT_ID, "policy-kiosks"))
                .thenReturn(Optional.of(kiosksPolicy));
        when(osUpdatePolicyRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createPolicy_validCommand_savesItForTheTenant() {
        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(command);

        // verifications
        verify(osUpdatePolicyValidator).validate(command, List.of(laptopsPolicy, kiosksPolicy));
        verify(osUpdatePolicyRepository).save(savedOsUpdatePolicy.capture());
        assertThat(savedOsUpdatePolicy.getValue().getTenantId()).isEqualTo(TENANT_ID);
        assertThat(savedOsUpdatePolicy.getValue().getCreatedAt()).isNotNull()
                .isEqualTo(savedOsUpdatePolicy.getValue().getUpdatedAt());
        assertThat(created.getName()).isEqualTo("Servers");
        assertThat(created.getMachineIds()).containsExactly("machine-3", "machine-4");
    }

    @Test
    void createPolicy_refusedByTheValidator_savesNothing() {
        // setup
        doThrow(new OsUpdatePolicyConflictException("conflict")).when(osUpdatePolicyValidator).validate(any(), any());

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.createPolicy(command))
                .isInstanceOf(OsUpdatePolicyConflictException.class);
        verify(osUpdatePolicyRepository, never()).save(any());
    }

    @Test
    void updatePolicy_existingPolicy_validatedAgainstTheOthersAndKeepsItsCreationTime() {
        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", command);

        // verifications
        verify(osUpdatePolicyValidator).validate(command, List.of(laptopsPolicy));
        assertThat(updated.getId()).isEqualTo("policy-kiosks");
        assertThat(updated.getName()).isEqualTo("Servers");
        assertThat(updated.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(updated.getUpdatedAt()).isAfter(CREATED_AT);
    }

    @Test
    void updatePolicy_unknownId_throwsNotFound() {
        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.updatePolicy("policy-x", command))
                .isInstanceOf(OsUpdatePolicyNotFoundException.class);
    }

    @Test
    void deletePolicy_existingPolicy_deletesIt() {
        // execution
        osUpdatePolicyService.deletePolicy("policy-kiosks");

        // verifications
        verify(osUpdatePolicyRepository).delete(kiosksPolicy);
    }

    @Test
    void findPolicyOfDevice_deviceNamedByAPolicy_thatPolicy() {
        // setup
        when(osUpdatePolicyRepository.findByTenantIdAndMachineIdsContaining(TENANT_ID, "machine-1"))
                .thenReturn(List.of(kiosksPolicy));

        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.findPolicyOfDevice("machine-1");

        // verifications
        assertThat(found.getId()).isEqualTo("policy-kiosks");
        verify(deviceService).verifyExists("machine-1");
    }

    @Test
    void findPolicyOfDevice_noPolicyNamesTheDevice_null() {
        // setup
        when(osUpdatePolicyRepository.findByTenantIdAndMachineIdsContaining(TENANT_ID, "machine-9"))
                .thenReturn(List.of());

        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.findPolicyOfDevice("machine-9");

        // verifications
        assertThat(found).isNull();
    }

    @Test
    void getPolicy_existingPolicy_itsResponse() {
        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.getPolicy("policy-kiosks");

        // verifications
        assertThat(found.getId()).isEqualTo("policy-kiosks");
    }

    @Test
    void getPolicy_unknownId_throwsNotFound() {
        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.getPolicy("policy-x"))
                .isInstanceOf(OsUpdatePolicyNotFoundException.class);
    }

    private static OsUpdatePolicy policy(String id, String name, List<String> machineIds) {
        return OsUpdatePolicy.builder()
                .id(id).tenantId(TENANT_ID).name(name).machineIds(machineIds)
                .createdAt(CREATED_AT).updatedAt(CREATED_AT)
                .build();
    }
}
