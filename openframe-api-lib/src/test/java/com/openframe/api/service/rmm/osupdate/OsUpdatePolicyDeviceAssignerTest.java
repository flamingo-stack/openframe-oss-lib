package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateRestartPrompt;
import com.openframe.data.nats.osupdate.OsUpdatePolicyStateService;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.OptimisticLockingFailureException;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OsUpdatePolicyDeviceAssignerTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String LAPTOPS_NAME_THE_DEVICE = "The policy 'Laptops' already names the devices machine-3";
    private static final String DEVICE_CHANGED_MEANWHILE = "A device changed meanwhile: ask again";

    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private OsUpdatePolicyValidator osUpdatePolicyValidator;
    @Mock private OsUpdateRestartPromptService osUpdateRestartPromptService;
    @Mock private OsUpdateDeliveryRefresher osUpdateDeliveryRefresher;
    @Mock private OsUpdatePolicyStateService osUpdatePolicyStateService;
    @InjectMocks private OsUpdatePolicyDeviceAssigner osUpdatePolicyDeviceAssigner;

    private OsUpdatePolicy laptopsPolicy;
    private OsUpdatePolicy kiosksPolicy;
    // What the tenant stores: machine-1 of the Kiosks policy, machine-2 of the Laptops policy, machine-3 and
    // machine-4 of no policy.
    private List<DeviceOsState> storedDeviceOsStates;

    @BeforeEach
    void setUp() {
        laptopsPolicy = OsUpdatePolicy.builder().id("policy-laptops").tenantId(TENANT_ID).name("Laptops").build();
        kiosksPolicy = OsUpdatePolicy.builder().id("policy-kiosks").tenantId(TENANT_ID).name("Kiosks").build();
        storedDeviceOsStates = List.of(
                deviceOsState("machine-1", "policy-kiosks"), deviceOsState("machine-2", "policy-laptops"),
                deviceOsState("machine-3", null), deviceOsState("machine-4", null));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy));
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(eq(TENANT_ID), any()))
                .thenAnswer(invocation -> storedDeviceOsStatesOfMachines(invocation.getArgument(1)));
    }

    @Test
    void assignDevices_devicesOfNoPolicy_theirStatesSavedWithThePolicy() {
        // setup
        List<DeviceOsState> assignedDeviceOsStates =
                List.of(storedDeviceOsState("machine-3"), storedDeviceOsState("machine-4"));

        // execution
        osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", List.of("machine-3", "machine-4"));

        // verifications
        verify(deviceOsStateRepository).saveAll(assignedDeviceOsStates);
        assertThat(assignedDeviceOsStates)
                .extracting(DeviceOsState::getOsUpdatePolicyId)
                .containsExactly("policy-kiosks", "policy-kiosks");
    }

    @Test
    void assignDevices_deviceThePolicyNamesAlready_savedWithIt() {
        // setup
        DeviceOsState namedDeviceOsState = storedDeviceOsState("machine-1");

        // execution
        osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", List.of("machine-1"));

        // verifications
        verify(deviceOsStateRepository).saveAll(List.of(namedDeviceOsState));
        assertThat(namedDeviceOsState.getOsUpdatePolicyId()).isEqualTo("policy-kiosks");
    }

    @Test
    void replaceAndMoveDevices_deviceOfAnotherPolicyAdded_joinsAndTheInstallsOfThatPolicyWithdrawn() {
        // setup
        DeviceOsState movedDeviceOsState = storedDeviceOsState("machine-2");
        DeviceOsState newDeviceOsState = storedDeviceOsState("machine-3");

        // execution
        osUpdatePolicyDeviceAssigner.replaceAndMoveDevices(
                "policy-kiosks", List.of("machine-2", "machine-3"), List.of());

        // verifications
        verify(deviceOsStateRepository).saveAll(List.of(movedDeviceOsState, newDeviceOsState));
        assertThat(List.of(movedDeviceOsState, newDeviceOsState))
                .extracting(DeviceOsState::getOsUpdatePolicyId)
                .containsExactly("policy-kiosks", "policy-kiosks");
        verify(osUpdateDeliveryRefresher)
                .withdrawOfPolicy(List.of("machine-2"), "the device moved to another policy");
        verifyNoInteractions(osUpdatePolicyValidator);
    }

    @Test
    void releaseDevices_devicesOfThePolicyAndOfAnother_onlyTheInstallsOfTheReleasedOnesWithdrawn() {
        // execution
        osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", List.of("machine-1", "machine-2"));

        // verifications
        verify(osUpdateDeliveryRefresher)
                .withdrawOfPolicy(List.of("machine-1"), "the device left the policy");
    }

    @Test
    void assignDevices_devicesOfNoPolicy_theirPolicyStateSentAfterTheSave() {
        // setup
        List<String> machineIds = List.of("machine-3", "machine-4");
        InOrder saveThenSend = inOrder(deviceOsStateRepository, osUpdatePolicyStateService);

        // execution
        osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", machineIds);

        // verifications
        saveThenSend.verify(deviceOsStateRepository).saveAll(any());
        saveThenSend.verify(osUpdatePolicyStateService).sendToDevices(machineIds);
    }

    @Test
    void releaseDevices_devicesOfThePolicyAndOfAnother_policyStateSentToTheReleasedOnesAfterTheSave() {
        // setup
        InOrder saveThenSend = inOrder(deviceOsStateRepository, osUpdatePolicyStateService);

        // execution
        osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", List.of("machine-1", "machine-2"));

        // verifications
        saveThenSend.verify(deviceOsStateRepository).saveAll(any());
        saveThenSend.verify(osUpdatePolicyStateService).sendToDevices(List.of("machine-1"));
    }

    @Test
    void assignDevices_noDevice_nothingReadOrSaved() {
        // execution
        osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", List.of());

        // verifications
        verifyNoInteractions(deviceOsStateRepository);
    }

    @Test
    void assignDevices_deviceAnotherPolicyTookMeanwhile_conflictNamingThatPolicyAndNoDeviceSaved() {
        // setup
        DeviceOsState takenDeviceOsState = storedDeviceOsState("machine-3");
        takenDeviceOsState.setOsUpdatePolicyId("policy-laptops");
        doThrow(new OsUpdatePolicyConflictException(LAPTOPS_NAME_THE_DEVICE))
                .when(osUpdatePolicyValidator)
                .verifyNoDeviceOfAnotherPolicy(List.of(takenDeviceOsState), List.of(laptopsPolicy));
        List<String> machineIds = List.of("machine-3", "machine-4");

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", machineIds))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(LAPTOPS_NAME_THE_DEVICE);
        verify(deviceOsStateRepository, never()).saveAll(any());
        assertThat(storedDeviceOsState("machine-4").getOsUpdatePolicyId()).isNull();
    }

    @Test
    void assignDevices_deviceOfAPolicyThatIsGoneAgain_conflictAndNoDeviceSaved() {
        // setup
        DeviceOsState takenDeviceOsState = storedDeviceOsState("machine-3");
        takenDeviceOsState.setOsUpdatePolicyId("policy-gone");
        List<String> machineIds = List.of("machine-3");

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", machineIds))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage("Another policy already names one of the devices");
        verify(osUpdatePolicyValidator)
                .verifyNoDeviceOfAnotherPolicy(List.of(takenDeviceOsState), List.of(laptopsPolicy));
        verify(deviceOsStateRepository, never()).saveAll(any());
    }

    @Test
    void assignDevices_deviceChangedBeforeItsSave_conflictThatSaysToAskAgain() {
        // setup
        when(deviceOsStateRepository.saveAll(any()))
                .thenThrow(new OptimisticLockingFailureException("device reported meanwhile"));
        List<String> machineIds = List.of("machine-3");

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", machineIds))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(DEVICE_CHANGED_MEANWHILE);
    }

    @Test
    void releaseDevices_devicesThePolicyNames_theirStatesSavedWithoutAPolicy() {
        // setup
        DeviceOsState namedDeviceOsState = storedDeviceOsState("machine-1");

        // execution
        osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", List.of("machine-1"));

        // verifications
        verify(deviceOsStateRepository).saveAll(List.of(namedDeviceOsState));
        assertThat(namedDeviceOsState.getOsUpdatePolicyId()).isNull();
    }

    @Test
    void releaseDevices_deviceAnotherPolicyTookMeanwhile_keepsThatPolicyAndIsNotSaved() {
        // setup
        DeviceOsState movedDeviceOsState = storedDeviceOsState("machine-1");
        movedDeviceOsState.setOsUpdatePolicyId("policy-laptops");

        // execution
        osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", List.of("machine-1"));

        // verifications
        verify(deviceOsStateRepository).saveAll(List.of());
        assertThat(movedDeviceOsState.getOsUpdatePolicyId()).isEqualTo("policy-laptops");
    }

    @Test
    void releaseDevices_noDevice_nothingReadOrSaved() {
        // execution
        osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", List.of());

        // verifications
        verifyNoInteractions(deviceOsStateRepository);
    }

    @Test
    void releaseDevices_deviceChangedBeforeItsSave_conflictThatSaysToAskAgain() {
        // setup
        when(deviceOsStateRepository.saveAll(any()))
                .thenThrow(new OptimisticLockingFailureException("device reported meanwhile"));
        List<String> machineIds = List.of("machine-1");

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", machineIds))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(DEVICE_CHANGED_MEANWHILE);
    }

    @Test
    void replaceDevices_devicesAddedAndRemoved_theAddedGetThePolicyAndTheRemovedLoseIt() {
        // setup
        DeviceOsState removedDeviceOsState = storedDeviceOsState("machine-1");
        List<DeviceOsState> addedDeviceOsStates =
                List.of(storedDeviceOsState("machine-3"), storedDeviceOsState("machine-4"));

        // execution
        osUpdatePolicyDeviceAssigner.replaceDevices(
                "policy-kiosks", List.of("machine-3", "machine-4"), List.of("machine-1"));

        // verifications
        verify(deviceOsStateRepository).saveAll(addedDeviceOsStates);
        verify(deviceOsStateRepository).saveAll(List.of(removedDeviceOsState));
        assertThat(addedDeviceOsStates)
                .extracting(DeviceOsState::getOsUpdatePolicyId)
                .containsExactly("policy-kiosks", "policy-kiosks");
        assertThat(removedDeviceOsState.getOsUpdatePolicyId()).isNull();
    }

    @Test
    void replaceDevices_deviceKeptAndDeviceAdded_onlyTheAddedSaved() {
        // setup
        DeviceOsState addedDeviceOsState = storedDeviceOsState("machine-3");

        // execution
        osUpdatePolicyDeviceAssigner.replaceDevices(
                "policy-kiosks", List.of("machine-1", "machine-3"), List.of("machine-1"));

        // verifications
        verify(deviceOsStateRepository).findByTenantIdAndMachineIdIn(TENANT_ID, List.of("machine-3"));
        verify(deviceOsStateRepository).saveAll(List.of(addedDeviceOsState));
        assertThat(storedDeviceOsState("machine-1").getOsUpdatePolicyId()).isEqualTo("policy-kiosks");
    }

    @Test
    void replaceDevices_theDevicesThePolicyNamesAlready_nothingReadOrSaved() {
        // execution
        osUpdatePolicyDeviceAssigner.replaceDevices("policy-kiosks", List.of("machine-1"), List.of("machine-1"));

        // verifications
        verifyNoInteractions(deviceOsStateRepository);
    }

    @Test
    void assignDevices_deviceWaitingForARestart_itsRestartHeldAgainWithThePolicyAfterTheSaveAndSavedAgain() {
        // setup
        DeviceOsState promptedDeviceOsState = storedDeviceOsState("machine-3");
        promptedDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("req-1").build());
        doAnswerAssertingThePolicy(promptedDeviceOsState, "policy-kiosks");

        // execution
        osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", List.of("machine-3"));

        // verifications
        InOrder inOrder = inOrder(osUpdateRestartPromptService, deviceOsStateRepository);
        inOrder.verify(deviceOsStateRepository).saveAll(List.of(promptedDeviceOsState));
        inOrder.verify(osUpdateRestartPromptService).holdDeadlineRestartAgain(promptedDeviceOsState);
        inOrder.verify(deviceOsStateRepository).saveAll(List.of(promptedDeviceOsState));
    }

    @Test
    void assignDevices_saveOfADeviceWaitingForARestartLostARace_itsRestartNotTouched() {
        // setup
        DeviceOsState promptedDeviceOsState = storedDeviceOsState("machine-3");
        promptedDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("req-1").build());
        when(deviceOsStateRepository.saveAll(any()))
                .thenThrow(new OptimisticLockingFailureException("device reported meanwhile"));
        List<String> machineIds = List.of("machine-3");

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyDeviceAssigner.assignDevices("policy-kiosks", machineIds))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(DEVICE_CHANGED_MEANWHILE);
        verifyNoInteractions(osUpdateRestartPromptService);
    }

    @Test
    void releaseDevices_deviceWaitingForARestart_itsRestartHeldAgainWithoutAPolicyAfterTheSaveAndSavedAgain() {
        // setup
        DeviceOsState promptedDeviceOsState = storedDeviceOsState("machine-1");
        promptedDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("req-1").build());
        doAnswerAssertingThePolicy(promptedDeviceOsState, null);

        // execution
        osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", List.of("machine-1"));

        // verifications
        InOrder inOrder = inOrder(osUpdateRestartPromptService, deviceOsStateRepository);
        inOrder.verify(deviceOsStateRepository).saveAll(List.of(promptedDeviceOsState));
        inOrder.verify(osUpdateRestartPromptService).holdDeadlineRestartAgain(promptedDeviceOsState);
        inOrder.verify(deviceOsStateRepository).saveAll(List.of(promptedDeviceOsState));
    }

    @Test
    void releaseDevices_saveOfADeviceWaitingForARestartLostARace_itsRestartNotTouched() {
        // setup
        DeviceOsState promptedDeviceOsState = storedDeviceOsState("machine-1");
        promptedDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("req-1").build());
        when(deviceOsStateRepository.saveAll(any()))
                .thenThrow(new OptimisticLockingFailureException("device reported meanwhile"));
        List<String> machineIds = List.of("machine-1");

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyDeviceAssigner.releaseDevices("policy-kiosks", machineIds))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(DEVICE_CHANGED_MEANWHILE);
        verifyNoInteractions(osUpdateRestartPromptService);
    }

    @Test
    void holdDeadlineRestartsAgain_devicesOfThePolicy_onlyTheOnesWaitingForARestartHeldAgainAndSaved() {
        // setup
        kiosksPolicy.setRestartDeadlineSeconds(86400L);
        DeviceOsState promptedDeviceOsState = storedDeviceOsState("machine-1");
        promptedDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("req-1").build());
        DeviceOsState movedDeviceOsState = storedDeviceOsState("machine-2");
        movedDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("req-2").build());

        // execution
        osUpdatePolicyDeviceAssigner.holdDeadlineRestartsAgain(kiosksPolicy, List.of("machine-1", "machine-2"));

        // verifications
        verify(osUpdateRestartPromptService).holdDeadlineRestartAgain(promptedDeviceOsState);
        verify(osUpdateRestartPromptService, never()).holdDeadlineRestartAgain(movedDeviceOsState);
        verify(deviceOsStateRepository).saveAll(List.of(promptedDeviceOsState));
    }

    @Test
    void holdDeadlineRestartsAgain_restartsHeldForThePolicysDeadlineAndCountdown_onlyTheOtherOnesHeldAgain() {
        // setup
        kiosksPolicy.setRestartDeadlineSeconds(86400L);
        kiosksPolicy.setRestartCountdownSeconds(300);
        DeviceOsState heldForThePolicyDeviceOsState = deviceOsState("machine-5", "policy-kiosks");
        heldForThePolicyDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder()
                .requestId("req-5").restartDeadlineSeconds(86400L).restartCountdownSeconds(300).build());
        DeviceOsState heldForAnotherCountdownDeviceOsState = deviceOsState("machine-6", "policy-kiosks");
        heldForAnotherCountdownDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder()
                .requestId("req-6").restartDeadlineSeconds(86400L).restartCountdownSeconds(60).build());
        storedDeviceOsStates = List.of(heldForThePolicyDeviceOsState, heldForAnotherCountdownDeviceOsState);

        // execution
        osUpdatePolicyDeviceAssigner.holdDeadlineRestartsAgain(kiosksPolicy, List.of("machine-5", "machine-6"));

        // verifications
        verify(osUpdateRestartPromptService).holdDeadlineRestartAgain(heldForAnotherCountdownDeviceOsState);
        verify(osUpdateRestartPromptService, never()).holdDeadlineRestartAgain(heldForThePolicyDeviceOsState);
        verify(deviceOsStateRepository).saveAll(List.of(heldForAnotherCountdownDeviceOsState));
    }

    @Test
    void holdDeadlineRestartsAgain_everyRestartHeldForThePolicysSettings_nothingHeldOrSaved() {
        // setup
        DeviceOsState promptedDeviceOsState = storedDeviceOsState("machine-1");
        promptedDeviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("req-1").build());

        // execution
        osUpdatePolicyDeviceAssigner.holdDeadlineRestartsAgain(kiosksPolicy, List.of("machine-1"));

        // verifications
        verifyNoInteractions(osUpdateRestartPromptService);
        verify(deviceOsStateRepository, never()).saveAll(any());
    }

    @Test
    void holdDeadlineRestartsAgain_noDevice_nothingReadOrHeld() {
        // execution
        osUpdatePolicyDeviceAssigner.holdDeadlineRestartsAgain(kiosksPolicy, List.of());

        // verifications
        verifyNoInteractions(deviceOsStateRepository, osUpdateRestartPromptService);
    }

    private void doAnswerAssertingThePolicy(DeviceOsState deviceOsState, String osUpdatePolicyId) {
        doAnswer(invocation -> {
            assertThat(deviceOsState.getOsUpdatePolicyId()).isEqualTo(osUpdatePolicyId);
            return null;
        }).when(osUpdateRestartPromptService).holdDeadlineRestartAgain(deviceOsState);
    }

    private DeviceOsState storedDeviceOsState(String machineId) {
        return storedDeviceOsStates.stream()
                .filter(deviceOsState -> machineId.equals(deviceOsState.getMachineId()))
                .findFirst()
                .orElseThrow();
    }

    private List<DeviceOsState> storedDeviceOsStatesOfMachines(Collection<String> machineIds) {
        return storedDeviceOsStates.stream()
                .filter(deviceOsState -> machineIds.contains(deviceOsState.getMachineId()))
                .toList();
    }

    private static DeviceOsState deviceOsState(String machineId, String osUpdatePolicyId) {
        return DeviceOsState.builder()
                .tenantId(TENANT_ID).machineId(machineId).platform(OsPlatform.WINDOWS)
                .osUpdatePolicyId(osUpdatePolicyId)
                .build();
    }
}
