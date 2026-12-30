package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.config.MongoIndexConfig;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class DeviceOsRepositoriesIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String OTHER_TENANT_ID = "tenant-2";
    private static final String MACHINE_ID = "machine-1";
    private static final String OTHER_MACHINE_ID = "machine-2";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    // WARNING: history rows older than the retention are deleted by the TTL monitor of the container, so every
    // install time of this class is counted from now
    private static final Duration RETENTION = DeviceOsUpdateHistoryEntry.RETENTION;
    private static final Instant LATER = Instant.now().truncatedTo(ChronoUnit.MILLIS).minus(RETENTION.dividedBy(10));
    private static final Instant RECEIVED_AT = LATER.minus(RETENTION.dividedBy(100));
    private static final Instant EARLIER = RECEIVED_AT.minus(11, ChronoUnit.SECONDS);

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private DeviceOsStateRepository deviceOsStateRepository;
    @Autowired private DeviceOsPendingUpdateRepository deviceOsPendingUpdateRepository;
    @Autowired private OsUpdateRepository osUpdateRepository;
    @Autowired private DeviceOsUpdateHistoryRepository deviceOsUpdateHistoryRepository;
    @Autowired private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;

    @BeforeEach
    void setUp() {
        MongoPersistentEntityIndexResolver indexResolver =
                new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext());
        Stream.of(DeviceOsState.class, DeviceOsPendingUpdate.class, OsUpdate.class, DeviceOsUpdateHistoryEntry.class,
                        OsUpdateOnDevice.class)
                .forEach(document -> indexResolver.resolveIndexFor(document)
                        .forEach(mongoTemplate.indexOps(document)::createIndex));
        deviceOsStateRepository.deleteAll();
        deviceOsPendingUpdateRepository.deleteAll();
        osUpdateRepository.deleteAll();
        deviceOsUpdateHistoryRepository.deleteAll();
        osUpdateOnDeviceRepository.deleteAll();
    }

    @Test
    void saveState_firstStateOfTheDevice_storedWithVersionZero() {
        // setup
        DeviceOsState reported = state(TENANT_ID, RECEIVED_AT, "26100.4061");

        // execution
        deviceOsStateRepository.save(reported);

        // verifications
        assertThat(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).get()
                .extracting(DeviceOsState::getVersion, DeviceOsState::getReceivedAt, DeviceOsState::getOsBuild)
                .containsExactly(0L, RECEIVED_AT, "26100.4061");
    }

    @Test
    void saveState_stateWithTheStoredIdAndVersion_replacedWholesaleAndTheVersionMovesOn() {
        // setup
        DeviceOsState stored = state(TENANT_ID, EARLIER, "26100.3915");
        stored.setOsVersion("11 24H2");
        stored = deviceOsStateRepository.save(stored);
        DeviceOsState reported = state(TENANT_ID, RECEIVED_AT, "26100.4061");
        reported.setId(stored.getId());
        reported.setVersion(stored.getVersion());

        // execution
        deviceOsStateRepository.save(reported);

        // verifications
        assertThat(deviceOsStateRepository.findAll())
                .extracting(DeviceOsState::getVersion, DeviceOsState::getReceivedAt, DeviceOsState::getOsBuild,
                        DeviceOsState::getOsVersion)
                .containsExactly(tuple(1L, RECEIVED_AT, "26100.4061", null));
    }

    @Test
    void saveState_staleCopyOfAStateReplacedMeanwhile_throwsOptimisticLockingFailureAndTheNewerStateStays() {
        // setup
        deviceOsStateRepository.save(state(TENANT_ID, EARLIER, "26100.3915"));
        DeviceOsState staleCopy = deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID).orElseThrow();
        DeviceOsState freshCopy = deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID).orElseThrow();
        freshCopy.setReceivedAt(LATER);
        freshCopy.setOsBuild("26100.4061");
        deviceOsStateRepository.save(freshCopy);
        staleCopy.setReceivedAt(RECEIVED_AT);
        staleCopy.setOsBuild("26100.4000");

        // execution
        OptimisticLockingFailureException ex =
                assertThrows(OptimisticLockingFailureException.class, () -> deviceOsStateRepository.save(staleCopy));

        // verifications
        assertThat(ex.getMessage()).contains("device_os_states");
        assertThat(deviceOsStateRepository.findAll())
                .extracting(DeviceOsState::getVersion, DeviceOsState::getReceivedAt, DeviceOsState::getOsBuild)
                .containsExactly(tuple(1L, LATER, "26100.4061"));
    }

    @Test
    void saveState_secondNewStateOfTheSameDevice_throwsDuplicateKeyOfTheUniqueIndex() {
        // setup
        deviceOsStateRepository.save(state(TENANT_ID, EARLIER, "26100.3915"));
        DeviceOsState concurrentFirst = state(TENANT_ID, RECEIVED_AT, "26100.4061");

        // execution
        DuplicateKeyException ex =
                assertThrows(DuplicateKeyException.class, () -> deviceOsStateRepository.save(concurrentFirst));

        // verifications
        assertThat(ex.getMessage()).contains("tenant_machine");
        assertThat(deviceOsStateRepository.findAll()).extracting(DeviceOsState::getOsBuild)
                .containsExactly("26100.3915");
    }

    @Test
    void saveState_sameMachineIdInTwoTenants_eachTenantKeepsItsOwnState() {
        // setup
        deviceOsStateRepository.save(state(TENANT_ID, RECEIVED_AT, "26100.4061"));

        // execution
        deviceOsStateRepository.save(state(OTHER_TENANT_ID, EARLIER, "26100.3915"));

        // verifications
        assertThat(deviceOsStateRepository.findAll())
                .extracting(DeviceOsState::getTenantId, DeviceOsState::getOsBuild)
                .containsExactlyInAnyOrder(tuple(TENANT_ID, "26100.4061"), tuple(OTHER_TENANT_ID, "26100.3915"));
    }

    @Test
    void findPageOfPolicy_devicesWhoseAgentCannotInstallOsUpdates_onlyTheOnesThatCanPageByPage() {
        // setup
        List<DeviceOsState> deviceOsStates = Stream.of(true, null, false, true, true)
                .map(osUpdateInstall -> {
                    DeviceOsState deviceOsState = state(TENANT_ID, RECEIVED_AT, "26100.4061");
                    deviceOsState.setMachineId("machine-" + new ObjectId());
                    deviceOsState.setOsUpdatePolicyId("policy-1");
                    deviceOsState.setOsUpdateInstall(osUpdateInstall);
                    return deviceOsStateRepository.save(deviceOsState);
                })
                .toList();
        List<String> installableIds = List.of(deviceOsStates.get(0).getId(), deviceOsStates.get(3).getId(),
                deviceOsStates.get(4).getId());

        // execution
        List<DeviceOsState> firstPage = deviceOsStateRepository
                .findByOsUpdatePolicyIdAndOsUpdateInstallTrueOrderByIdAsc("policy-1", Limit.of(2));
        List<DeviceOsState> nextPage =
                deviceOsStateRepository.findByOsUpdatePolicyIdAndOsUpdateInstallTrueAndIdGreaterThanOrderByIdAsc(
                        "policy-1", firstPage.getLast().getId(), Limit.of(2));

        // verifications
        assertThat(Stream.concat(firstPage.stream(), nextPage.stream()).map(DeviceOsState::getId))
                .containsExactlyElementsOf(installableIds);
    }

    @Test
    void findByTenantIdAndPlatform_notManageableDevice_itsStateAndReasonsLoaded() {
        // setup
        DeviceOsState deviceOsState = state(TENANT_ID, RECEIVED_AT, "26100.4061");
        deviceOsState.setOrganizationId(ORGANIZATION_ID);
        deviceOsState.setManageability(notManageable());
        deviceOsStateRepository.save(deviceOsState);
        List<String> organizationIds = List.of(ORGANIZATION_ID);

        // execution
        List<DeviceOsState> ofTheTenant = deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID,
                OsPlatform.WINDOWS);
        List<DeviceOsState> ofTheOrganizations = deviceOsStateRepository.findByTenantIdAndPlatformAndOrganizationIdIn(
                TENANT_ID, OsPlatform.WINDOWS, organizationIds);

        // verifications
        assertThat(Stream.concat(ofTheTenant.stream(), ofTheOrganizations.stream()))
                .extracting(DeviceOsState::getManageability)
                .containsExactly(notManageable(), notManageable());
    }

    @Test
    void savePendingUpdate_sameIdentifierTwiceOnOneDevice_throwsDuplicateKeyOfTheUniqueIndex() {
        // setup
        deviceOsPendingUpdateRepository.save(pendingUpdate(MACHINE_ID, "kb-1", EARLIER));
        deviceOsPendingUpdateRepository.save(pendingUpdate(OTHER_MACHINE_ID, "kb-1", EARLIER));
        DeviceOsPendingUpdate sameAgain = pendingUpdate(MACHINE_ID, "kb-1", RECEIVED_AT);

        // execution
        DuplicateKeyException ex =
                assertThrows(DuplicateKeyException.class, () -> deviceOsPendingUpdateRepository.save(sameAgain));

        // verifications
        assertThat(ex.getMessage()).contains("tenant_machine_identifier");
        assertThat(deviceOsPendingUpdateRepository.findAll())
                .extracting(DeviceOsPendingUpdate::getMachineId, DeviceOsPendingUpdate::getDiscoveredAt)
                .containsExactlyInAnyOrder(tuple(MACHINE_ID, EARLIER), tuple(OTHER_MACHINE_ID, EARLIER));
    }

    @Test
    void saveOsUpdate_sameIdentifierTwiceInOneTenantAndPlatform_throwsDuplicateKeyAndTheFirstDescriptionStays() {
        // setup
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, "kb-1", "First description"));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.MACOS, "kb-1", "Of another platform"));
        osUpdateRepository.save(osUpdate(OTHER_TENANT_ID, OsPlatform.WINDOWS, "kb-1", "Of another tenant"));
        OsUpdate describedAgain = osUpdate(TENANT_ID, OsPlatform.WINDOWS, "kb-1", "Second description");

        // execution
        DuplicateKeyException ex = assertThrows(DuplicateKeyException.class, () -> osUpdateRepository.save(describedAgain));

        // verifications
        assertThat(ex.getMessage()).contains("tenant_platform_identifier");
        assertThat(osUpdateRepository.findAll())
                .extracting(OsUpdate::getTenantId, OsUpdate::getPlatform, OsUpdate::getDisplayName)
                .containsExactlyInAnyOrder(
                        tuple(TENANT_ID, OsPlatform.WINDOWS, "First description"),
                        tuple(TENANT_ID, OsPlatform.MACOS, "Of another platform"),
                        tuple(OTHER_TENANT_ID, OsPlatform.WINDOWS, "Of another tenant"));
    }

    @Test
    void saveHistoryEntry_sameEntryKeyTwiceOnOneDevice_throwsDuplicateKeyOfTheUniqueIndex() {
        // setup
        deviceOsUpdateHistoryRepository.save(historyEntry(TENANT_ID, MACHINE_ID, "kb-0", EARLIER));
        deviceOsUpdateHistoryRepository.save(historyEntry(TENANT_ID, OTHER_MACHINE_ID, "kb-0", EARLIER));
        DeviceOsUpdateHistoryEntry sameAgain = historyEntry(TENANT_ID, MACHINE_ID, "kb-0", EARLIER);

        // execution
        DuplicateKeyException ex =
                assertThrows(DuplicateKeyException.class, () -> deviceOsUpdateHistoryRepository.save(sameAgain));

        // verifications
        assertThat(ex.getMessage()).contains("tenant_machine_entry");
        assertThat(deviceOsUpdateHistoryRepository.findAll()).hasSize(2);
    }

    @Test
    void findPendingUpdates_sameDiscoveredAt_newestFirstThenByIdentifier() {
        // setup
        deviceOsPendingUpdateRepository.saveAll(List.of(
                pendingUpdate(MACHINE_ID, "b-update", RECEIVED_AT),
                pendingUpdate(MACHINE_ID, "a-update", RECEIVED_AT),
                pendingUpdate(MACHINE_ID, "c-update", EARLIER),
                pendingUpdate(OTHER_MACHINE_ID, "of-another-machine", LATER)));

        // execution
        List<DeviceOsPendingUpdate> found = deviceOsPendingUpdateRepository
                .findByTenantIdAndMachineIdOrderByDiscoveredAtDescIdentifierAsc(TENANT_ID, MACHINE_ID);

        // verifications
        assertThat(found).extracting(DeviceOsPendingUpdate::getIdentifier)
                .containsExactly("a-update", "b-update", "c-update");
    }

    @Test
    void findOsUpdatesByIdentifierIn_sameIdentifierElsewhere_onlyTheOnesOfThatTenantAndPlatformAmongTheAsked() {
        // setup
        osUpdateRepository.saveAll(List.of(
                osUpdate(TENANT_ID, OsPlatform.WINDOWS, "kb-1", "Asked and stored"),
                osUpdate(TENANT_ID, OsPlatform.WINDOWS, "kb-2", "Not asked"),
                osUpdate(TENANT_ID, OsPlatform.MACOS, "kb-1", "Of another platform"),
                osUpdate(OTHER_TENANT_ID, OsPlatform.WINDOWS, "kb-1", "Of another tenant")));

        // execution
        List<OsUpdate> found = osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                TENANT_ID, OsPlatform.WINDOWS, List.of("kb-1", "kb-3"));

        // verifications
        assertThat(found).extracting(OsUpdate::getDisplayName).containsExactly("Asked and stored");
    }

    @Test
    void findHistoryByEntryKeyIn_sameEntryKeyElsewhere_onlyTheOnesOfThatTenantAndMachineAmongTheAsked() {
        // setup
        DeviceOsUpdateHistoryEntry askedAndStored = historyEntry(TENANT_ID, MACHINE_ID, "kb-0", EARLIER);
        deviceOsUpdateHistoryRepository.saveAll(List.of(
                askedAndStored,
                historyEntry(TENANT_ID, MACHINE_ID, "kb-1", RECEIVED_AT),
                historyEntry(TENANT_ID, OTHER_MACHINE_ID, "kb-0", EARLIER),
                historyEntry(OTHER_TENANT_ID, MACHINE_ID, "kb-0", EARLIER)));
        List<String> asked = List.of(askedAndStored.getEntryKey(), "never-stored|0|INSTALL");

        // execution
        List<DeviceOsUpdateHistoryEntry> found =
                deviceOsUpdateHistoryRepository.findByTenantIdAndMachineIdAndEntryKeyIn(TENANT_ID, MACHINE_ID, asked);

        // verifications
        assertThat(found)
                .extracting(DeviceOsUpdateHistoryEntry::getTenantId, DeviceOsUpdateHistoryEntry::getMachineId,
                        DeviceOsUpdateHistoryEntry::getIdentifier)
                .containsExactly(tuple(TENANT_ID, MACHINE_ID, "kb-0"));
    }

    @Test
    void findPage_cursorOfTheLastEntryOfAPage_nextPageContinuesWithoutLossOrRepeatAcrossTheSameInstant() {
        // setup
        deviceOsUpdateHistoryRepository.saveAll(List.of(
                historyEntry(TENANT_ID, MACHINE_ID, "newest", LATER),
                historyEntry(TENANT_ID, MACHINE_ID, "same-instant-a", RECEIVED_AT),
                historyEntry(TENANT_ID, MACHINE_ID, "same-instant-b", RECEIVED_AT),
                historyEntry(TENANT_ID, MACHINE_ID, "same-instant-c", RECEIVED_AT),
                historyEntry(TENANT_ID, MACHINE_ID, "oldest", EARLIER),
                historyEntry(TENANT_ID, OTHER_MACHINE_ID, "of-another-machine", LATER)));
        List<DeviceOsUpdateHistoryEntry> firstPage =
                deviceOsUpdateHistoryRepository.findPage(TENANT_ID, MACHINE_ID, null, 2);
        String cursor = deviceOsUpdateHistoryRepository.encodeCursor(firstPage.getLast());

        // execution
        List<DeviceOsUpdateHistoryEntry> secondPage =
                deviceOsUpdateHistoryRepository.findPage(TENANT_ID, MACHINE_ID, cursor, 10);

        // verifications
        assertThat(firstPage).extracting(DeviceOsUpdateHistoryEntry::getInstalledAt)
                .containsExactly(LATER, RECEIVED_AT);
        assertThat(secondPage).extracting(DeviceOsUpdateHistoryEntry::getInstalledAt)
                .containsExactly(RECEIVED_AT, RECEIVED_AT, EARLIER);
        assertThat(Stream.concat(firstPage.stream(), secondPage.stream()))
                .extracting(DeviceOsUpdateHistoryEntry::getIdentifier)
                .containsExactlyInAnyOrder("newest", "same-instant-a", "same-instant-b", "same-instant-c", "oldest");
    }

    @Test
    void deleteByTenantIdAndMachineId_deviceWithEverything_itsStateAndPendingUpdatesAndHistoryRemovedOnly() {
        // setup
        deviceOsStateRepository.save(state(TENANT_ID, RECEIVED_AT, "26100.4061"));
        DeviceOsState ofAnotherMachine = state(TENANT_ID, RECEIVED_AT, "26100.4061");
        ofAnotherMachine.setMachineId(OTHER_MACHINE_ID);
        deviceOsStateRepository.save(ofAnotherMachine);
        deviceOsPendingUpdateRepository.saveAll(List.of(
                pendingUpdate(MACHINE_ID, "kb-1", RECEIVED_AT), pendingUpdate(OTHER_MACHINE_ID, "kb-1", RECEIVED_AT)));
        deviceOsUpdateHistoryRepository.saveAll(List.of(
                historyEntry(TENANT_ID, MACHINE_ID, "kb-0", EARLIER),
                historyEntry(TENANT_ID, OTHER_MACHINE_ID, "kb-0", EARLIER)));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.MACOS, "kb-1", "Stays"));

        // execution
        long removedStates = deviceOsStateRepository.deleteByTenantIdAndMachineId(TENANT_ID, MACHINE_ID);
        long removedPendingUpdates = deviceOsPendingUpdateRepository.deleteByTenantIdAndMachineId(TENANT_ID, MACHINE_ID);
        long removedHistoryEntries = deviceOsUpdateHistoryRepository.deleteByTenantIdAndMachineId(TENANT_ID, MACHINE_ID);

        // verifications
        assertThat(List.of(removedStates, removedPendingUpdates, removedHistoryEntries)).containsExactly(1L, 1L, 1L);
        assertThat(deviceOsStateRepository.existsByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).isFalse();
        assertThat(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, OTHER_MACHINE_ID)).isPresent();
        assertThat(deviceOsPendingUpdateRepository.findAll()).extracting(DeviceOsPendingUpdate::getMachineId)
                .containsExactly(OTHER_MACHINE_ID);
        assertThat(deviceOsUpdateHistoryRepository.findAll()).extracting(DeviceOsUpdateHistoryEntry::getMachineId)
                .containsExactly(OTHER_MACHINE_ID);
        assertThat(osUpdateRepository.findAll()).extracting(OsUpdate::getDisplayName).containsExactly("Stays");
    }

    @Test
    void osUpdateDevices_rowsOfTwoMachinesAndTwoTenants_foundAndDeletedForTheMachineOfTheTenantOnly() {
        // setup
        osUpdateOnDeviceRepository.saveAll(List.of(
                osUpdateOnDevice(TENANT_ID, MACHINE_ID, "kb-1"),
                osUpdateOnDevice(TENANT_ID, MACHINE_ID, "kb-2"),
                osUpdateOnDevice(TENANT_ID, OTHER_MACHINE_ID, "kb-1"),
                osUpdateOnDevice(OTHER_TENANT_ID, MACHINE_ID, "kb-1")));

        // execution
        List<OsUpdateOnDevice> found = osUpdateOnDeviceRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID);
        long removed = osUpdateOnDeviceRepository.deleteByTenantIdAndMachineId(TENANT_ID, MACHINE_ID);

        // verifications
        assertThat(found).extracting(OsUpdateOnDevice::getIdentifier).containsExactlyInAnyOrder("kb-1", "kb-2");
        assertThat(removed).isEqualTo(2L);
        assertThat(osUpdateOnDeviceRepository.findAll())
                .extracting(OsUpdateOnDevice::getTenantId, OsUpdateOnDevice::getMachineId)
                .containsExactlyInAnyOrder(tuple(TENANT_ID, OTHER_MACHINE_ID), tuple(OTHER_TENANT_ID, MACHINE_ID));
    }

    @Test
    void countDevicesByIdentifierAndStatus_rowsOfOtherUpdatesPlatformsAndTenants_devicesOfTheAskedUpdatesPerStatus() {
        // setup
        List<OsUpdateOnDevice> osUpdateOnDevices = osUpdateOnDevicesOfTwoOrganizations();
        osUpdateOnDeviceRepository.saveAll(osUpdateOnDevices);
        List<String> identifiers = List.of("kb-1", "kb-2");

        // execution
        List<OsUpdateOnDeviceStatusCount> statusCounts =
                osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatus(OsPlatform.WINDOWS, identifiers, TENANT_ID);

        // verifications
        assertThat(statusCounts).containsExactlyInAnyOrder(
                new OsUpdateOnDeviceStatusCount("kb-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, 2L),
                new OsUpdateOnDeviceStatusCount("kb-1", OsUpdateOnDeviceStatus.FAILED, 1L),
                new OsUpdateOnDeviceStatusCount("kb-1", OsUpdateOnDeviceStatus.INSTALLED, 1L),
                new OsUpdateOnDeviceStatusCount("kb-2", OsUpdateOnDeviceStatus.RESTART_PENDING, 1L));
    }

    @Test
    void countDevicesByIdentifierAndStatusInOrganizations_devicesOfAnotherOrganization_notCounted() {
        // setup
        List<OsUpdateOnDevice> osUpdateOnDevices = osUpdateOnDevicesOfTwoOrganizations();
        osUpdateOnDeviceRepository.saveAll(osUpdateOnDevices);
        List<String> identifiers = List.of("kb-1", "kb-2");
        List<String> organizationIds = List.of(ORGANIZATION_ID);

        // execution
        List<OsUpdateOnDeviceStatusCount> statusCounts =
                osUpdateOnDeviceRepository.countDevicesByIdentifierAndStatusInOrganizations(
                        OsPlatform.WINDOWS, identifiers, organizationIds, TENANT_ID);

        // verifications
        assertThat(statusCounts).containsExactlyInAnyOrder(
                new OsUpdateOnDeviceStatusCount("kb-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, 1L),
                new OsUpdateOnDeviceStatusCount("kb-1", OsUpdateOnDeviceStatus.FAILED, 1L),
                new OsUpdateOnDeviceStatusCount("kb-2", OsUpdateOnDeviceStatus.RESTART_PENDING, 1L));
    }

    @Test
    void findIdentifiersByPlatformInOrganizations_rowsOfTwoPlatforms_distinctIdentifiersOfTheOrganizationsPerPlatform() {
        // setup
        List<OsUpdateOnDevice> osUpdateOnDevices = osUpdateOnDevicesOfTwoOrganizations();
        osUpdateOnDeviceRepository.saveAll(osUpdateOnDevices);
        List<String> organizationIds = List.of(ORGANIZATION_ID);
        List<String> otherOrganizationIds = List.of(OTHER_ORGANIZATION_ID);
        List<String> unknownOrganizationIds = List.of("org-unknown");

        // execution
        List<OsUpdateIdentifiersOfPlatform> ofOrganization =
                osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(organizationIds, TENANT_ID);
        List<OsUpdateIdentifiersOfPlatform> ofOtherOrganization =
                osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(otherOrganizationIds, TENANT_ID);
        List<OsUpdateIdentifiersOfPlatform> ofUnknownOrganization =
                osUpdateOnDeviceRepository.findIdentifiersByPlatformInOrganizations(unknownOrganizationIds, TENANT_ID);

        // verifications
        assertThat(ofOrganization).extracting(OsUpdateIdentifiersOfPlatform::getPlatform)
                .containsExactlyInAnyOrder(OsPlatform.WINDOWS, OsPlatform.MACOS);
        assertThat(ofOrganization)
                .filteredOn(identifiersOfPlatform -> identifiersOfPlatform.getPlatform() == OsPlatform.WINDOWS)
                .flatExtracting(OsUpdateIdentifiersOfPlatform::getIdentifiers)
                .containsExactlyInAnyOrder("kb-1", "kb-2", "kb-3");
        assertThat(ofOrganization)
                .filteredOn(identifiersOfPlatform -> identifiersOfPlatform.getPlatform() == OsPlatform.MACOS)
                .flatExtracting(OsUpdateIdentifiersOfPlatform::getIdentifiers)
                .containsExactly("kb-1");
        assertThat(ofOtherOrganization).singleElement().satisfies(identifiersOfPlatform -> {
            assertThat(identifiersOfPlatform.getPlatform()).isEqualTo(OsPlatform.WINDOWS);
            assertThat(identifiersOfPlatform.getIdentifiers()).containsExactly("kb-1");
        });
        assertThat(ofUnknownOrganization).isEmpty();
    }

    @Test
    void findPage_byStabilityPageByPage_everyDeviceOnceByScoreWithTheOnesNotRatedLastInBothDirections() {
        // setup
        osUpdateOnDeviceRepository.saveAll(List.of(
                rated("machine-1", 4.0),
                rated("machine-2", null),
                rated("machine-3", 2.5),
                rated("machine-4", 4.0),
                rated("machine-5", null)));
        OsUpdate kb1 = OsUpdate.builder().tenantId(TENANT_ID).platform(OsPlatform.WINDOWS).identifier("kb-1").build();

        // execution
        List<OsUpdateOnDevice> highestFirst = readPageByPage(kb1, new OsUpdateSort("stability", false));
        List<OsUpdateOnDevice> lowestFirst = readPageByPage(kb1, new OsUpdateSort("stability", true));

        // verifications
        assertThat(highestFirst).extracting(OsUpdateOnDevice::getStabilityScore)
                .containsExactly(4.0, 4.0, 2.5, null, null);
        assertThat(lowestFirst).extracting(OsUpdateOnDevice::getStabilityScore)
                .containsExactly(2.5, 4.0, 4.0, null, null);
        assertThat(highestFirst).extracting(OsUpdateOnDevice::getMachineId).doesNotHaveDuplicates().hasSize(5);
        assertThat(lowestFirst).extracting(OsUpdateOnDevice::getMachineId).doesNotHaveDuplicates().hasSize(5);
    }

    @Test
    void findPageOfDevice_pageByPage_byStatusTimeWithTheOnesWithoutOneLastInBothDirections() {
        // setup
        osUpdateOnDeviceRepository.saveAll(List.of(
                updateOfDevice(TENANT_ID, "kb-installed-earlier", OsUpdateOnDeviceStatus.INSTALLED, EARLIER),
                updateOfDevice(TENANT_ID, "kb-failed-later", OsUpdateOnDeviceStatus.FAILED, LATER),
                updateOfDevice(TENANT_ID, "kb-pending", OsUpdateOnDeviceStatus.NOT_INSTALLED, null),
                updateOfDevice(TENANT_ID, "kb-installed", OsUpdateOnDeviceStatus.INSTALLED, RECEIVED_AT),
                updateOfDevice(TENANT_ID, "kb-restart", OsUpdateOnDeviceStatus.RESTART_PENDING, null),
                updateOfDevice(OTHER_TENANT_ID, "kb-other-tenant", OsUpdateOnDeviceStatus.INSTALLED, LATER)));
        OsUpdateSort latestFirst = new OsUpdateSort("date", false);
        OsUpdateSort earliestFirst = new OsUpdateSort("date", true);

        // execution
        List<OsUpdateOnDevice> latestFirstRows = readDevicePageByPage(List.of(), latestFirst);
        List<OsUpdateOnDevice> earliestFirstRows = readDevicePageByPage(List.of(), earliestFirst);
        List<OsUpdateOnDevice> failedOrInstalled = osUpdateOnDeviceRepository.findPageOfDevice(TENANT_ID, MACHINE_ID,
                List.of(OsUpdateOnDeviceStatus.FAILED, OsUpdateOnDeviceStatus.INSTALLED), latestFirst, null, 10);

        // verifications
        assertThat(latestFirstRows).extracting(OsUpdateOnDevice::getIdentifier).containsExactly(
                "kb-failed-later", "kb-installed", "kb-installed-earlier", "kb-restart", "kb-pending");
        assertThat(earliestFirstRows).extracting(OsUpdateOnDevice::getIdentifier).containsExactly(
                "kb-installed-earlier", "kb-installed", "kb-failed-later", "kb-pending", "kb-restart");
        assertThat(failedOrInstalled).extracting(OsUpdateOnDevice::getIdentifier)
                .containsExactly("kb-failed-later", "kb-installed", "kb-installed-earlier");
    }

    @Test
    void findPage_byLastScanPageByPage_everyDeviceOnceByTheScanOfItsStateWithTheOneNeverScannedLastInBothDirections() {
        // setup
        osUpdateOnDeviceRepository.saveAll(List.of(
                rated("machine-1", null),
                rated("machine-2", null),
                rated("machine-3", null),
                rated("machine-4", null)));
        osUpdateOnDeviceRepository.save(osUpdateOnDevice(TENANT_ID, "machine-5", "kb-other"));
        deviceOsStateRepository.saveAll(List.of(
                scannedState(TENANT_ID, "machine-1", EARLIER),
                scannedState(TENANT_ID, "machine-2", LATER),
                scannedState(TENANT_ID, "machine-3", null),
                scannedState(TENANT_ID, "machine-4", RECEIVED_AT),
                scannedState(TENANT_ID, "machine-5", LATER),
                scannedState(OTHER_TENANT_ID, "machine-3", LATER)));
        OsUpdate kb1 = OsUpdate.builder().tenantId(TENANT_ID).platform(OsPlatform.WINDOWS).identifier("kb-1").build();

        // execution
        List<OsUpdateOnDevice> latestFirst = readPageByPageWithStates(kb1, new OsUpdateSort("lastScanAt", false));
        List<OsUpdateOnDevice> earliestFirst = readPageByPageWithStates(kb1, new OsUpdateSort("lastScanAt", true));

        // verifications
        assertThat(latestFirst).extracting(OsUpdateOnDevice::getMachineId)
                .containsExactly("machine-2", "machine-4", "machine-1", "machine-3");
        assertThat(earliestFirst).extracting(OsUpdateOnDevice::getMachineId)
                .containsExactly("machine-1", "machine-4", "machine-2", "machine-3");
    }

    @Test
    void countDevicesByOrganization_rowsOfOtherUpdatesPlatformsAndTenants_devicesOfTheUpdatePerOrganization() {
        // setup
        List<OsUpdateOnDevice> osUpdateOnDevices = new ArrayList<>(osUpdateOnDevicesOfTwoOrganizations());
        osUpdateOnDevices.add(osUpdateOnDevice(TENANT_ID, "machine-6", null, OsPlatform.WINDOWS, "kb-1",
                OsUpdateOnDeviceStatus.FAILED));
        osUpdateOnDeviceRepository.saveAll(osUpdateOnDevices);

        List<String> everyStatusName = Arrays.stream(OsUpdateOnDeviceStatus.values()).map(Enum::name).toList();

        // execution
        List<OsUpdateOrganizationDeviceCount> everyStatus = osUpdateOnDeviceRepository.countDevicesByOrganization(
                OsPlatform.WINDOWS, "kb-1", everyStatusName, TENANT_ID);
        List<OsUpdateOrganizationDeviceCount> notInstalledOrFailed =
                osUpdateOnDeviceRepository.countDevicesByOrganization(OsPlatform.WINDOWS, "kb-1",
                        List.of("NOT_INSTALLED", "FAILED"), TENANT_ID);

        // verifications
        assertThat(everyStatus).containsExactlyInAnyOrder(
                new OsUpdateOrganizationDeviceCount(ORGANIZATION_ID, 2L),
                new OsUpdateOrganizationDeviceCount(OTHER_ORGANIZATION_ID, 2L),
                new OsUpdateOrganizationDeviceCount(null, 1L));
        assertThat(notInstalledOrFailed).containsExactlyInAnyOrder(
                new OsUpdateOrganizationDeviceCount(ORGANIZATION_ID, 2L),
                new OsUpdateOrganizationDeviceCount(OTHER_ORGANIZATION_ID, 1L),
                new OsUpdateOrganizationDeviceCount(null, 1L));
    }

    @Test
    void osUpdateDevices_organizationScope_indexFromTheOrganizationToTheIdentifier() {
        // setup

        // execution
        List<Document> osUpdateOnDeviceIndexes = indexes("os_update_devices");

        // verifications
        assertThat(osUpdateOnDeviceIndexes)
                .filteredOn(index -> "tenant_organization_platform_identifier".equals(index.getString("name")))
                .singleElement()
                .satisfies(index -> assertThat(index.get("key", Document.class).toJson()).isEqualTo(
                        "{\"tenantId\": 1, \"organizationId\": 1, \"platform\": 1, \"identifier\": 1}"));
    }

    @Test
    void initIndexes_osUpdateDevices_ttlIndexOnTheInstallTimeWithTheRetentionOfTheHistory() {
        // setup
        MongoIndexConfig mongoIndexConfig = new MongoIndexConfig();
        ReflectionTestUtils.setField(mongoIndexConfig, "mongoTemplate", mongoTemplate);

        // execution
        mongoIndexConfig.initIndexes();
        mongoIndexConfig.initIndexes();

        // verifications
        assertThat(indexes("os_update_devices"))
                .filteredOn(index -> "os_update_devices_ttl".equals(index.getString("name")))
                .singleElement()
                .satisfies(ttlIndex -> {
                    assertThat(ttlIndex).containsEntry("key", new Document("installedAt", 1));
                    assertThat(ttlIndex).containsEntry("partialFilterExpression", new Document("status", "INSTALLED"));
                    assertThat(ttlIndex.get("expireAfterSeconds", Number.class).longValue())
                            .isEqualTo(RETENTION.toSeconds());
                });
    }

    @Test
    void initIndexes_historyCollection_ttlIndexOnTheInstallTimeWithTheRetentionOfTheHistory() {
        // setup
        MongoIndexConfig mongoIndexConfig = new MongoIndexConfig();
        ReflectionTestUtils.setField(mongoIndexConfig, "mongoTemplate", mongoTemplate);

        // execution
        mongoIndexConfig.initIndexes();
        mongoIndexConfig.initIndexes();

        // verifications
        assertThat(indexes("device_os_update_history"))
                .filteredOn(index -> "device_os_update_history_ttl".equals(index.getString("name")))
                .singleElement()
                .satisfies(ttlIndex -> {
                    assertThat(ttlIndex).containsEntry("key", new Document("installedAt", 1));
                    assertThat(ttlIndex.get("expireAfterSeconds", Number.class).longValue())
                            .isEqualTo(RETENTION.toSeconds());
                });
    }

    @Test
    void featureCollections_eachHasItsUniqueIndex() {
        // setup

        // execution
        List<Document> stateIndexes = indexes("device_os_states");
        List<Document> pendingIndexes = indexes("device_os_pending_updates");
        List<Document> osUpdateIndexes = indexes("os_updates");
        List<Document> historyIndexes = indexes("device_os_update_history");
        List<Document> osUpdateOnDeviceIndexes = indexes("os_update_devices");

        // verifications
        assertThat(uniqueIndexes(stateIndexes))
                .containsExactly(tuple("tenant_machine", "{\"tenantId\": 1, \"machineId\": 1}"));
        assertThat(uniqueIndexes(pendingIndexes))
                .containsExactly(tuple("tenant_machine_identifier",
                        "{\"tenantId\": 1, \"machineId\": 1, \"identifier\": 1}"));
        assertThat(uniqueIndexes(osUpdateIndexes))
                .containsExactly(tuple("tenant_platform_identifier",
                        "{\"tenantId\": 1, \"platform\": 1, \"identifier\": 1}"));
        assertThat(uniqueIndexes(historyIndexes))
                .containsExactly(tuple("tenant_machine_entry", "{\"tenantId\": 1, \"machineId\": 1, \"entryKey\": 1}"));
        assertThat(uniqueIndexes(osUpdateOnDeviceIndexes))
                .containsExactly(tuple("tenant_machine_identifier",
                        "{\"tenantId\": 1, \"machineId\": 1, \"identifier\": 1}"));
    }

    private List<Document> indexes(String collection) {
        return mongoTemplate.getCollection(collection).listIndexes().into(new ArrayList<>());
    }

    private static List<Tuple> uniqueIndexes(List<Document> indexes) {
        return indexes.stream()
                .filter(index -> Boolean.TRUE.equals(index.getBoolean("unique")))
                .map(index -> tuple(index.getString("name"), index.get("key", Document.class).toJson()))
                .toList();
    }

    // kb-1 and kb-2 are the asked updates of Windows; machine-1 and machine-3 are of the organization.
    private static List<OsUpdateOnDevice> osUpdateOnDevicesOfTwoOrganizations() {
        return List.of(
                osUpdateOnDevice(TENANT_ID, "machine-1", ORGANIZATION_ID, OsPlatform.WINDOWS, "kb-1",
                        OsUpdateOnDeviceStatus.NOT_INSTALLED),
                osUpdateOnDevice(TENANT_ID, "machine-2", OTHER_ORGANIZATION_ID, OsPlatform.WINDOWS, "kb-1",
                        OsUpdateOnDeviceStatus.NOT_INSTALLED),
                osUpdateOnDevice(TENANT_ID, "machine-3", ORGANIZATION_ID, OsPlatform.WINDOWS, "kb-1",
                        OsUpdateOnDeviceStatus.FAILED),
                osUpdateOnDevice(TENANT_ID, "machine-4", OTHER_ORGANIZATION_ID, OsPlatform.WINDOWS, "kb-1",
                        OsUpdateOnDeviceStatus.INSTALLED),
                osUpdateOnDevice(TENANT_ID, "machine-1", ORGANIZATION_ID, OsPlatform.WINDOWS, "kb-2",
                        OsUpdateOnDeviceStatus.RESTART_PENDING),
                osUpdateOnDevice(TENANT_ID, "machine-1", ORGANIZATION_ID, OsPlatform.WINDOWS, "kb-3",
                        OsUpdateOnDeviceStatus.NOT_INSTALLED),
                osUpdateOnDevice(TENANT_ID, "machine-5", ORGANIZATION_ID, OsPlatform.MACOS, "kb-1",
                        OsUpdateOnDeviceStatus.NOT_INSTALLED),
                osUpdateOnDevice(OTHER_TENANT_ID, "machine-1", ORGANIZATION_ID, OsPlatform.WINDOWS, "kb-1",
                        OsUpdateOnDeviceStatus.NOT_INSTALLED));
    }

    private static OsUpdateOnDevice osUpdateOnDevice(String tenantId, String machineId, String organizationId,
                                                 OsPlatform platform, String identifier,
                                                 OsUpdateOnDeviceStatus status) {
        return OsUpdateOnDevice.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .organizationId(organizationId)
                .platform(platform)
                .identifier(identifier)
                .status(status)
                .build();
    }

    private List<OsUpdateOnDevice> readPageByPage(OsUpdate osUpdate, OsUpdateSort sort) {
        List<OsUpdateOnDevice> rows = new ArrayList<>();
        String cursor = null;
        List<OsUpdateOnDevice> page;
        do {
            page = osUpdateOnDeviceRepository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, sort, cursor, 2);
            rows.addAll(page);
            cursor = page.isEmpty() ? null : osUpdateOnDeviceRepository.encodeCursor(page.getLast(), sort);
        } while (page.size() == 2);
        return rows;
    }

    private List<OsUpdateOnDevice> readPageByPageWithStates(OsUpdate osUpdate, OsUpdateSort sort) {
        List<OsUpdateOnDevice> rows = new ArrayList<>();
        String cursor = null;
        List<OsUpdateOnDevice> page;
        do {
            page = osUpdateOnDeviceRepository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, sort, cursor, 2);
            rows.addAll(page);
            if (!page.isEmpty()) {
                OsUpdateOnDevice last = page.getLast();
                DeviceOsState stateOfLast = deviceOsStateRepository
                        .findByTenantIdAndMachineIdIn(TENANT_ID, List.of(last.getMachineId())).getFirst();
                cursor = osUpdateOnDeviceRepository.encodeCursor(last, stateOfLast, sort);
            }
        } while (page.size() == 2);
        return rows;
    }

    private List<OsUpdateOnDevice> readDevicePageByPage(List<OsUpdateOnDeviceStatus> statuses, OsUpdateSort sort) {
        List<OsUpdateOnDevice> rows = new ArrayList<>();
        String cursor = null;
        List<OsUpdateOnDevice> page;
        do {
            page = osUpdateOnDeviceRepository.findPageOfDevice(TENANT_ID, MACHINE_ID, statuses, sort, cursor, 2);
            rows.addAll(page);
            cursor = page.isEmpty() ? null : osUpdateOnDeviceRepository.encodeCursor(page.getLast(), sort);
        } while (page.size() == 2);
        return rows;
    }

    private static OsUpdateOnDevice rated(String machineId, Double stabilityScore) {
        return OsUpdateOnDevice.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .identifier("kb-1")
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .installedAt(RECEIVED_AT)
                .stabilityScore(stabilityScore)
                .build();
    }

    private static OsUpdateOnDevice updateOfDevice(String tenantId, String identifier, OsUpdateOnDeviceStatus status,
                                                   Instant statusAt) {
        return OsUpdateOnDevice.builder()
                .tenantId(tenantId)
                .machineId(MACHINE_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .status(status)
                .statusAt(statusAt)
                .build();
    }

    private static DeviceOsState scannedState(String tenantId, String machineId, Instant lastScanAt) {
        return DeviceOsState.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .receivedAt(RECEIVED_AT)
                .lastScanAt(lastScanAt)
                .build();
    }

    private static OsUpdateOnDevice osUpdateOnDevice(String tenantId, String machineId, String identifier) {
        return OsUpdateOnDevice.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .status(OsUpdateOnDeviceStatus.NOT_INSTALLED)
                .pendingSince(RECEIVED_AT)
                .build();
    }

    private static OsUpdateManageability notManageable() {
        return OsUpdateManageability.builder()
                .state(OsUpdateManageabilityState.NOT_MANAGEABLE)
                .reasons(List.of("WSUS", "GROUP_POLICY"))
                .build();
    }

    private static DeviceOsState state(String tenantId, Instant receivedAt, String osBuild) {
        return DeviceOsState.builder()
                .tenantId(tenantId)
                .machineId(MACHINE_ID)
                .platform(OsPlatform.WINDOWS)
                .osBuild(osBuild)
                .receivedAt(receivedAt)
                .build();
    }

    private static DeviceOsPendingUpdate pendingUpdate(String machineId, String identifier, Instant discoveredAt) {
        return DeviceOsPendingUpdate.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .platform(OsPlatform.MACOS)
                .identifier(identifier)
                .discoveredAt(discoveredAt)
                .build();
    }

    private static OsUpdate osUpdate(String tenantId, OsPlatform platform, String identifier, String displayName) {
        return OsUpdate.builder()
                .tenantId(tenantId)
                .platform(platform)
                .identifier(identifier)
                .displayName(displayName)
                .firstSeenAt(RECEIVED_AT)
                .build();
    }

    private static DeviceOsUpdateHistoryEntry historyEntry(String tenantId, String machineId, String identifier,
                                                           Instant installedAt) {
        return DeviceOsUpdateHistoryEntry.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .entryKey(identifier + "|" + installedAt.toEpochMilli() + "|INSTALL")
                .identifier(identifier)
                .installedAt(installedAt)
                .operation(OsUpdateOperation.INSTALL)
                .build();
    }
}
