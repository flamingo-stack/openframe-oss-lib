package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateType;
import com.openframe.data.nats.delivery.OsUpdateInstallDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatchService;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.track.DeliveryTracker;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.dispatch.DeliveryHandOffFailedException;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String TECHNICIAN_ID = "user-1";
    private static final String OTHER_MACHINE_ID = "machine-2";
    private static final String OS_UPDATE_ID = "6aff19c07ce86a3f0386ff82";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final List<String> ORGANIZATION_IDS = List.of(ORGANIZATION_ID);
    private static final String IDENTIFIER_A = "update-a:1";
    private static final String IDENTIFIER_B = "update-b:1";
    private static final String IDENTIFIER_C = "update-c:1";
    private static final String DRIVER_IDENTIFIER = "driver-d:1";
    private static final String NOTHING_TO_INSTALL = "No OS updates to install";
    private static final String NOT_DISPATCHABLE =
            "Machine is not in a dispatchable state (must be a managed device): " + MACHINE_ID;
    private static final Instant SKIPPED_AT = Instant.parse("2026-11-22T10:30:00Z");
    private static final Set<OsUpdateOnDeviceStatus> WAITING_STATUSES =
            EnumSet.of(OsUpdateOnDeviceStatus.NOT_INSTALLED, OsUpdateOnDeviceStatus.FAILED);
    private static final Set<OsUpdateOnDeviceStatus> FAILED_STATUSES = EnumSet.of(OsUpdateOnDeviceStatus.FAILED);
    private static final List<String> WAITING_STATUS_NAMES = List.of("NOT_INSTALLED", "FAILED");
    private static final List<String> FAILED_STATUS_NAMES = List.of("FAILED");
    private static final Set<String> BOTH_MACHINES = Set.of(MACHINE_ID, OTHER_MACHINE_ID);
    private static final Set<String> ONE_MACHINE = Set.of(MACHINE_ID);
    private static final Set<String> THE_OTHER_MACHINE = Set.of(OTHER_MACHINE_ID);
    private static final Set<String> NO_MACHINE = Set.of();
    private static final Map<String, OsUpdate> NO_UPDATE_OF_THE_TENANT = Map.of();
    private static final String EARLIER_REQUEST_ID = "request-0";
    private static final String LATER_REQUEST_ID = "request-1";
    private static final long RECONNECT_WINDOW_SECONDS = 86_400L;

    @Mock private OsUpdateService osUpdateService;
    @Mock private OsUpdateRepository osUpdateRepository;
    @Mock private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Mock private OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private DeviceService deviceService;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private DeliveryProperties deliveryProperties;
    @Mock private DeliveryTracker deliveryTracker;
    private final OsUpdateResponseMapper osUpdateResponseMapper = new OsUpdateResponseMapper();
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private NatsAudit natsAudit;

    @Captor private ArgumentCaptor<List<OsUpdateInstallRequestDevice>> osUpdateInstallRequestDevicesCaptor;
    @Captor private ArgumentCaptor<List<OsUpdateInstallDeliverySeed>> osUpdateInstallDeliverySeedsCaptor;
    @Captor private ArgumentCaptor<Instant> sentAfterCaptor;
    @Captor private ArgumentCaptor<AuditCall> auditCallCaptor;

    private OsUpdateInstallService osUpdateInstallService;

    private OsUpdateInstallInput everyDeviceAndUpdate;
    private OsUpdateInstallInput everyUpdateOfTheMachine;
    private OsUpdateInstallInput oneUpdateOnEveryDevice;
    private OsUpdateInstallInput oneUpdateOnTheMachine;
    private OsUpdate updateA;
    private OsUpdate updateB;
    private OsUpdate skippedUpdateA;
    private OsUpdate driver;

    @BeforeEach
    void setUp() {
        OsUpdateInstallDispatchService osUpdateInstallDispatchService = new OsUpdateInstallDispatchService(
                osUpdateRepository, osUpdateInstallRequestDeviceRepository, deviceOsStateRepository,
                osUpdatePolicyRepository, machineRepository, deliveryRouter, deliveryProperties, deliveryTracker,
                tenantIdProvider, natsAudit);
        osUpdateInstallService = new OsUpdateInstallService(osUpdateService, osUpdateOnDeviceRepository, deviceService,
                osUpdateInstallDispatchService, osUpdateResponseMapper, tenantIdProvider);
        everyDeviceAndUpdate = new OsUpdateInstallInput();
        everyUpdateOfTheMachine = OsUpdateInstallInput.builder().machineId(MACHINE_ID).build();
        oneUpdateOnEveryDevice = OsUpdateInstallInput.builder().osUpdateId(OS_UPDATE_ID).build();
        oneUpdateOnTheMachine = OsUpdateInstallInput.builder().machineId(MACHINE_ID).osUpdateId(OS_UPDATE_ID).build();
        updateA = osUpdate(OsPlatform.WINDOWS, IDENTIFIER_A, OsUpdateType.SOFTWARE);
        updateB = osUpdate(OsPlatform.WINDOWS, IDENTIFIER_B, OsUpdateType.SOFTWARE);
        skippedUpdateA = osUpdate(OsPlatform.WINDOWS, IDENTIFIER_A, OsUpdateType.SOFTWARE);
        skippedUpdateA.setSkippedAt(SKIPPED_AT);
        driver = osUpdate(OsPlatform.WINDOWS, DRIVER_IDENTIFIER, OsUpdateType.DRIVER);
        Policy osUpdateInstallPolicy = new Policy();
        osUpdateInstallPolicy.setReconnectWindowSeconds(RECONNECT_WINDOW_SECONDS);
        lenient().when(deliveryProperties.resolve(DeliveryType.OS_UPDATE_INSTALL)).thenReturn(osUpdateInstallPolicy);
    }

    @Test
    void installOsUpdates_updatesWaitingOnTwoDevices_requestOfEveryDeviceAndUpdateReturned() {
        // setup
        stubUpdatesWaitingOnTwoDevices();
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        assertThat(response.getId()).isNotBlank();
        assertThat(response.getDeviceCount()).isEqualTo(2);
        assertThat(response.getCreatedAt()).isNotNull();
        verifyNoInteractions(deviceService);
    }

    @Test
    void installOsUpdates_updatesWaitingOnTwoDevices_oneSentCommandStoredPerDeviceWithItsUpdates() {
        // setup
        stubUpdatesWaitingOnTwoDevices();
        stubEveryCommandStoredAndCarried();
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A, IDENTIFIER_B);
        List<String> identifiersOfTheOtherMachine = List.of(IDENTIFIER_A);

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        String requestId = response.getId();
        Instant createdAt = response.getCreatedAt();
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getTenantId, OsUpdateInstallRequestDevice::getRequestId,
                        OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers,
                        OsUpdateInstallRequestDevice::getStatus, OsUpdateInstallRequestDevice::getCreatedAt,
                        OsUpdateInstallRequestDevice::getRequestedBy)
                .containsExactly(
                        tuple(TENANT_ID, requestId, MACHINE_ID, identifiersOfTheMachine,
                                OsUpdateInstallRequestDeviceStatus.SENT, createdAt, TECHNICIAN_ID),
                        tuple(TENANT_ID, requestId, OTHER_MACHINE_ID, identifiersOfTheOtherMachine,
                                OsUpdateInstallRequestDeviceStatus.SENT, createdAt, TECHNICIAN_ID));
    }

    @Test
    void installOsUpdates_updatesWaitingOnTwoDevices_commandsStoredThenDispatched() {
        // setup
        stubUpdatesWaitingOnTwoDevices();
        stubEveryCommandStoredAndCarried();
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A, IDENTIFIER_B);
        List<String> identifiersOfTheOtherMachine = List.of(IDENTIFIER_A);
        InOrder commandsThenDispatch = inOrder(osUpdateInstallRequestDeviceRepository, deliveryRouter);

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        String requestId = response.getId();
        commandsThenDispatch.verify(osUpdateInstallRequestDeviceRepository)
                .saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        commandsThenDispatch.verify(deliveryRouter)
                .dispatchAll(osUpdateInstallDeliverySeedsCaptor.capture());
        verify(deliveryRouter, never()).dispatch(any(DeliverySeed.class));
        assertThat(osUpdateInstallDeliverySeedsCaptor.getValue())
                .extracting(OsUpdateInstallDeliverySeed::getMachineId, OsUpdateInstallDeliverySeed::getRequestId,
                        OsUpdateInstallDeliverySeed::getIdentifiers)
                .containsExactly(
                        tuple(MACHINE_ID, requestId, identifiersOfTheMachine),
                        tuple(OTHER_MACHINE_ID, requestId, identifiersOfTheOtherMachine));
    }

    @Test
    void retryFailedOsUpdates_everyDeviceAndUpdate_devicesReadByTheFailedStatusOnly() {
        // setup
        OsUpdateIdentifiersOfMachine failedOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByMachineInStatuses(FAILED_STATUS_NAMES, TENANT_ID))
                .thenReturn(List.of(failedOnTheMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.retryFailedOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_machineNamed_deviceVerifiedDispatchableAndOneCommandWithItsWaitingUpdatesSent() {
        // setup
        OsUpdateOnDevice updateAOnTheMachine = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice updateBOnTheMachine = row(MACHINE_ID, IDENTIFIER_B, OsUpdateOnDeviceStatus.FAILED);
        Set<String> identifiers = Set.of(IDENTIFIER_A, IDENTIFIER_B);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A, IDENTIFIER_B);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(MACHINE_ID, WAITING_STATUSES))
                .thenReturn(List.of(updateAOnTheMachine, updateBOnTheMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA, IDENTIFIER_B, updateB));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyUpdateOfTheMachine, TECHNICIAN_ID);

        // verifications
        verify(deviceService).verifyDispatchable(MACHINE_ID);
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(response.getDeviceCount()).isEqualTo(1);
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_namedMachineNotDispatchable_badRequestPassedOnAndNothingReadStoredOrDispatched() {
        // setup
        doThrow(new BadRequestException(NOT_DISPATCHABLE)).when(deviceService).verifyDispatchable(MACHINE_ID);

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class, () ->
                osUpdateInstallService.installOsUpdates(everyUpdateOfTheMachine, TECHNICIAN_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_DISPATCHABLE);
        verifyNoInteractions(osUpdateOnDeviceRepository, osUpdateInstallRequestDeviceRepository, deliveryRouter);
    }

    @Test
    void installOsUpdates_driverNamed_throwsBadRequestAndNothingStoredOrDispatched() {
        // setup
        OsUpdateOnDevice waitingOnTheMachine = row(MACHINE_ID, DRIVER_IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice failedOnTheOtherMachine =
                row(OTHER_MACHINE_ID, DRIVER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED);
        Set<String> identifiers = Set.of(DRIVER_IDENTIFIER);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(driver);
        when(osUpdateOnDeviceRepository.findByPlatformAndIdentifierAndStatusIn(
                OsPlatform.WINDOWS, DRIVER_IDENTIFIER, WAITING_STATUSES))
                .thenReturn(List.of(waitingOnTheMachine, failedOnTheOtherMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(DRIVER_IDENTIFIER, driver));
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, NO_MACHINE)).thenReturn(NO_MACHINE);

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> osUpdateInstallService.installOsUpdates(oneUpdateOnEveryDevice, TECHNICIAN_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOTHING_TO_INSTALL);
        verify(osUpdateInstallRequestDeviceRepository, never()).saveAll(anyList());
        verify(deliveryRouter, never()).dispatchAll(anyCollection());
    }

    @Test
    void installOsUpdates_updateAndMachineNamed_onlyTheRowOfThatMachineSent() {
        // setup
        OsUpdateOnDevice waitingOnTheMachine = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice waitingOnTheOtherMachine =
                row(OTHER_MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(updateA);
        when(osUpdateOnDeviceRepository.findByPlatformAndIdentifierAndStatusIn(
                OsPlatform.WINDOWS, IDENTIFIER_A, WAITING_STATUSES))
                .thenReturn(List.of(waitingOnTheMachine, waitingOnTheOtherMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(oneUpdateOnTheMachine, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_skippedUpdate_leftOutOfTheCommand() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, skippedUpdateA, IDENTIFIER_B, updateB);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_B);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_driverAndNoUpdateNamed_driverLeftOutOfTheCommand() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, DRIVER_IDENTIFIER, IDENTIFIER_B);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(DRIVER_IDENTIFIER, driver, IDENTIFIER_B, updateB);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_B);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_updateTheTenantDoesNotHave_sent() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A);
        stubWaitingOnEveryDevice(waitingOnDevices, NO_UPDATE_OF_THE_TENANT);
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_deviceWhoseOnlyWaitingUpdateIsSkipped_absentFromTheRequest() {
        // setup
        OsUpdateIdentifiersOfMachine skippedOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        OsUpdateIdentifiersOfMachine waitingOnTheOtherMachine = waiting(OTHER_MACHINE_ID, IDENTIFIER_B);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(skippedOnTheMachine, waitingOnTheOtherMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, skippedUpdateA, IDENTIFIER_B, updateB);
        Set<String> otherMachine = Set.of(OTHER_MACHINE_ID);
        List<String> identifiersOfTheOtherMachine = List.of(IDENTIFIER_B);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubConnected(otherMachine);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, otherMachine)).thenReturn(otherMachine);
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(response.getDeviceCount()).isEqualTo(1);
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(OTHER_MACHINE_ID, identifiersOfTheOtherMachine));
    }

    @Test
    void installOsUpdates_sameIdentifierOnTwoPlatforms_eachCheckedAmongTheUpdatesOfItsPlatform() {
        // setup
        OsUpdateIdentifiersOfMachine skippedOnWindows = waiting(MACHINE_ID, IDENTIFIER_A);
        OsUpdateIdentifiersOfMachine waitingOnMac = waiting(OTHER_MACHINE_ID, IDENTIFIER_A);
        waitingOnMac.setPlatform(OsPlatform.MACOS);
        OsUpdate macUpdateA = osUpdate(OsPlatform.MACOS, IDENTIFIER_A, OsUpdateType.SOFTWARE);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        Set<String> macMachine = Set.of(OTHER_MACHINE_ID);
        List<String> identifiersOfTheMac = List.of(IDENTIFIER_A);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByMachineInStatuses(WAITING_STATUS_NAMES, TENANT_ID))
                .thenReturn(List.of(skippedOnWindows, waitingOnMac));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, skippedUpdateA));
        stubUpdatesOfTheTenant(OsPlatform.MACOS, identifiers, Map.of(IDENTIFIER_A, macUpdateA));
        stubConnected(macMachine);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, macMachine)).thenReturn(macMachine);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(OTHER_MACHINE_ID, identifiersOfTheMac));
    }

    @Test
    void installOsUpdates_deviceNoRouteReaches_leftOutOfTheRequest() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        OsUpdateIdentifiersOfMachine waitingOnTheUnreachedMachine = waiting(OTHER_MACHINE_ID, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices =
                List.of(waitingOnTheMachine, waitingOnTheUnreachedMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, updateA);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubConnected(BOTH_MACHINES);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, BOTH_MACHINES)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(deliveryRouter).dispatchAll(osUpdateInstallDeliverySeedsCaptor.capture());
        assertThat(response.getDeviceCount()).isEqualTo(1);
        assertThat(osUpdateInstallDeliverySeedsCaptor.getValue())
                .extracting(OsUpdateInstallDeliverySeed::getMachineId, OsUpdateInstallDeliverySeed::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_noDeviceARouteReaches_throwsBadRequestAndNothingStoredOrDispatched() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheUnreachedMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheUnreachedMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, updateA);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(NO_MACHINE);

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOTHING_TO_INSTALL);
        verify(osUpdateInstallRequestDeviceRepository, never()).saveAll(anyList());
        verify(deliveryRouter, never()).dispatchAll(anyCollection());
    }

    @Test
    void installOsUpdates_routeOfOneDeviceGoneAtDispatch_itsCommandNotDeliveredAndOnlyCarriedDevicesCounted() {
        // setup
        stubUpdatesWaitingOnTwoDevices();
        when(osUpdateInstallRequestDeviceRepository.saveAll(anyList())).thenAnswer(returnsFirstArg());
        List<DeliverySeed> notCarriedSeeds = List.of(seedFor(OTHER_MACHINE_ID));
        when(deliveryRouter.dispatchAll(anyCollection())).thenReturn(notCarriedSeeds);

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, times(2)).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getAllValues()).satisfiesExactly(
                commands -> assertThat(commands)
                        .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getStatus)
                        .containsExactly(
                                tuple(MACHINE_ID, OsUpdateInstallRequestDeviceStatus.SENT),
                                tuple(OTHER_MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED)),
                notCarriedCommands -> assertThat(notCarriedCommands)
                        .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getStatus)
                        .containsExactly(tuple(OTHER_MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED)));
        assertThat(response.getDeviceCount()).isEqualTo(1);
    }

    @Test
    void installOsUpdates_handOffOfOneDeviceFails_onlyItsCommandNotDeliveredAndTheFailureRethrown() {
        // setup
        List<String> notLeftMachineIds = List.of(OTHER_MACHINE_ID);
        DeliveryHandOffFailedException kafkaAway =
                new DeliveryHandOffFailedException(notLeftMachineIds, new IllegalStateException("Kafka away"));
        stubUpdatesWaitingOnTwoDevices();
        when(osUpdateInstallRequestDeviceRepository.saveAll(anyList())).thenAnswer(returnsFirstArg());
        when(deliveryRouter.dispatchAll(anyCollection())).thenThrow(kafkaAway);

        // execution
        DeliveryHandOffFailedException thrown = assertThrows(DeliveryHandOffFailedException.class,
                () -> osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID));

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, times(2)).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(thrown).isSameAs(kafkaAway);
        assertThat(osUpdateInstallRequestDevicesCaptor.getAllValues()).satisfiesExactly(
                commands -> assertThat(commands)
                        .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getStatus)
                        .containsExactly(
                                tuple(MACHINE_ID, OsUpdateInstallRequestDeviceStatus.SENT),
                                tuple(OTHER_MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED)),
                notLeftCommands -> assertThat(notLeftCommands)
                        .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getStatus)
                        .containsExactly(tuple(OTHER_MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED)));
    }

    @Test
    void installOsUpdates_dispatchBreaksAnotherWay_everyCommandNotDeliveredAndTheFailureRethrown() {
        // setup
        IllegalStateException dispatchBroke = new IllegalStateException("No spec registered");
        stubUpdatesWaitingOnTwoDevices();
        when(osUpdateInstallRequestDeviceRepository.saveAll(anyList())).thenAnswer(returnsFirstArg());
        when(deliveryRouter.dispatchAll(anyCollection())).thenThrow(dispatchBroke);

        // execution
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID));

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, times(2)).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(thrown).isSameAs(dispatchBroke);
        assertThat(osUpdateInstallRequestDevicesCaptor.getAllValues().get(1))
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getStatus)
                .containsExactly(
                        tuple(MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED),
                        tuple(OTHER_MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED));
    }

    @Test
    void installOsUpdates_routeOfEveryDeviceGoneAtDispatch_throwsBadRequestAndCommandsNotDelivered() {
        // setup
        stubUpdatesWaitingOnTwoDevices();
        List<DeliverySeed> notCarriedSeeds = List.of(seedFor(MACHINE_ID), seedFor(OTHER_MACHINE_ID));
        when(osUpdateInstallRequestDeviceRepository.saveAll(anyList())).thenAnswer(returnsFirstArg());
        when(deliveryRouter.dispatchAll(anyCollection())).thenReturn(notCarriedSeeds);

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOTHING_TO_INSTALL);
        verify(osUpdateInstallRequestDeviceRepository, times(2)).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getStatus)
                .containsExactly(
                        tuple(MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED),
                        tuple(OTHER_MACHINE_ID, OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED));
    }

    @Test
    void installOsUpdates_organizationsAndNothingElseNamed_devicesOfThoseOrganizationsRead() {
        // setup
        OsUpdateInstallInput everyUpdateOfTheOrganizations =
                OsUpdateInstallInput.builder().organizationIds(ORGANIZATION_IDS).build();
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByMachineInStatusesInOrganizations(
                WAITING_STATUS_NAMES, ORGANIZATION_IDS, TENANT_ID)).thenReturn(List.of(waitingOnTheMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyUpdateOfTheOrganizations, TECHNICIAN_ID);

        // verifications
        verify(osUpdateOnDeviceRepository, never()).findIdentifiersByMachineInStatuses(WAITING_STATUS_NAMES, TENANT_ID);
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_emptyOrganizations_devicesOfEveryOrganizationRead() {
        // setup
        List<String> noOrganization = List.of();
        OsUpdateInstallInput everyUpdateOfNoNamedOrganization =
                OsUpdateInstallInput.builder().organizationIds(noOrganization).build();
        stubUpdatesWaitingOnTwoDevices();
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallRequestResponse response = osUpdateInstallService.installOsUpdates(
                everyUpdateOfNoNamedOrganization, TECHNICIAN_ID);

        // verifications
        assertThat(response.getDeviceCount()).isEqualTo(2);
        verify(osUpdateOnDeviceRepository, never()).findIdentifiersByMachineInStatusesInOrganizations(
                WAITING_STATUS_NAMES, noOrganization, TENANT_ID);
    }

    @Test
    void installOsUpdates_organizationsAndUpdateNamed_onlyTheRowsOfThoseOrganizationsSent() {
        // setup
        OsUpdateInstallInput oneUpdateInTheOrganizations =
                OsUpdateInstallInput.builder().osUpdateId(OS_UPDATE_ID).organizationIds(ORGANIZATION_IDS).build();
        OsUpdateOnDevice waitingInTheOrganization = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice waitingInAnotherOrganization =
                row(OTHER_MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        waitingInAnotherOrganization.setOrganizationId(OTHER_ORGANIZATION_ID);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(updateA);
        when(osUpdateOnDeviceRepository.findByPlatformAndIdentifierAndStatusIn(
                OsPlatform.WINDOWS, IDENTIFIER_A, WAITING_STATUSES))
                .thenReturn(List.of(waitingInTheOrganization, waitingInAnotherOrganization));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(oneUpdateInTheOrganizations, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_namedMachineOfAnotherOrganization_throwsBadRequestAndNothingStoredOrDispatched() {
        // setup
        OsUpdateInstallInput everyUpdateOfTheMachineInTheOrganizations =
                OsUpdateInstallInput.builder().machineId(MACHINE_ID).organizationIds(ORGANIZATION_IDS).build();
        OsUpdateOnDevice waitingInAnotherOrganization =
                row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        waitingInAnotherOrganization.setOrganizationId(OTHER_ORGANIZATION_ID);
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(MACHINE_ID, WAITING_STATUSES))
                .thenReturn(List.of(waitingInAnotherOrganization));
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, NO_MACHINE)).thenReturn(NO_MACHINE);

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class, () -> osUpdateInstallService.installOsUpdates(
                everyUpdateOfTheMachineInTheOrganizations, TECHNICIAN_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOTHING_TO_INSTALL);
        verify(osUpdateInstallRequestDeviceRepository, never()).saveAll(anyList());
        verify(deliveryRouter, never()).dispatchAll(anyCollection());
    }

    @Test
    void installOsUpdates_updateInACommandOnItsWayToTheDevice_leftOutAndItsOtherUpdatesSent() {
        // setup
        OsUpdateInstallRequestDevice commandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_B);
        List<String> identifiersOfTheOtherMachine = List.of(IDENTIFIER_A);
        stubUpdatesWaitingOnTwoDevices();
        stubCommandsOnTheirWayInTheTenant(commandOnItsWay);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(
                        tuple(MACHINE_ID, identifiersOfTheMachine),
                        tuple(OTHER_MACHINE_ID, identifiersOfTheOtherMachine));
    }

    @Test
    void installOsUpdates_everyWaitingUpdateOfADeviceOnItsWay_deviceAbsentFromTheRequest() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B);
        OsUpdateIdentifiersOfMachine waitingOnTheOtherMachine = waiting(OTHER_MACHINE_ID, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine, waitingOnTheOtherMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, updateA, IDENTIFIER_B, updateB);
        OsUpdateInstallRequestDevice commandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_A);
        OsUpdateInstallRequestDevice laterCommandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_B);
        laterCommandOnItsWay.setRequestId(LATER_REQUEST_ID);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubCommandsOnTheirWayInTheTenant(commandOnItsWay, laterCommandOnItsWay);
        stubConnected(THE_OTHER_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, THE_OTHER_MACHINE))
                .thenReturn(THE_OTHER_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallRequestResponse response =
                osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(response.getDeviceCount()).isEqualTo(1);
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId)
                .containsExactly(OTHER_MACHINE_ID);
    }

    @Test
    void installOsUpdates_everyWaitingUpdateOnItsWay_throwsBadRequestAndNothingStoredOrDispatched() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, updateA);
        OsUpdateInstallRequestDevice commandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_A);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubCommandsOnTheirWayInTheTenant(commandOnItsWay);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, NO_MACHINE)).thenReturn(NO_MACHINE);

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOTHING_TO_INSTALL);
        verify(osUpdateInstallRequestDeviceRepository, never()).saveAll(anyList());
        verify(deliveryRouter, never()).dispatchAll(anyCollection());
    }

    @Test
    void installOsUpdates_commandOnItsWayToAnotherDevice_updateStillSentToTheDeviceWithoutACommand() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, updateA);
        OsUpdateInstallRequestDevice commandOnItsWayToTheOtherMachine = commandOnItsWay(OTHER_MACHINE_ID, IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_A);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubCommandsOnTheirWayInTheTenant(commandOnItsWayToTheOtherMachine);
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_everyDeviceAsked_sentCommandsOfTheTenantReadWithinTheReconnectWindowNotPerDevice() {
        // setup
        stubUpdatesWaitingOnTwoDevices();
        stubEveryCommandStoredAndCarried();
        Instant earliestSentAfter = Instant.now().minusSeconds(RECONNECT_WINDOW_SECONDS);

        // execution
        osUpdateInstallService.installOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        Instant latestSentAfter = Instant.now().minusSeconds(RECONNECT_WINDOW_SECONDS);
        verify(osUpdateInstallRequestDeviceRepository).findByStatusAndCreatedAtAfter(
                eq(OsUpdateInstallRequestDeviceStatus.SENT), sentAfterCaptor.capture());
        assertThat(sentAfterCaptor.getValue()).isBetween(earliestSentAfter, latestSentAfter);
        verify(osUpdateInstallRequestDeviceRepository, never()).findByStatusAndMachineIdAndCreatedAtAfter(
                any(), any(), any());
    }

    @Test
    void installOsUpdates_updateNamed_sentCommandsOfTheTenantReadNotPerDevice() {
        // setup
        OsUpdateOnDevice waitingOnTheMachine = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice waitingOnTheOtherMachine =
                row(OTHER_MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        OsUpdateInstallRequestDevice commandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_A);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(updateA);
        when(osUpdateOnDeviceRepository.findByPlatformAndIdentifierAndStatusIn(
                OsPlatform.WINDOWS, IDENTIFIER_A, WAITING_STATUSES))
                .thenReturn(List.of(waitingOnTheMachine, waitingOnTheOtherMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubCommandsOnTheirWayInTheTenant(commandOnItsWay);
        stubConnected(THE_OTHER_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, THE_OTHER_MACHINE))
                .thenReturn(THE_OTHER_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(oneUpdateOnEveryDevice, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId)
                .containsExactly(OTHER_MACHINE_ID);
        verify(osUpdateInstallRequestDeviceRepository, never()).findByStatusAndMachineIdAndCreatedAtAfter(
                any(), any(), any());
    }

    @Test
    void installOsUpdates_machineNamed_updateInItsCommandOnItsWayLeftOut() {
        // setup
        OsUpdateOnDevice updateAOnTheMachine = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice updateBOnTheMachine = row(MACHINE_ID, IDENTIFIER_B, OsUpdateOnDeviceStatus.FAILED);
        Set<String> identifiers = Set.of(IDENTIFIER_A, IDENTIFIER_B);
        OsUpdateInstallRequestDevice commandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_B);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(MACHINE_ID, WAITING_STATUSES))
                .thenReturn(List.of(updateAOnTheMachine, updateBOnTheMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA, IDENTIFIER_B, updateB));
        stubCommandsOnTheirWayToTheMachine(commandOnItsWay);
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.installOsUpdates(everyUpdateOfTheMachine, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void installOsUpdates_machineNamed_sentCommandsOfThatMachineReadWithinTheReconnectWindowNotOfTheTenant() {
        // setup
        OsUpdateOnDevice updateAOnTheMachine = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(MACHINE_ID, WAITING_STATUSES))
                .thenReturn(List.of(updateAOnTheMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();
        Instant earliestSentAfter = Instant.now().minusSeconds(RECONNECT_WINDOW_SECONDS);

        // execution
        osUpdateInstallService.installOsUpdates(everyUpdateOfTheMachine, TECHNICIAN_ID);

        // verifications
        Instant latestSentAfter = Instant.now().minusSeconds(RECONNECT_WINDOW_SECONDS);
        verify(osUpdateInstallRequestDeviceRepository).findByStatusAndMachineIdAndCreatedAtAfter(
                eq(OsUpdateInstallRequestDeviceStatus.SENT), eq(MACHINE_ID), sentAfterCaptor.capture());
        assertThat(sentAfterCaptor.getValue()).isBetween(earliestSentAfter, latestSentAfter);
        verify(osUpdateInstallRequestDeviceRepository, never()).findByStatusAndCreatedAtAfter(
                any(), any());
    }

    @Test
    void retryFailedOsUpdates_failedUpdateInACommandOnItsWay_leftOutAndTheOtherFailedUpdateSent() {
        // setup
        OsUpdateIdentifiersOfMachine failedOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B);
        Set<String> identifiers = Set.of(IDENTIFIER_A, IDENTIFIER_B);
        OsUpdateInstallRequestDevice commandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_A);
        List<String> identifiersOfTheMachine = List.of(IDENTIFIER_B);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByMachineInStatuses(FAILED_STATUS_NAMES, TENANT_ID))
                .thenReturn(List.of(failedOnTheMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA, IDENTIFIER_B, updateB));
        stubCommandsOnTheirWayInTheTenant(commandOnItsWay);
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        stubEveryCommandStoredAndCarried();

        // execution
        osUpdateInstallService.retryFailedOsUpdates(everyDeviceAndUpdate, TECHNICIAN_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, identifiersOfTheMachine));
    }

    @Test
    void previewInstall_updatesWaitingOnDevices_oneRowPerUpdateMostDevicesFirstThenByIdentifier() {
        // setup
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_C, IDENTIFIER_B);
        OsUpdateIdentifiersOfMachine waitingOnTheOtherMachine = waiting(OTHER_MACHINE_ID, IDENTIFIER_B, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine, waitingOnTheOtherMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, updateA, IDENTIFIER_B, updateB);
        Set<String> identifiers = Set.of(IDENTIFIER_A, IDENTIFIER_B, IDENTIFIER_C);
        OsUpdateResponse responseA = OsUpdateResponse.builder().identifier(IDENTIFIER_A).build();
        OsUpdateResponse responseB = OsUpdateResponse.builder().identifier(IDENTIFIER_B).build();
        OsUpdateInstallPreviewUpdateResponse previewOfB = previewUpdate(IDENTIFIER_B, responseB, 2);
        OsUpdateInstallPreviewUpdateResponse previewOfA = previewUpdate(IDENTIFIER_A, responseA, 1);
        OsUpdateInstallPreviewUpdateResponse previewOfC = previewUpdate(IDENTIFIER_C, null, 1);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubConnected(BOTH_MACHINES);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, BOTH_MACHINES)).thenReturn(BOTH_MACHINES);
        when(osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, identifiers))
                .thenReturn(Map.of(IDENTIFIER_A, responseA, IDENTIFIER_B, responseB));

        // execution
        OsUpdateInstallPreviewResponse previewResponse =
                osUpdateInstallService.previewInstall(everyDeviceAndUpdate);

        // verifications
        assertThat(previewResponse.getUpdates()).containsExactly(previewOfB, previewOfA, previewOfC);
        verify(osUpdateInstallRequestDeviceRepository, never()).saveAll(anyList());
        verify(deliveryRouter, never()).dispatchAll(anyCollection());
    }

    @Test
    void previewInstall_oneOfTwoDevicesOnline_eachDeviceCountedOnceAndTheRestOffline() {
        // setup
        Set<String> identifiers = Set.of(IDENTIFIER_A, IDENTIFIER_B);
        OsUpdateResponse responseA = OsUpdateResponse.builder().identifier(IDENTIFIER_A).build();
        OsUpdateResponse responseB = OsUpdateResponse.builder().identifier(IDENTIFIER_B).build();
        OsUpdateInstallPreviewUpdateResponse previewOfA = previewUpdate(IDENTIFIER_A, responseA, 2);
        OsUpdateInstallPreviewUpdateResponse previewOfB = previewUpdate(IDENTIFIER_B, responseB, 1);
        OsUpdateInstallPreviewResponse expectedPreview = OsUpdateInstallPreviewResponse.builder()
                .updates(List.of(previewOfA, previewOfB))
                .deviceCount(2)
                .onlineDeviceCount(1)
                .offlineDeviceCount(1)
                .build();
        stubUpdatesWaitingOnTwoDevices();
        when(osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, identifiers))
                .thenReturn(Map.of(IDENTIFIER_A, responseA, IDENTIFIER_B, responseB));
        when(deviceService.countOnlineDevices(BOTH_MACHINES)).thenReturn(1);

        // execution
        OsUpdateInstallPreviewResponse previewResponse =
                osUpdateInstallService.previewInstall(everyDeviceAndUpdate);

        // verifications
        assertThat(previewResponse).isEqualTo(expectedPreview);
    }

    @Test
    void previewRetryFailed_namedMachine_itsFailedRowsCountedWithoutVerifyingTheMachine() {
        // setup
        OsUpdateOnDevice failedOnTheMachine = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.FAILED);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        OsUpdateResponse responseA = OsUpdateResponse.builder().identifier(IDENTIFIER_A).build();
        OsUpdateInstallPreviewUpdateResponse previewOfA = previewUpdate(IDENTIFIER_A, responseA, 1);
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(MACHINE_ID, FAILED_STATUSES))
                .thenReturn(List.of(failedOnTheMachine));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        when(osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, identifiers))
                .thenReturn(Map.of(IDENTIFIER_A, responseA));

        // execution
        OsUpdateInstallPreviewResponse previewResponse =
                osUpdateInstallService.previewRetryFailed(everyUpdateOfTheMachine);

        // verifications
        assertThat(previewResponse.getUpdates()).containsExactly(previewOfA);
        verify(deviceService, never()).verifyDispatchable(MACHINE_ID);
    }

    @Test
    void previewInstall_organizationsAndUpdateNamed_onlyTheDevicesOfThoseOrganizationsCounted() {
        // setup
        OsUpdateInstallInput oneUpdateInTheOrganizations =
                OsUpdateInstallInput.builder().osUpdateId(OS_UPDATE_ID).organizationIds(ORGANIZATION_IDS).build();
        OsUpdateOnDevice waitingInTheOrganization = row(MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice waitingInAnotherOrganization =
                row(OTHER_MACHINE_ID, IDENTIFIER_A, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        waitingInAnotherOrganization.setOrganizationId(OTHER_ORGANIZATION_ID);
        Set<String> identifiers = Set.of(IDENTIFIER_A);
        OsUpdateResponse responseA = OsUpdateResponse.builder().identifier(IDENTIFIER_A).build();
        OsUpdateInstallPreviewUpdateResponse previewOfA = previewUpdate(IDENTIFIER_A, responseA, 1);
        OsUpdateInstallPreviewResponse expectedPreview = OsUpdateInstallPreviewResponse.builder()
                .updates(List.of(previewOfA))
                .deviceCount(1)
                .onlineDeviceCount(1)
                .offlineDeviceCount(0)
                .build();
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(updateA);
        when(osUpdateOnDeviceRepository.findByPlatformAndIdentifierAndStatusIn(
                OsPlatform.WINDOWS, IDENTIFIER_A, WAITING_STATUSES))
                .thenReturn(List.of(waitingInTheOrganization, waitingInAnotherOrganization));
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, Map.of(IDENTIFIER_A, updateA));
        stubConnected(ONE_MACHINE);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, ONE_MACHINE)).thenReturn(ONE_MACHINE);
        when(osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, identifiers))
                .thenReturn(Map.of(IDENTIFIER_A, responseA));
        when(deviceService.countOnlineDevices(ONE_MACHINE)).thenReturn(1);

        // execution
        OsUpdateInstallPreviewResponse previewResponse =
                osUpdateInstallService.previewInstall(oneUpdateInTheOrganizations);

        // verifications
        assertThat(previewResponse).isEqualTo(expectedPreview);
    }

    @Test
    void previewInstall_updateInACommandOnItsWayToADevice_thatDeviceNotCountedForTheUpdate() {
        // setup
        Set<String> identifiers = Set.of(IDENTIFIER_A, IDENTIFIER_B);
        OsUpdateResponse responseA = OsUpdateResponse.builder().identifier(IDENTIFIER_A).build();
        OsUpdateResponse responseB = OsUpdateResponse.builder().identifier(IDENTIFIER_B).build();
        OsUpdateInstallPreviewUpdateResponse previewOfA = previewUpdate(IDENTIFIER_A, responseA, 1);
        OsUpdateInstallPreviewUpdateResponse previewOfB = previewUpdate(IDENTIFIER_B, responseB, 1);
        OsUpdateInstallPreviewResponse expectedPreview = OsUpdateInstallPreviewResponse.builder()
                .updates(List.of(previewOfA, previewOfB))
                .deviceCount(2)
                .onlineDeviceCount(1)
                .offlineDeviceCount(1)
                .build();
        OsUpdateInstallRequestDevice commandOnItsWay = commandOnItsWay(MACHINE_ID, IDENTIFIER_A);
        stubUpdatesWaitingOnTwoDevices();
        stubCommandsOnTheirWayInTheTenant(commandOnItsWay);
        when(osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, identifiers))
                .thenReturn(Map.of(IDENTIFIER_A, responseA, IDENTIFIER_B, responseB));
        when(deviceService.countOnlineDevices(BOTH_MACHINES)).thenReturn(1);

        // execution
        OsUpdateInstallPreviewResponse previewResponse =
                osUpdateInstallService.previewInstall(everyDeviceAndUpdate);

        // verifications
        assertThat(previewResponse).isEqualTo(expectedPreview);
    }

    @Test
    void previewInstall_nothingWaiting_noUpdateAndNoDeviceWithoutThrowing() {
        // setup
        List<OsUpdateIdentifiersOfMachine> nothingWaiting = List.of();
        List<OsUpdateInstallPreviewUpdateResponse> noUpdate = List.of();
        OsUpdateInstallPreviewResponse expectedPreview = OsUpdateInstallPreviewResponse.builder()
                .updates(noUpdate)
                .deviceCount(0)
                .onlineDeviceCount(0)
                .offlineDeviceCount(0)
                .build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByMachineInStatuses(WAITING_STATUS_NAMES, TENANT_ID))
                .thenReturn(nothingWaiting);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, NO_MACHINE)).thenReturn(NO_MACHINE);
        when(deviceService.countOnlineDevices(NO_MACHINE)).thenReturn(0);

        // execution
        OsUpdateInstallPreviewResponse previewResponse =
                osUpdateInstallService.previewInstall(everyDeviceAndUpdate);

        // verifications
        assertThat(previewResponse).isEqualTo(expectedPreview);
        verifyNoInteractions(osUpdateService);
    }

    @Test
    void installOsUpdates_noMachineNamed_auditedEveryTimeWithNoDeviceAndTheRequestInTheDetails() {
        // setup
        OsUpdateInstallInput oneUpdateOnTheOrganizations = OsUpdateInstallInput.builder()
                .osUpdateId(OS_UPDATE_ID)
                .organizationIds(ORGANIZATION_IDS)
                .build();
        OsUpdateInstallRequestResponse sent = OsUpdateInstallRequestResponse.builder()
                .id(LATER_REQUEST_ID)
                .deviceCount(2)
                .build();

        // execution
        audited().installOsUpdates(oneUpdateOnTheOrganizations, TECHNICIAN_ID);

        // verifications
        AuditCall auditCall = capturedAuditCall();
        assertThat(auditCall.action()).isEqualTo(AuditAction.OS_UPDATE_INSTALL);
        assertThat(auditCall.targetType()).isEqualTo(AuditTargetType.OS_UPDATE);
        assertThat(auditCall.targetIdBeforeCall().get()).isEqualTo(OS_UPDATE_ID);
        assertThat(auditCall.deviceIdOf().apply(sent)).isNull();
        assertThat(auditCall.compare()).isFalse();
        assertThat(auditCall.detailsOf().apply(sent)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "organizationIds", ORGANIZATION_IDS,
                "requestId", LATER_REQUEST_ID,
                "deviceCount", 2));
    }

    @Test
    void retryFailedOsUpdates_machineNamed_auditedEveryTimeOnThatDevice() {
        // execution
        audited().retryFailedOsUpdates(everyUpdateOfTheMachine, TECHNICIAN_ID);

        // verifications
        AuditCall auditCall = capturedAuditCall();
        assertThat(auditCall.action()).isEqualTo(AuditAction.OS_UPDATE_RETRY);
        assertThat(auditCall.targetType()).isEqualTo(AuditTargetType.OS_UPDATE);
        assertThat(auditCall.targetIdBeforeCall().get()).isNull();
        assertThat(auditCall.deviceIdOf().apply(null)).isEqualTo(MACHINE_ID);
        assertThat(auditCall.compare()).isFalse();
    }

    private OsUpdateInstallService audited() {
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(osUpdateInstallService);
        proxyFactory.addAspect(new AuditAspect(auditedMethodRunner, new AuditExpressions(new RelayIdCodec())));
        return proxyFactory.getProxy();
    }

    private AuditCall capturedAuditCall() {
        verify(auditedMethodRunner).run(auditCallCaptor.capture(), any());
        return auditCallCaptor.getValue();
    }

    private void stubConnected(Set<String> machineIds) {
        List<MachineIdView> connectedMachineIds = machineIds.stream()
                .map(machineId -> (MachineIdView) () -> machineId)
                .toList();
        when(machineRepository.findMachineIdsByMachineIdInAndStatusIn(machineIds, DeviceStatus.CONNECTED))
                .thenReturn(connectedMachineIds);
    }

    private void stubUpdatesWaitingOnTwoDevices() {
        OsUpdateIdentifiersOfMachine waitingOnTheMachine = waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B);
        OsUpdateIdentifiersOfMachine waitingOnTheOtherMachine = waiting(OTHER_MACHINE_ID, IDENTIFIER_A);
        List<OsUpdateIdentifiersOfMachine> waitingOnDevices = List.of(waitingOnTheMachine, waitingOnTheOtherMachine);
        Map<String, OsUpdate> osUpdateByIdentifier = Map.of(IDENTIFIER_A, updateA, IDENTIFIER_B, updateB);
        stubWaitingOnEveryDevice(waitingOnDevices, osUpdateByIdentifier);
        stubConnected(BOTH_MACHINES);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, BOTH_MACHINES)).thenReturn(BOTH_MACHINES);
    }

    private void stubEveryCommandStoredAndCarried() {
        List<DeliverySeed> noSeed = List.of();
        when(osUpdateInstallRequestDeviceRepository.saveAll(anyList())).thenAnswer(returnsFirstArg());
        when(deliveryRouter.dispatchAll(anyCollection())).thenReturn(noSeed);
    }

    private static OsUpdateInstallDeliverySeed seedFor(String machineId) {
        return OsUpdateInstallDeliverySeed.builder()
                .machineId(machineId)
                .build();
    }

    private void stubWaitingOnEveryDevice(List<OsUpdateIdentifiersOfMachine> waitingOnDevices,
                                          Map<String, OsUpdate> osUpdateByIdentifier) {
        Set<String> identifiers = waitingOnDevices.stream()
                .map(OsUpdateIdentifiersOfMachine::getIdentifiers)
                .flatMap(List::stream)
                .collect(Collectors.toSet());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findIdentifiersByMachineInStatuses(WAITING_STATUS_NAMES, TENANT_ID))
                .thenReturn(waitingOnDevices);
        stubUpdatesOfTheTenant(OsPlatform.WINDOWS, identifiers, osUpdateByIdentifier);
    }

    // WARNING: the tenant is stubbed leniently: the request may not read it anywhere else.
    private void stubUpdatesOfTheTenant(OsPlatform platform, Set<String> identifiers,
                                        Map<String, OsUpdate> osUpdateByIdentifier) {
        List<OsUpdate> osUpdates = List.copyOf(osUpdateByIdentifier.values());
        lenient().when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, platform, identifiers))
                .thenReturn(osUpdates);
    }

    private void stubCommandsOnTheirWayInTheTenant(OsUpdateInstallRequestDevice... commandsOnTheirWay) {
        when(osUpdateInstallRequestDeviceRepository.findByStatusAndCreatedAtAfter(
                eq(OsUpdateInstallRequestDeviceStatus.SENT), any(Instant.class)))
                .thenReturn(List.of(commandsOnTheirWay));
    }

    private void stubCommandsOnTheirWayToTheMachine(OsUpdateInstallRequestDevice... commandsOnTheirWay) {
        when(osUpdateInstallRequestDeviceRepository.findByStatusAndMachineIdAndCreatedAtAfter(
                eq(OsUpdateInstallRequestDeviceStatus.SENT), eq(MACHINE_ID), any(Instant.class)))
                .thenReturn(List.of(commandsOnTheirWay));
    }

    private static OsUpdateIdentifiersOfMachine waiting(String machineId, String... identifiers) {
        return OsUpdateIdentifiersOfMachine.builder()
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .identifiers(List.of(identifiers))
                .build();
    }

    private static OsUpdateInstallRequestDevice commandOnItsWay(String machineId, String... identifiers) {
        return OsUpdateInstallRequestDevice.builder()
                .tenantId(TENANT_ID)
                .requestId(EARLIER_REQUEST_ID)
                .machineId(machineId)
                .identifiers(List.of(identifiers))
                .status(OsUpdateInstallRequestDeviceStatus.SENT)
                .build();
    }

    private static OsUpdateOnDevice row(String machineId, String identifier, OsUpdateOnDeviceStatus status) {
        return OsUpdateOnDevice.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .organizationId(ORGANIZATION_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .status(status)
                .build();
    }

    private static OsUpdate osUpdate(OsPlatform platform, String identifier, OsUpdateType updateType) {
        return OsUpdate.builder()
                .tenantId(TENANT_ID)
                .platform(platform)
                .identifier(identifier)
                .updateType(updateType)
                .build();
    }

    private static OsUpdateInstallPreviewUpdateResponse previewUpdate(String identifier,
                                                                      OsUpdateResponse osUpdateResponse,
                                                                      int deviceCount) {
        return OsUpdateInstallPreviewUpdateResponse.builder()
                .identifier(identifier)
                .osUpdate(osUpdateResponse)
                .deviceCount(deviceCount)
                .build();
    }
}
