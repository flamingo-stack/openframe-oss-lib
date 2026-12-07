package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.mapper.OsUpdatePolicyTurnOnResponseMapper;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyTurnOnServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final List<String> EVERY_ORGANIZATION = List.of();
    private static final String STORED_POLICY_ID = "policy-1";
    private static final String NEW_POLICY_ID = "policy-2";
    private static final Long STORED_VERSION = 4L;
    private static final Instant CREATED_AT = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-10-02T08:30:00Z");
    private static final String CHANGED_MEANWHILE = "The policies or their devices changed meanwhile: ask again";

    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyTurnOnPlanner osUpdatePolicyTurnOnPlanner;
    @Mock private OsUpdatePolicyTurnOnResponseMapper osUpdatePolicyTurnOnResponseMapper;
    @Spy private OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper = new OsUpdatePolicyResponseMapper();

    @InjectMocks private OsUpdatePolicyTurnOnService osUpdatePolicyTurnOnService;

    private DeviceOsState deviceOfTheOrganization;
    private DeviceOsState deviceOfAnotherOrganization;
    private DeviceOsState deviceInNoOrganization;
    private List<DeviceOsState> tenantDeviceOsStates;
    private OsUpdatePolicy storedPolicy;
    private OsUpdatePolicy newPolicy;
    private List<OsUpdatePolicy> osUpdatePolicies;

    @BeforeEach
    void setUp() {
        deviceOfTheOrganization =
                DeviceOsState.builder().machineId("machine-1").organizationId(ORGANIZATION_ID).build();
        deviceOfAnotherOrganization =
                DeviceOsState.builder().machineId("machine-2").organizationId(OTHER_ORGANIZATION_ID).build();
        deviceInNoOrganization = DeviceOsState.builder().machineId("machine-3").build();
        tenantDeviceOsStates = List.of(deviceOfTheOrganization, deviceOfAnotherOrganization, deviceInNoOrganization);
        storedPolicy = OsUpdatePolicy.builder()
                .id(STORED_POLICY_ID)
                .version(STORED_VERSION)
                .tenantId(TENANT_ID)
                .name("Laptops")
                .machineIds(List.of("machine-9"))
                .createdAt(CREATED_AT)
                .updatedAt(UPDATED_AT)
                .build();
        newPolicy = OsUpdatePolicy.builder().name("Servers").enabled(true).machineIds(List.of("machine-2")).build();
        osUpdatePolicies = List.of(storedPolicy);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void preview_noOrganizationAsked_everyDeviceOfTheTenantPlannedAndNothingSaved(List<String> organizationIds) {
        // setup
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan();
        OsUpdatePolicyTurnOnPreviewResponse previewOfThePlan = new OsUpdatePolicyTurnOnPreviewResponse();
        stubDevicesAndPoliciesOfTheTenant();
        when(osUpdatePolicyTurnOnPlanner.plan(tenantDeviceOsStates, tenantDeviceOsStates, osUpdatePolicies))
                .thenReturn(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan))
                .thenReturn(previewOfThePlan);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview = osUpdatePolicyTurnOnService.preview(organizationIds);

        // verifications
        assertThat(preview).isSameAs(previewOfThePlan);
        verify(osUpdatePolicyRepository).findByTenantIdOrderByCreatedAtAsc(TENANT_ID);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
    }

    @Test
    void preview_organizationsAsked_onlyTheirDevicesPlacedAndThePoliciesCountedOverTheWholeTenant() {
        // setup
        List<String> organizationIds = Arrays.asList(ORGANIZATION_ID);
        List<DeviceOsState> askedDeviceOsStates = List.of(deviceOfTheOrganization);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan();
        OsUpdatePolicyTurnOnPreviewResponse previewOfThePlan = new OsUpdatePolicyTurnOnPreviewResponse();
        stubDevicesAndPoliciesOfTheTenant();
        when(osUpdatePolicyTurnOnPlanner.plan(askedDeviceOsStates, tenantDeviceOsStates, osUpdatePolicies))
                .thenReturn(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan))
                .thenReturn(previewOfThePlan);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview = osUpdatePolicyTurnOnService.preview(organizationIds);

        // verifications
        assertThat(preview).isSameAs(previewOfThePlan);
    }

    @Test
    void turnOn_storedPolicyTarget_addedDevicesAfterTheDevicesItNamedAndOnlyItsUpdateTimeChanged() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-3");
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(target(storedPolicy, addedMachineIds));
        stubPlan(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyRepository.save(storedPolicy)).thenReturn(storedPolicy);

        // execution
        osUpdatePolicyTurnOnService.turnOn(EVERY_ORGANIZATION);

        // verifications
        Instant now = Instant.now();
        verify(osUpdatePolicyRepository).save(storedPolicy);
        assertThat(storedPolicy)
                .returns(STORED_POLICY_ID, OsUpdatePolicy::getId)
                .returns(STORED_VERSION, OsUpdatePolicy::getVersion)
                .returns(TENANT_ID, OsUpdatePolicy::getTenantId)
                .returns(CREATED_AT, OsUpdatePolicy::getCreatedAt)
                .returns(List.of("machine-9", "machine-1", "machine-3"), OsUpdatePolicy::getMachineIds);
        assertThat(storedPolicy.getUpdatedAt()).isCloseTo(now, within(1, ChronoUnit.MINUTES));
    }

    @Test
    void turnOn_storedPolicyOfTheOldShapeWithoutADeviceList_addedDevicesBecomeItsDevices() {
        // setup
        List<String> addedMachineIds = List.of("machine-1");
        storedPolicy.setMachineIds(null);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(target(storedPolicy, addedMachineIds));
        stubPlan(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyRepository.save(storedPolicy)).thenReturn(storedPolicy);

        // execution
        osUpdatePolicyTurnOnService.turnOn(EVERY_ORGANIZATION);

        // verifications
        verify(osUpdatePolicyRepository).save(storedPolicy);
        assertThat(storedPolicy.getMachineIds()).containsExactly("machine-1");
    }

    @Test
    void turnOn_newPolicyTarget_savedForTheTenantWithItsDevicesAndBothDates() {
        // setup
        List<String> addedMachineIds = List.of("machine-2");
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = plan(target(newPolicy, addedMachineIds));
        stubPlan(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyRepository.save(newPolicy)).thenReturn(newPolicy);

        // execution
        osUpdatePolicyTurnOnService.turnOn(EVERY_ORGANIZATION);

        // verifications
        Instant now = Instant.now();
        verify(osUpdatePolicyRepository).save(newPolicy);
        assertThat(newPolicy)
                .returns(null, OsUpdatePolicy::getId)
                .returns(TENANT_ID, OsUpdatePolicy::getTenantId)
                .returns(addedMachineIds, OsUpdatePolicy::getMachineIds);
        assertThat(newPolicy.getCreatedAt()).isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(newPolicy.getUpdatedAt()).isEqualTo(newPolicy.getCreatedAt());
    }

    @Test
    void turnOn_storedAndNewTargets_thePoliciesTheRepositorySavedReturnedInTheOrderOfThePlan() {
        // setup
        OsUpdatePolicy savedStoredPolicy = OsUpdatePolicy.builder().id(STORED_POLICY_ID).name("Laptops").build();
        OsUpdatePolicy savedNewPolicy = OsUpdatePolicy.builder().id(NEW_POLICY_ID).name("Servers").build();
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                plan(target(storedPolicy, List.of("machine-1")), target(newPolicy, List.of("machine-2")));
        stubPlan(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyRepository.save(storedPolicy)).thenReturn(savedStoredPolicy);
        when(osUpdatePolicyRepository.save(newPolicy)).thenReturn(savedNewPolicy);

        // execution
        List<OsUpdatePolicyResponse> joinedPolicies = osUpdatePolicyTurnOnService.turnOn(EVERY_ORGANIZATION);

        // verifications
        assertThat(joinedPolicies)
                .extracting(OsUpdatePolicyResponse::getId)
                .containsExactly(STORED_POLICY_ID, NEW_POLICY_ID);
    }

    @ParameterizedTest
    @MethodSource("failuresOfAChangeMeanwhile")
    void turnOn_policyOrDeviceChangedMeanwhile_conflictAndThePoliciesSavedBeforeItStay(
            RuntimeException changedMeanwhile) {
        // setup
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                plan(target(storedPolicy, List.of("machine-1")), target(newPolicy, List.of("machine-2")));
        stubPlan(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyRepository.save(storedPolicy)).thenReturn(storedPolicy);
        when(osUpdatePolicyRepository.save(newPolicy)).thenThrow(changedMeanwhile);

        // execution
        OsUpdatePolicyConflictException ex = assertThrows(OsUpdatePolicyConflictException.class,
                () -> osUpdatePolicyTurnOnService.turnOn(EVERY_ORGANIZATION));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(CHANGED_MEANWHILE);
        verify(osUpdatePolicyRepository).save(storedPolicy);
    }

    @Test
    void turnOn_noDeviceToPlace_noPolicyAndNothingSaved() {
        // setup
        OsUpdatePolicyTurnOnPlan nothingToDo = plan();
        stubPlan(nothingToDo);

        // execution
        List<OsUpdatePolicyResponse> joinedPolicies = osUpdatePolicyTurnOnService.turnOn(EVERY_ORGANIZATION);

        // verifications
        assertThat(joinedPolicies).isEmpty();
        verify(osUpdatePolicyRepository).findByTenantIdOrderByCreatedAtAsc(TENANT_ID);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
    }

    private static Stream<RuntimeException> failuresOfAChangeMeanwhile() {
        return Stream.of(
                new DuplicateKeyException("tenant_machine"),
                new OptimisticLockingFailureException("policy changed meanwhile"));
    }

    private void stubDevicesAndPoliciesOfTheTenant() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findPlacementFieldsByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(tenantDeviceOsStates);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID)).thenReturn(osUpdatePolicies);
    }

    private void stubPlan(OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan) {
        stubDevicesAndPoliciesOfTheTenant();
        when(osUpdatePolicyTurnOnPlanner.plan(tenantDeviceOsStates, tenantDeviceOsStates, osUpdatePolicies))
                .thenReturn(osUpdatePolicyTurnOnPlan);
    }

    private static OsUpdatePolicyTurnOnPlan plan(OsUpdatePolicyTurnOnTarget... targets) {
        return OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of(targets))
                .notManageableDeviceOsStates(List.of())
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();
    }

    private static OsUpdatePolicyTurnOnTarget target(OsUpdatePolicy osUpdatePolicy, List<String> addedMachineIds) {
        return OsUpdatePolicyTurnOnTarget.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .addedMachineIds(addedMachineIds)
                .build();
    }
}
