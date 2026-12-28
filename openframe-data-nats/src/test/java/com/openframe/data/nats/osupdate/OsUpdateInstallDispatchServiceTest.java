package com.openframe.data.nats.osupdate;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateType;
import com.openframe.data.nats.delivery.OsUpdateInstallDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.track.DeliveryTracker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallDispatchServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String OTHER_MACHINE_ID = "machine-2";
    private static final String TECHNICIAN_ID = "user-1";
    private static final String POLICY_ID = "policy-1";
    private static final String IDENTIFIER_A = "update-a:1";
    private static final String IDENTIFIER_B = "update-b:1";
    private static final String IDENTIFIER_C = "update-c:1";
    private static final String IDENTIFIER_D = "update-d:1";
    private static final long RESTART_DEADLINE_SECONDS = 604_800L;
    private static final int RESTART_COUNTDOWN_SECONDS = 300;
    private static final Instant RELEASED_BEFORE = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant BEFORE_THE_DAY = Instant.parse("2026-11-20T00:00:00Z");
    private static final Instant START_BEFORE = Instant.parse("2026-12-10T01:00:00Z");
    private static final Instant OTHER_START_BEFORE = Instant.parse("2026-12-10T03:00:00Z");
    private static final Instant AFTER_THE_DAY = Instant.parse("2026-12-05T00:00:00Z");

    @Mock private OsUpdateRepository osUpdateRepository;
    @Mock private OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private DeliveryProperties deliveryProperties;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private DeliveryTracker deliveryTracker;
    @Mock private NatsAudit natsAudit;

    @Captor private ArgumentCaptor<List<OsUpdateInstallDeliverySeed>> osUpdateInstallDeliverySeedsCaptor;
    @Captor private ArgumentCaptor<List<OsUpdateInstallRequestDevice>> osUpdateInstallRequestDevicesCaptor;

    @InjectMocks private OsUpdateInstallDispatchService osUpdateInstallDispatchService;

    private OsUpdatePolicy osUpdatePolicy;

    @BeforeEach
    void setUp() {
        lenient().when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        Policy osUpdateInstallPolicy = new Policy();
        osUpdateInstallPolicy.setReconnectWindowSeconds(86_400L);
        lenient().when(deliveryProperties.resolve(DeliveryType.OS_UPDATE_INSTALL)).thenReturn(osUpdateInstallPolicy);
        osUpdatePolicy = OsUpdatePolicy.builder()
                .id(POLICY_ID)
                .enabled(true)
                .restartDeadlineSeconds(RESTART_DEADLINE_SECONDS)
                .restartCountdownSeconds(RESTART_COUNTDOWN_SECONDS)
                .build();
    }

    @Test
    void dispatch_deviceOfAPolicyAndDeviceOfNone_eachRestartsByItsOwnRulesAndNoWindowIsSent() {
        // setup
        List<OsUpdateIdentifiersOfMachine> sendable =
                List.of(waiting(MACHINE_ID, IDENTIFIER_A), waiting(OTHER_MACHINE_ID, IDENTIFIER_A));
        List<String> machineIds = List.of(MACHINE_ID, OTHER_MACHINE_ID);
        DeviceOsState ofThePolicy = DeviceOsState.builder().machineId(MACHINE_ID).osUpdatePolicyId(POLICY_ID).build();
        DeviceOsState ofNoPolicy = DeviceOsState.builder().machineId(OTHER_MACHINE_ID).build();
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, machineIds))
                .thenReturn(List.of(ofThePolicy, ofNoPolicy));
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID)).thenReturn(List.of(osUpdatePolicy));
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallDispatch osUpdateInstallDispatch =
                osUpdateInstallDispatchService.dispatch(sendable, TECHNICIAN_ID);

        // verifications
        assertThat(osUpdateInstallDispatch.getDeviceCount()).isEqualTo(2);
        verify(deliveryRouter).dispatchAll(osUpdateInstallDeliverySeedsCaptor.capture());
        assertThat(osUpdateInstallDeliverySeedsCaptor.getValue())
                .extracting(OsUpdateInstallDeliverySeed::getMachineId,
                        OsUpdateInstallDeliverySeed::getRestartDeadlineSeconds,
                        OsUpdateInstallDeliverySeed::getRestartCountdownSeconds,
                        OsUpdateInstallDeliverySeed::getStartBefore)
                .containsExactly(
                        tuple(MACHINE_ID, RESTART_DEADLINE_SECONDS, RESTART_COUNTDOWN_SECONDS, null),
                        tuple(OTHER_MACHINE_ID, null, null, null));
    }

    @Test
    void dispatchOfPolicy_everySeedCarriesThePolicysRestartRulesAndItsDevicesStartBefore() {
        // setup
        List<OsUpdateIdentifiersOfMachine> sendable =
                List.of(waiting(MACHINE_ID, IDENTIFIER_A), waiting(OTHER_MACHINE_ID, IDENTIFIER_B));
        Map<String, Instant> startBeforeByMachineId =
                Map.of(MACHINE_ID, START_BEFORE, OTHER_MACHINE_ID, OTHER_START_BEFORE);
        when(natsAudit.installOsUpdatesOfPolicy(eq(osUpdatePolicy), eq(Set.of(MACHINE_ID, OTHER_MACHINE_ID)), any()))
                .thenAnswer(call -> call.<Supplier<OsUpdateInstallDispatch>>getArgument(2).get());
        when(natsAudit.parentEventId()).thenReturn("event-parent");
        when(natsAudit.rootEventId()).thenReturn("event-root");
        stubEveryCommandStoredAndCarried();

        // execution
        OsUpdateInstallDispatch osUpdateInstallDispatch =
                osUpdateInstallDispatchService.dispatchOfPolicy(sendable, osUpdatePolicy, startBeforeByMachineId);

        // verifications
        assertThat(osUpdateInstallDispatch.getDeviceCount()).isEqualTo(2);
        verify(osUpdateInstallRequestDeviceRepository).saveAll(osUpdateInstallRequestDevicesCaptor.capture());
        assertThat(osUpdateInstallRequestDevicesCaptor.getValue())
                .extracting(OsUpdateInstallRequestDevice::getMachineId, OsUpdateInstallRequestDevice::getStartBefore,
                        OsUpdateInstallRequestDevice::getRequestedBy, OsUpdateInstallRequestDevice::getParentEventId,
                        OsUpdateInstallRequestDevice::getRootEventId)
                .containsExactly(tuple(MACHINE_ID, START_BEFORE, null, "event-parent", "event-root"),
                        tuple(OTHER_MACHINE_ID, OTHER_START_BEFORE, null, "event-parent", "event-root"));
        verify(deliveryRouter).dispatchAll(osUpdateInstallDeliverySeedsCaptor.capture());
        assertThat(osUpdateInstallDeliverySeedsCaptor.getValue())
                .extracting(OsUpdateInstallDeliverySeed::getMachineId, OsUpdateInstallDeliverySeed::getIdentifiers,
                        OsUpdateInstallDeliverySeed::getRestartDeadlineSeconds,
                        OsUpdateInstallDeliverySeed::getStartBefore)
                .containsExactly(
                        tuple(MACHINE_ID, List.of(IDENTIFIER_A), RESTART_DEADLINE_SECONDS, START_BEFORE),
                        tuple(OTHER_MACHINE_ID, List.of(IDENTIFIER_B), RESTART_DEADLINE_SECONDS, OTHER_START_BEFORE));
    }

    @Test
    void findSendableOfPolicy_commandOnItsWayWhoseStartBeforePassed_itsUpdateSentAgainAndTheOldOneWithdrawn() {
        // setup
        OsUpdate released = osUpdate(IDENTIFIER_A, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        List<OsUpdateIdentifiersOfMachine> waiting = List.of(waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B));
        OsUpdate releasedToo = osUpdate(IDENTIFIER_B, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A, IDENTIFIER_B), released, releasedToo);
        Instant passed = Instant.now().minusSeconds(60);
        Instant ahead = Instant.now().plusSeconds(3_600);
        OsUpdateInstallRequestDevice expired = commandOnItsWay(IDENTIFIER_A, passed);
        OsUpdateInstallRequestDevice stillStartable = commandOnItsWay(IDENTIFIER_B, ahead);
        when(osUpdateInstallRequestDeviceRepository.findByStatusAndMachineIdInAndCreatedAtAfter(
                eq(OsUpdateInstallRequestDeviceStatus.SENT), eq(Set.of(MACHINE_ID)), any(Instant.class)))
                .thenReturn(List.of(expired, stillStartable));
        stubEveryDeviceConnectedAndReachable();

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendableOfPolicy(waiting, RELEASED_BEFORE);

        // verifications
        assertThat(sendable).extracting(OsUpdateIdentifiersOfMachine::getIdentifiers)
                .containsExactly(List.of(IDENTIFIER_A));
        verify(osUpdateInstallRequestDeviceRepository, never()).findByStatusAndCreatedAtAfter(any(), any());
        verify(deliveryTracker).cancelUndelivered(DeliveryType.OS_UPDATE_INSTALL, expired.getRequestId(), MACHINE_ID,
                "its install window passed");
        verifyNoMoreInteractions(deliveryTracker);
    }

    @Test
    void findSendableOfPolicy_passedCommandWithdrawn_itsMissedWindowStored() {
        // setup
        OsUpdateInstallRequestDevice expired = passedCommandOnItsWay();
        when(deliveryTracker.cancelUndelivered(DeliveryType.OS_UPDATE_INSTALL, expired.getRequestId(), MACHINE_ID,
                "its install window passed")).thenReturn(true);

        // execution
        osUpdateInstallDispatchService.findSendableOfPolicy(List.of(waiting(MACHINE_ID, IDENTIFIER_A)), RELEASED_BEFORE);

        // verifications
        verify(natsAudit).recordInstallWindowPassed(expired);
    }

    @Test
    void findSendableOfPolicy_passedCommandAlreadyTakenByTheDevice_noMissedWindowStored() {
        // setup
        OsUpdateInstallRequestDevice expired = passedCommandOnItsWay();
        when(deliveryTracker.cancelUndelivered(DeliveryType.OS_UPDATE_INSTALL, expired.getRequestId(), MACHINE_ID,
                "its install window passed")).thenReturn(false);

        // execution
        osUpdateInstallDispatchService.findSendableOfPolicy(List.of(waiting(MACHINE_ID, IDENTIFIER_A)), RELEASED_BEFORE);

        // verifications
        verifyNoInteractions(natsAudit);
    }

    @Test
    void findSendableOfPolicy_releasedBeforeTheDay_sentAndReleasedAfterItWaits() {
        // setup
        OsUpdate released = osUpdate(IDENTIFIER_A, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        OsUpdate tooNew = osUpdate(IDENTIFIER_B, OsUpdateType.SOFTWARE, AFTER_THE_DAY, null);
        List<OsUpdateIdentifiersOfMachine> waiting = List.of(waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B));
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A, IDENTIFIER_B), released, tooNew);
        stubEveryDeviceConnectedAndReachable();

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendableOfPolicy(waiting, RELEASED_BEFORE);

        // verifications
        assertThat(sendable)
                .extracting(OsUpdateIdentifiersOfMachine::getMachineId, OsUpdateIdentifiersOfMachine::getIdentifiers)
                .containsExactly(tuple(MACHINE_ID, List.of(IDENTIFIER_A)));
    }

    @Test
    void findSendableOfPolicy_noReleaseDate_firstSeenCountsAsTheRelease() {
        // setup
        OsUpdate seenLongAgo = osUpdate(IDENTIFIER_A, OsUpdateType.SOFTWARE, null, BEFORE_THE_DAY);
        OsUpdate seenRecently = osUpdate(IDENTIFIER_B, OsUpdateType.SOFTWARE, null, AFTER_THE_DAY);
        List<OsUpdateIdentifiersOfMachine> waiting = List.of(waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B));
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A, IDENTIFIER_B), seenLongAgo, seenRecently);
        stubEveryDeviceConnectedAndReachable();

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendableOfPolicy(waiting, RELEASED_BEFORE);

        // verifications
        assertThat(sendable).extracting(OsUpdateIdentifiersOfMachine::getIdentifiers)
                .containsExactly(List.of(IDENTIFIER_A));
    }

    @Test
    void findSendableOfPolicy_driverSkippedUnknownAndUndatedUpdates_noneSentAndTheDeviceAbsent() {
        // setup
        OsUpdate driver = osUpdate(IDENTIFIER_A, OsUpdateType.DRIVER, BEFORE_THE_DAY, null);
        OsUpdate skipped = osUpdate(IDENTIFIER_B, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        skipped.setSkippedAt(BEFORE_THE_DAY);
        OsUpdate undated = osUpdate(IDENTIFIER_C, OsUpdateType.SOFTWARE, null, null);
        String unknownIdentifier = "update-d:1";
        List<OsUpdateIdentifiersOfMachine> waiting =
                List.of(waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B, IDENTIFIER_C, unknownIdentifier));
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A, IDENTIFIER_B, IDENTIFIER_C, unknownIdentifier),
                driver, skipped, undated);
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, Set.of())).thenReturn(Set.of());

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendableOfPolicy(waiting, RELEASED_BEFORE);

        // verifications
        assertThat(sendable).isEmpty();
    }

    @Test
    void findSendable_technicianAndAnUpdateTheTenantDoesNotHave_sent() {
        // setup
        String unknownIdentifier = "update-d:1";
        List<OsUpdateIdentifiersOfMachine> waiting = List.of(waiting(MACHINE_ID, unknownIdentifier));
        stubUpdatesOfTheTenant(Set.of(unknownIdentifier));
        stubEveryDeviceConnectedAndReachable();

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendable(waiting, null);

        // verifications
        assertThat(sendable).extracting(OsUpdateIdentifiersOfMachine::getIdentifiers)
                .containsExactly(List.of(unknownIdentifier));
    }

    @Test
    void findSendable_archivedOrPendingDeletionDevice_leftOutAndOnlyTheConnectedOnesAskedForTheRoute() {
        // setup
        String archivedMachineId = "machine-archived";
        List<OsUpdateIdentifiersOfMachine> waiting = List.of(waiting(MACHINE_ID, IDENTIFIER_A),
                waiting(OTHER_MACHINE_ID, IDENTIFIER_A), waiting(archivedMachineId, IDENTIFIER_A));
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A));
        when(machineRepository.findMachineIdsByMachineIdInAndStatusIn(
                Set.of(MACHINE_ID, OTHER_MACHINE_ID, archivedMachineId), DeviceStatus.CONNECTED))
                .thenReturn(List.of(machineIdView(MACHINE_ID)));
        stubEveryDeviceReachable();

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendable(waiting, null);

        // verifications
        assertThat(sendable).extracting(OsUpdateIdentifiersOfMachine::getMachineId).containsExactly(MACHINE_ID);
        verify(deliveryRouter).reachable(DeliveryType.OS_UPDATE_INSTALL, Set.of(MACHINE_ID));
    }

    @Test
    void findSendableOfPolicy_deviceOfThePolicyArchived_noCommandForIt() {
        // setup
        OsUpdate released = osUpdate(IDENTIFIER_A, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        List<OsUpdateIdentifiersOfMachine> waiting = List.of(waiting(MACHINE_ID, IDENTIFIER_A));
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A), released);
        when(machineRepository.findMachineIdsByMachineIdInAndStatusIn(Set.of(MACHINE_ID), DeviceStatus.CONNECTED))
                .thenReturn(List.of());
        when(deliveryRouter.reachable(DeliveryType.OS_UPDATE_INSTALL, Set.of())).thenReturn(Set.of());

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendableOfPolicy(waiting, RELEASED_BEFORE);

        // verifications
        assertThat(sendable).isEmpty();
    }

    @Test
    void findSendable_updatesTheAgentRefusesNamedByTheTechnician_leftOutAndTheOthersSent() {
        // setup
        String identifierD = "update-d:1";
        String identifierE = "update-e:1";
        OsUpdate driver = osUpdate(IDENTIFIER_A, OsUpdateType.DRIVER, BEFORE_THE_DAY, null);
        OsUpdate optional = osUpdate(IDENTIFIER_B, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        optional.setBrowseOnly(true);
        OsUpdate upgrade = osUpdate(IDENTIFIER_C, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        upgrade.setClassification(OsUpdateClassification.OS_VERSION);
        OsUpdate asksTheUser = osUpdate(identifierD, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        asksTheUser.setCanRequestUserInput(true);
        OsUpdate security = osUpdate(identifierE, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        security.setClassification(OsUpdateClassification.SECURITY);
        security.setBrowseOnly(false);
        security.setCanRequestUserInput(false);
        List<OsUpdateIdentifiersOfMachine> waiting =
                List.of(waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B, IDENTIFIER_C, identifierD, identifierE));
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A, IDENTIFIER_B, IDENTIFIER_C, identifierD, identifierE),
                driver, optional, upgrade, asksTheUser, security);
        stubEveryDeviceConnectedAndReachable();

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable = osUpdateInstallDispatchService.findSendable(waiting, MACHINE_ID);

        // verifications
        assertThat(sendable).extracting(OsUpdateIdentifiersOfMachine::getIdentifiers)
                .containsExactly(List.of(identifierE));
    }

    @Test
    void findSendableOfPolicy_updatesTheAgentRefuses_leftOut() {
        // setup
        OsUpdate optional = osUpdate(IDENTIFIER_A, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        optional.setBrowseOnly(true);
        OsUpdate withALicenseToAccept = osUpdate(IDENTIFIER_D, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        withALicenseToAccept.setEulaAccepted(false);
        OsUpdate upgrade = osUpdate(IDENTIFIER_B, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        upgrade.setClassification(OsUpdateClassification.OS_VERSION);
        OsUpdate quality = osUpdate(IDENTIFIER_C, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null);
        quality.setClassification(OsUpdateClassification.QUALITY);
        List<OsUpdateIdentifiersOfMachine> waiting =
                List.of(waiting(MACHINE_ID, IDENTIFIER_A, IDENTIFIER_B, IDENTIFIER_C, IDENTIFIER_D));
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A, IDENTIFIER_B, IDENTIFIER_C, IDENTIFIER_D), optional, upgrade,
                quality, withALicenseToAccept);
        stubEveryDeviceConnectedAndReachable();

        // execution
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendableOfPolicy(waiting, RELEASED_BEFORE);

        // verifications
        assertThat(sendable).extracting(OsUpdateIdentifiersOfMachine::getIdentifiers)
                .containsExactly(List.of(IDENTIFIER_C));
    }

    private OsUpdateInstallRequestDevice passedCommandOnItsWay() {
        stubUpdatesOfTheTenant(Set.of(IDENTIFIER_A), osUpdate(IDENTIFIER_A, OsUpdateType.SOFTWARE, BEFORE_THE_DAY, null));
        OsUpdateInstallRequestDevice expired = commandOnItsWay(IDENTIFIER_A, Instant.now().minusSeconds(60));
        when(osUpdateInstallRequestDeviceRepository.findByStatusAndMachineIdInAndCreatedAtAfter(
                eq(OsUpdateInstallRequestDeviceStatus.SENT), eq(Set.of(MACHINE_ID)), any(Instant.class)))
                .thenReturn(List.of(expired));
        stubEveryDeviceConnectedAndReachable();
        return expired;
    }

    private void stubEveryCommandStoredAndCarried() {
        List<DeliverySeed> noSeed = List.of();
        when(osUpdateInstallRequestDeviceRepository.saveAll(anyList())).thenAnswer(returnsFirstArg());
        when(deliveryRouter.dispatchAll(anyCollection())).thenReturn(noSeed);
    }

    private void stubEveryDeviceConnectedAndReachable() {
        when(machineRepository.findMachineIdsByMachineIdInAndStatusIn(anySet(), eq(DeviceStatus.CONNECTED)))
                .thenAnswer(invocation -> invocation.<Set<String>>getArgument(0).stream()
                        .map(OsUpdateInstallDispatchServiceTest::machineIdView)
                        .toList());
        stubEveryDeviceReachable();
    }

    private static MachineIdView machineIdView(String machineId) {
        return () -> machineId;
    }

    private void stubEveryDeviceReachable() {
        when(deliveryRouter.reachable(eq(DeliveryType.OS_UPDATE_INSTALL), anySet()))
                .thenAnswer(invocation -> invocation.getArgument(1));
    }

    private void stubUpdatesOfTheTenant(Set<String> identifiers, OsUpdate... osUpdates) {
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.WINDOWS, identifiers))
                .thenReturn(List.of(osUpdates));
    }

    private static OsUpdateIdentifiersOfMachine waiting(String machineId, String... identifiers) {
        return OsUpdateIdentifiersOfMachine.builder()
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .identifiers(List.of(identifiers))
                .build();
    }

    private static OsUpdate osUpdate(String identifier, OsUpdateType updateType, Instant publishedAt,
                                     Instant firstSeenAt) {
        return OsUpdate.builder()
                .tenantId(TENANT_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .updateType(updateType)
                .publishedAt(publishedAt)
                .firstSeenAt(firstSeenAt)
                .build();
    }

    private static OsUpdateInstallRequestDevice commandOnItsWay(String identifier, Instant startBefore) {
        return OsUpdateInstallRequestDevice.builder()
                .tenantId(TENANT_ID)
                .requestId("request-" + identifier)
                .machineId(MACHINE_ID)
                .identifiers(List.of(identifier))
                .status(OsUpdateInstallRequestDeviceStatus.SENT)
                .startBefore(startBefore)
                .build();
    }
}
