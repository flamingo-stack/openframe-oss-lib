package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsRebootPending;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateRestartPrompt;
import com.openframe.data.nats.delivery.OsUpdateRestartDeliverySeed;
import com.openframe.data.nats.delivery.OsUpdateScanDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.DeviceCommandSender;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateDeviceCommandServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final List<String> MACHINE_IDS = List.of(MACHINE_ID);
    private static final String NOT_DISPATCHABLE =
            "Machine is not in a dispatchable state (must be a managed device): " + MACHINE_ID;

    @Mock
    private DeviceService deviceService;
    @Mock
    private DeviceOsStateRepository deviceOsStateRepository;
    @Mock
    private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Mock
    private DeliveryRouter deliveryRouter;
    @Mock
    private TenantIdProvider tenantIdProvider;

    @Mock
    private AuditedMethodRunner auditedMethodRunner;

    @InjectMocks
    private OsUpdateDeviceCommandService osUpdateDeviceCommandService;

    @Captor
    private ArgumentCaptor<DeliverySeed> deliverySeedCaptor;

    @Captor
    private ArgumentCaptor<AuditCall> auditCallCaptor;

    @BeforeEach
    void setUp() {
        lenient().when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
    }

    @Test
    void scanOsUpdates_windowsDevice_scanCommandOfANewRequestSentToIt() {
        // setup
        givenOsState(OsPlatform.WINDOWS);
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        boolean sent = osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID);

        // verifications
        assertThat(sent).isTrue();
        verify(deviceService).verifyDispatchable(MACHINE_ID);
        verify(deliveryRouter).dispatch(deliverySeedCaptor.capture());
        OsUpdateScanDeliverySeed seed = (OsUpdateScanDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getType()).isEqualTo(DeliveryType.OS_UPDATE_SCAN);
        assertThat(seed.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(seed.getRequestId()).isNotBlank();
        assertThat(seed.getTargetId()).isEqualTo(seed.getRequestId());
    }

    @Test
    void scanOsUpdates_twice_eachScanIsANewRequest() {
        // setup
        givenOsState(OsPlatform.WINDOWS);
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID);
        osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID);

        // verifications
        verify(deliveryRouter, times(2)).dispatch(deliverySeedCaptor.capture());
        List<String> targetIds = deliverySeedCaptor.getAllValues().stream()
                .map(DeliverySeed::getTargetId)
                .toList();
        assertThat(targetIds).doesNotHaveDuplicates();
    }

    @Test
    void scanOsUpdates_offlineDevice_sentAnyway() {
        // setup
        givenOsState(OsPlatform.WINDOWS);
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        // execution
        boolean sent = osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID);

        // verifications
        assertThat(sent).isTrue();
        verify(deviceService, never()).countOnlineDevices(any());
    }

    @Test
    void scanOsUpdates_deviceNotDispatchable_badRequestAndNothingSent() {
        // setup
        doThrow(new BadRequestException(NOT_DISPATCHABLE)).when(deviceService).verifyDispatchable(MACHINE_ID);

        // execution
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo(NOT_DISPATCHABLE);
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void scanOsUpdates_deviceWithoutAnOsReport_badRequestAndNothingSent() {
        // setup
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("The device sent no Windows OS report: " + MACHINE_ID);
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void scanOsUpdates_macDevice_badRequestAndNothingSent() {
        // setup
        givenOsState(OsPlatform.MACOS);

        // execution
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("The device sent no Windows OS report: " + MACHINE_ID);
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void scanOsUpdates_agentDoesNotKnowTheCommand_conflict() {
        // setup
        givenOsState(OsPlatform.WINDOWS);
        when(deliveryRouter.dispatch(any())).thenReturn(false);

        // execution
        ConflictException exception = assertThrows(ConflictException.class,
                () -> osUpdateDeviceCommandService.scanOsUpdates(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo(DeviceCommandSender.UNREACHABLE);
    }

    @Test
    void restartDevice_onlineWindowsDevice_restartCommandOfANewRequestSentToIt() {
        // setup
        givenOsState(OsPlatform.WINDOWS, OsRebootPending.YES);
        when(deviceService.countOnlineDevices(MACHINE_IDS)).thenReturn(1);
        when(deliveryRouter.dispatch(any())).thenReturn(true);

        Instant clickedAt = Instant.now();

        // execution
        boolean sent = osUpdateDeviceCommandService.restartDevice(MACHINE_ID);

        // verifications
        assertThat(sent).isTrue();
        verify(deviceService).verifyDispatchable(MACHINE_ID);
        verify(deliveryRouter).dispatch(deliverySeedCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getType()).isEqualTo(DeliveryType.OS_UPDATE_RESTART);
        assertThat(seed.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(seed.getRequestId()).isNotBlank();
        assertThat(seed.getTargetId()).isEqualTo(seed.getRequestId());
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isNull();
        assertThat(seed.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.SKIP);
        Duration validFor = Duration.ofMinutes(15);
        assertThat(seed.getValidUntil()).isBetween(clickedAt.plus(validFor), Instant.now().plus(validFor));
    }

    @Test
    void restartDevice_offlineDevice_badRequestAndNothingSent() {
        // setup
        givenOsState(OsPlatform.WINDOWS, OsRebootPending.YES);
        when(deviceService.countOnlineDevices(MACHINE_IDS)).thenReturn(0);

        // execution
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> osUpdateDeviceCommandService.restartDevice(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("The device is offline: " + MACHINE_ID);
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void restartDevice_macDevice_badRequestBeforeTheOnlineCheck() {
        // setup
        givenOsState(OsPlatform.MACOS, OsRebootPending.YES);

        // execution
        assertThrows(BadRequestException.class, () -> osUpdateDeviceCommandService.restartDevice(MACHINE_ID));

        // verifications
        verify(deviceService, never()).countOnlineDevices(any());
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void restartDevice_agentDoesNotKnowTheCommand_conflict() {
        // setup
        givenOsState(OsPlatform.WINDOWS, OsRebootPending.YES);
        when(deviceService.countOnlineDevices(MACHINE_IDS)).thenReturn(1);
        when(deliveryRouter.dispatch(any())).thenReturn(false);

        // execution
        ConflictException exception = assertThrows(ConflictException.class,
                () -> osUpdateDeviceCommandService.restartDevice(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo(DeviceCommandSender.UNREACHABLE);
    }

    @ParameterizedTest
    @EnumSource(value = OsRebootPending.class, names = {"NO", "UNKNOWN"})
    void restartDevice_windowsWaitsForNoRestart_badRequestAndNothingSent(OsRebootPending rebootPending) {
        // setup
        givenOsState(OsPlatform.WINDOWS, rebootPending);

        // execution
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> osUpdateDeviceCommandService.restartDevice(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("Windows waits for no restart on the device: " + MACHINE_ID);
        verify(deviceService, never()).countOnlineDevices(any());
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void restartDevice_agentCannotInstallOsUpdates_badRequestAndNothingSent() {
        // setup
        DeviceOsState deviceOsState = givenOsState(OsPlatform.WINDOWS, OsRebootPending.YES);
        deviceOsState.setOsUpdateInstall(null);

        // execution
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> osUpdateDeviceCommandService.restartDevice(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage())
                .isEqualTo("The agent of the device cannot install OS updates, update the agent: " + MACHINE_ID);
        verify(deviceService, never()).countOnlineDevices(any());
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void verifyRestartPending_windowsWaitsForARestart_passesWithoutSending() {
        // setup
        givenOsState(OsPlatform.WINDOWS, OsRebootPending.YES);

        // execution
        osUpdateDeviceCommandService.verifyRestartPending(MACHINE_ID);

        // verifications
        verify(deviceService).verifyDispatchable(MACHINE_ID);
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void verifyRestartPending_reportNotYetSaysSoButTheRestartPromptIsOpen_passes() {
        // setup
        DeviceOsState deviceOsState = givenOsState(OsPlatform.WINDOWS, OsRebootPending.NO);
        deviceOsState.setRestartPrompt(OsUpdateRestartPrompt.builder().requestId("install-request-1").build());

        // execution
        osUpdateDeviceCommandService.verifyRestartPending(MACHINE_ID);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceRepository, deliveryRouter);
    }

    @Test
    void verifyRestartPending_reportNotYetSaysSoButAnUpdateWaitsForTheRestart_passes() {
        // setup
        givenOsState(OsPlatform.WINDOWS, OsRebootPending.UNKNOWN);
        OsUpdateOnDevice restartPendingUpdate = OsUpdateOnDevice.builder()
                .machineId(MACHINE_ID)
                .status(OsUpdateOnDeviceStatus.RESTART_PENDING)
                .build();
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(
                MACHINE_ID, List.of(OsUpdateOnDeviceStatus.RESTART_PENDING)))
                .thenReturn(List.of(restartPendingUpdate));

        // execution
        osUpdateDeviceCommandService.verifyRestartPending(MACHINE_ID);

        // verifications
        verifyNoInteractions(deliveryRouter);
    }

    @Test
    void scanOsUpdates_sent_auditedOnTheDeviceWithoutComparingIt() {
        // setup
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(true);

        // execution
        audited().scanOsUpdates(MACHINE_ID);

        // verifications
        AuditCall auditCall = capturedAuditCall();
        assertThat(auditCall.action()).isEqualTo(AuditAction.OS_UPDATE_SCAN);
        assertThat(auditCall.targetType()).isEqualTo(AuditTargetType.DEVICE);
        assertThat(auditCall.targetIdBeforeCall().get()).isEqualTo(MACHINE_ID);
        assertThat(auditCall.compare()).isFalse();
    }

    @Test
    void restartDevice_sent_auditedOnTheDeviceWithoutComparingIt() {
        // setup
        when(auditedMethodRunner.run(any(AuditCall.class), any())).thenReturn(true);

        // execution
        audited().restartDevice(MACHINE_ID);

        // verifications
        AuditCall auditCall = capturedAuditCall();
        assertThat(auditCall.action()).isEqualTo(AuditAction.OS_UPDATE_RESTART);
        assertThat(auditCall.targetType()).isEqualTo(AuditTargetType.DEVICE);
        assertThat(auditCall.targetIdBeforeCall().get()).isEqualTo(MACHINE_ID);
        assertThat(auditCall.compare()).isFalse();
    }

    @Test
    void verifyRestartPending_deviceWithoutAnOsReport_badRequest() {
        // setup
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> osUpdateDeviceCommandService.verifyRestartPending(MACHINE_ID));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("The device sent no Windows OS report: " + MACHINE_ID);
    }

    private void givenOsState(OsPlatform platform) {
        DeviceOsState deviceOsState = DeviceOsState.builder()
                .machineId(MACHINE_ID)
                .platform(platform)
                .osUpdateInstall(true)
                .build();
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(deviceOsState));
    }

    private DeviceOsState givenOsState(OsPlatform platform, OsRebootPending rebootPending) {
        DeviceOsState deviceOsState = DeviceOsState.builder()
                .machineId(MACHINE_ID)
                .platform(platform)
                .rebootPending(rebootPending)
                .osUpdateInstall(true)
                .build();
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(deviceOsState));
        return deviceOsState;
    }

    private OsUpdateDeviceCommandService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(osUpdateDeviceCommandService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedAuditCall() {
        verify(auditedMethodRunner).run(auditCallCaptor.capture(), any());
        return auditCallCaptor.getValue();
    }
}
