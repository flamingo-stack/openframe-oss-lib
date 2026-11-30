package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class OsUpdateReadRepositoriesIT extends BaseMongoIntegrationTest {

    private static final List<String> EVERY_DEVICE = null;

    private static final String TENANT_ID = "tenant-1";
    private static final String OTHER_TENANT_ID = "tenant-2";
    private static final String CUMULATIVE = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String DRIVER = "0d1e2f3a-5555-4666-8777-112233445566:1";
    private static final String SEQUOIA = "macOS Sequoia 15.4-24E248";
    private static final List<String> NO_MACHINES = List.of();
    private static final OsUpdateSort NEWEST_SEEN_FIRST = new OsUpdateSort("firstSeenAt", false);
    private static final OsUpdateSort NEWEST_PUBLISHED_FIRST = new OsUpdateSort("publishedAt", false);
    private static final OsUpdateSort OLDEST_PUBLISHED_FIRST = new OsUpdateSort("publishedAt", true);
    // WARNING: history rows older than the retention are deleted by the TTL monitor of the container, so every
    // install time of this class is counted from now
    private static final Duration RETENTION = DeviceOsUpdateHistoryEntry.RETENTION;
    private static final Instant NEWEST = Instant.now().truncatedTo(ChronoUnit.MILLIS).minus(RETENTION.dividedBy(10));
    private static final Instant MIDDLE = NEWEST.minus(1, ChronoUnit.HOURS);
    private static final Instant OLDEST = NEWEST.minus(2, ChronoUnit.HOURS);

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private DeviceOsStateRepository deviceOsStateRepository;
    @Autowired private DeviceOsPendingUpdateRepository deviceOsPendingUpdateRepository;
    @Autowired private OsUpdateRepository osUpdateRepository;
    @Autowired private DeviceOsUpdateHistoryRepository deviceOsUpdateHistoryRepository;

    @BeforeEach
    void setUp() {
        MongoPersistentEntityIndexResolver indexResolver =
                new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext());
        Stream.of(DeviceOsState.class, DeviceOsPendingUpdate.class, OsUpdate.class, DeviceOsUpdateHistoryEntry.class)
                .forEach(document -> indexResolver.resolveIndexFor(document)
                        .forEach(mongoTemplate.indexOps(document)::createIndex));
        deviceOsStateRepository.deleteAll();
        deviceOsPendingUpdateRepository.deleteAll();
        osUpdateRepository.deleteAll();
        deviceOsUpdateHistoryRepository.deleteAll();
    }

    @Test
    void findPage_noFilter_updatesOfThatTenantLatestSeenFirst() {
        // setup
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, OLDEST));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, DRIVER, NEWEST));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.MACOS, SEQUOIA, MIDDLE));
        osUpdateRepository.save(osUpdate(OTHER_TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, NEWEST));

        // execution
        List<OsUpdate> page = osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, null, 10);

        // verifications
        assertThat(page)
                .extracting(OsUpdate::getTenantId, OsUpdate::getIdentifier)
                .containsExactly(tuple(TENANT_ID, DRIVER), tuple(TENANT_ID, SEQUOIA), tuple(TENANT_ID, CUMULATIVE));
    }

    @Test
    void findPage_pageByPageWithUpdatesSeenTogether_everyUpdateOnceInOneOrder() {
        // setup
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, "update-1", NEWEST));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, "update-2", NEWEST));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, "update-3", NEWEST));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, "update-4", OLDEST));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, "update-5", OLDEST));
        List<OsUpdate> allAtOnce = osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, null, 10);

        // execution
        List<OsUpdate> firstPage = osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, null, 2);
        String afterFirstPage = osUpdateRepository.encodeCursor(firstPage.getLast(), NEWEST_SEEN_FIRST);
        List<OsUpdate> secondPage = osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, afterFirstPage, 2);
        String afterSecondPage = osUpdateRepository.encodeCursor(secondPage.getLast(), NEWEST_SEEN_FIRST);
        List<OsUpdate> thirdPage = osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, afterSecondPage, 2);

        // verifications
        List<OsUpdate> pageByPage = Stream.of(firstPage, secondPage, thirdPage).flatMap(List::stream).toList();
        assertThat(pageByPage)
                .extracting(OsUpdate::getIdentifier)
                .hasSize(5)
                .containsExactlyElementsOf(allAtOnce.stream().map(OsUpdate::getIdentifier).toList());
        assertThat(thirdPage).hasSize(1);
    }

    @Test
    void findPage_platformAndClassifications_onlyTheUpdatesOfBoth() {
        // setup
        osUpdateRepository.save(classified(CUMULATIVE, OsPlatform.WINDOWS, OsUpdateClassification.SECURITY));
        osUpdateRepository.save(classified(DRIVER, OsPlatform.WINDOWS, OsUpdateClassification.DRIVER));
        osUpdateRepository.save(classified("preview", OsPlatform.WINDOWS, OsUpdateClassification.PREVIEW));
        osUpdateRepository.save(classified("unclassified", OsPlatform.WINDOWS, null));
        osUpdateRepository.save(classified(SEQUOIA, OsPlatform.MACOS, OsUpdateClassification.OTHER));
        OsUpdateFilter securityAndDriversOfWindows = OsUpdateFilter.builder()
                .platform(OsPlatform.WINDOWS)
                .classifications(List.of(OsUpdateClassification.SECURITY, OsUpdateClassification.DRIVER))
                .build();
        OsUpdateFilter macos = OsUpdateFilter.builder().platform(OsPlatform.MACOS).build();

        // execution
        List<OsUpdate> windowsPage = osUpdateRepository.findPage(TENANT_ID, securityAndDriversOfWindows, NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> macosPage = osUpdateRepository.findPage(TENANT_ID, macos, NEWEST_SEEN_FIRST, null, 10);

        // verifications
        assertThat(windowsPage).extracting(OsUpdate::getIdentifier).containsExactlyInAnyOrder(CUMULATIVE, DRIVER);
        assertThat(macosPage).extracting(OsUpdate::getIdentifier).containsExactly(SEQUOIA);
    }

    @Test
    void findPage_search_matchesNameKbIdAndCveIdIgnoringCaseAndNeverAsAPattern() {
        // setup
        OsUpdate cumulative = osUpdate(TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, NEWEST);
        cumulative.setDisplayName("2026-11 Cumulative Update for Windows 11 (KB5051987)");
        cumulative.setKbArticleIds(List.of("5051987"));
        cumulative.setCveIds(List.of("CVE-2026-21309"));
        OsUpdate driver = osUpdate(TENANT_ID, OsPlatform.WINDOWS, DRIVER, MIDDLE);
        driver.setDisplayName("Intel - Display - 31.0.101.5186");
        driver.setKbArticleIds(List.of());
        driver.setCveIds(List.of());
        osUpdateRepository.saveAll(List.of(cumulative, driver));

        // execution
        List<OsUpdate> byName = osUpdateRepository.findPage(TENANT_ID, search("cumulative update"), NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> byKbId = osUpdateRepository.findPage(TENANT_ID, search("50519"), NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> byCveId = osUpdateRepository.findPage(TENANT_ID, search("cve-2026-21309"), NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> byPattern = osUpdateRepository.findPage(TENANT_ID, search(".*"), NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> byTextWithPatternCharacters = osUpdateRepository.findPage(TENANT_ID, search("(KB5051987)"), NEWEST_SEEN_FIRST, null, 10);

        // verifications
        assertThat(byName).extracting(OsUpdate::getIdentifier).containsExactly(CUMULATIVE);
        assertThat(byKbId).extracting(OsUpdate::getIdentifier).containsExactly(CUMULATIVE);
        assertThat(byCveId).extracting(OsUpdate::getIdentifier).containsExactly(CUMULATIVE);
        assertThat(byPattern).isEmpty();
        assertThat(byTextWithPatternCharacters).extracting(OsUpdate::getIdentifier).containsExactly(CUMULATIVE);
    }

    @Test
    void findByTenantIdAndId_updateOfAnotherTenant_empty() {
        // setup
        OsUpdate ofOtherTenant = osUpdateRepository.save(osUpdate(OTHER_TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, NEWEST));
        OsUpdate ofTenant = osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, NEWEST));
        List<String> bothIds = List.of(ofTenant.getId(), ofOtherTenant.getId());

        // execution
        boolean otherTenantsFound = osUpdateRepository.findByTenantIdAndId(TENANT_ID, ofOtherTenant.getId()).isPresent();
        boolean ownFound = osUpdateRepository.findByTenantIdAndId(TENANT_ID, ofTenant.getId()).isPresent();
        List<OsUpdate> foundByIds = osUpdateRepository.findByTenantIdAndIdIn(TENANT_ID, bothIds);

        // verifications
        assertThat(otherTenantsFound).isFalse();
        assertThat(ownFound).isTrue();
        assertThat(foundByIds).extracting(OsUpdate::getId).containsExactly(ofTenant.getId());
    }

    @Test
    void findByTenantIdAndManageabilityState_notManageable_onlyTheTenantsDevicesInThatState() {
        // setup
        deviceOsStateRepository.save(state(TENANT_ID, "machine-1", OsUpdateManageabilityState.NOT_MANAGEABLE));
        deviceOsStateRepository.save(state(TENANT_ID, "machine-2", OsUpdateManageabilityState.MANAGEABLE));
        deviceOsStateRepository.save(state(TENANT_ID, "machine-3", null));
        deviceOsStateRepository.save(state(OTHER_TENANT_ID, "machine-4", OsUpdateManageabilityState.NOT_MANAGEABLE));

        // execution
        List<DeviceOsState> states = deviceOsStateRepository.findByTenantIdAndManageabilityState(
                TENANT_ID, OsUpdateManageabilityState.NOT_MANAGEABLE);

        // verifications
        assertThat(states).extracting(DeviceOsState::getMachineId).containsExactly("machine-1");
    }

    @Test
    void countDevicesByIdentifier_pendingOnSeveralDevices_perIdentifierWithoutExcludedDevicesOtherPlatformsAndTenants() {
        // setup
        deviceOsPendingUpdateRepository.saveAll(List.of(
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-2", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-3", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, DRIVER, NEWEST),
                pendingUpdate(TENANT_ID, "machine-5", OsPlatform.MACOS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, "not-asked-for", NEWEST),
                pendingUpdate(OTHER_TENANT_ID, "machine-6", OsPlatform.WINDOWS, CUMULATIVE, NEWEST)));
        List<String> identifiers = List.of(CUMULATIVE, DRIVER, "pending-nowhere");
        List<String> excludedMachineIds = List.of("machine-3");

        // execution
        List<OsUpdateDeviceCount> deviceCounts = deviceOsPendingUpdateRepository.countDevicesByIdentifier(
                OsPlatform.WINDOWS, identifiers, excludedMachineIds, TENANT_ID);
        List<OsUpdateDeviceCount> deviceCountsOfAll = deviceOsPendingUpdateRepository.countDevicesByIdentifier(
                OsPlatform.WINDOWS, identifiers, NO_MACHINES, TENANT_ID);

        // verifications
        assertThat(deviceCounts)
                .containsExactlyInAnyOrder(new OsUpdateDeviceCount(CUMULATIVE, 2), new OsUpdateDeviceCount(DRIVER, 1));
        assertThat(deviceCountsOfAll)
                .containsExactlyInAnyOrder(new OsUpdateDeviceCount(CUMULATIVE, 3), new OsUpdateDeviceCount(DRIVER, 1));
    }

    @Test
    void findDevicePage_pageByPageWithDevicesDiscoveredTogether_everyDeviceOnceNewestDiscoveredFirst() {
        // setup
        deviceOsPendingUpdateRepository.saveAll(List.of(
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, CUMULATIVE, OLDEST),
                pendingUpdate(TENANT_ID, "machine-2", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-3", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-4", OsPlatform.WINDOWS, CUMULATIVE, MIDDLE),
                pendingUpdate(TENANT_ID, "machine-5", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-2", OsPlatform.WINDOWS, DRIVER, NEWEST),
                pendingUpdate(TENANT_ID, "machine-7", OsPlatform.MACOS, CUMULATIVE, NEWEST),
                pendingUpdate(OTHER_TENANT_ID, "machine-8", OsPlatform.WINDOWS, CUMULATIVE, NEWEST)));
        List<String> excludedMachineIds = List.of("machine-5");

        // execution
        List<DeviceOsPendingUpdate> firstPage = deviceOsPendingUpdateRepository.findDevicePage(
                TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, excludedMachineIds, EVERY_DEVICE, null, 2);
        String afterFirstPage = deviceOsPendingUpdateRepository.encodeDeviceCursor(firstPage.getLast());
        List<DeviceOsPendingUpdate> secondPage = deviceOsPendingUpdateRepository.findDevicePage(
                TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, excludedMachineIds, EVERY_DEVICE, afterFirstPage, 2);
        String afterSecondPage = deviceOsPendingUpdateRepository.encodeDeviceCursor(secondPage.getLast());
        List<DeviceOsPendingUpdate> thirdPage = deviceOsPendingUpdateRepository.findDevicePage(
                TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, excludedMachineIds, EVERY_DEVICE, afterSecondPage, 2);

        // verifications
        assertThat(firstPage).extracting(DeviceOsPendingUpdate::getMachineId).containsExactly("machine-3", "machine-2");
        assertThat(secondPage).extracting(DeviceOsPendingUpdate::getMachineId).containsExactly("machine-4", "machine-1");
        assertThat(thirdPage).isEmpty();
    }

    @Test
    void countInstalledDevicesByIdentifier_installsOfSeveralOutcomes_eachDeviceOnceAmongSuccessfulInstalls() {
        // setup
        deviceOsUpdateHistoryRepository.saveAll(List.of(
                historyEntry(TENANT_ID, "machine-1", CUMULATIVE, OLDEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-1", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-2", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS),
                historyEntry(TENANT_ID, "machine-3", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(TENANT_ID, "machine-4", CUMULATIVE, NEWEST, OsUpdateOperation.UNINSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-5", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, null),
                historyEntry(TENANT_ID, "machine-1", DRIVER, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-1", "not-asked-for", NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(OTHER_TENANT_ID, "machine-6", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED)));
        List<String> identifiers = List.of(CUMULATIVE, DRIVER, "installed-nowhere");

        // execution
        List<OsUpdateDeviceCount> deviceCounts =
                deviceOsUpdateHistoryRepository.countInstalledDevicesByIdentifier(identifiers, TENANT_ID);

        // verifications
        assertThat(deviceCounts)
                .containsExactlyInAnyOrder(new OsUpdateDeviceCount(CUMULATIVE, 2), new OsUpdateDeviceCount(DRIVER, 1));
    }

    @Test
    void findInstalledDevicePage_pageByPage_oneRowPerDeviceWithItsLatestSuccessfulInstallNewestFirst() {
        // setup
        deviceOsUpdateHistoryRepository.saveAll(List.of(
                historyEntry(TENANT_ID, "machine-1", CUMULATIVE, OLDEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-1", CUMULATIVE, MIDDLE, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-1", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(TENANT_ID, "machine-2", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-3", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS),
                historyEntry(TENANT_ID, "machine-4", CUMULATIVE, OLDEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-5", CUMULATIVE, NEWEST, OsUpdateOperation.UNINSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-6", DRIVER, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(OTHER_TENANT_ID, "machine-7", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED)));

        // execution
        List<InstalledOsUpdateDevice> firstPage =
                deviceOsUpdateHistoryRepository.findInstalledDevicePage(TENANT_ID, CUMULATIVE, EVERY_DEVICE, null, 2);
        String afterFirstPage = deviceOsUpdateHistoryRepository.encodeInstalledDeviceCursor(firstPage.getLast());
        List<InstalledOsUpdateDevice> secondPage =
                deviceOsUpdateHistoryRepository.findInstalledDevicePage(TENANT_ID, CUMULATIVE, EVERY_DEVICE, afterFirstPage, 2);
        String afterSecondPage = deviceOsUpdateHistoryRepository.encodeInstalledDeviceCursor(secondPage.getLast());
        List<InstalledOsUpdateDevice> thirdPage =
                deviceOsUpdateHistoryRepository.findInstalledDevicePage(TENANT_ID, CUMULATIVE, EVERY_DEVICE, afterSecondPage, 2);

        // verifications
        assertThat(firstPage).containsExactly(
                new InstalledOsUpdateDevice("machine-3", NEWEST), new InstalledOsUpdateDevice("machine-2", NEWEST));
        assertThat(secondPage).containsExactly(
                new InstalledOsUpdateDevice("machine-1", MIDDLE), new InstalledOsUpdateDevice("machine-4", OLDEST));
        assertThat(thirdPage).isEmpty();
    }

    @Test
    void machineScopedReads_onlyTheRowsOfTheGivenMachines() {
        // setup
        deviceOsPendingUpdateRepository.saveAll(List.of(
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-2", OsPlatform.WINDOWS, CUMULATIVE, MIDDLE),
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, DRIVER, NEWEST),
                pendingUpdate(TENANT_ID, "machine-3", OsPlatform.MACOS, SEQUOIA, NEWEST),
                pendingUpdate(OTHER_TENANT_ID, "machine-1", OsPlatform.WINDOWS, "of-another-tenant", NEWEST)));
        deviceOsUpdateHistoryRepository.saveAll(List.of(
                historyEntry(TENANT_ID, "machine-1", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-2", CUMULATIVE, MIDDLE, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-1", "installed-only", NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "machine-1", "failed-only", NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED)));
        List<String> machine1 = List.of("machine-1");
        List<String> identifiers = List.of(CUMULATIVE, DRIVER);

        // execution
        List<OsUpdateDeviceCount> pendingCounts = deviceOsPendingUpdateRepository.countDevicesByIdentifierOnMachines(
                OsPlatform.WINDOWS, identifiers, machine1, TENANT_ID);
        List<OsUpdateIdentifiersOfPlatform> pendingIdentifiers =
                deviceOsPendingUpdateRepository.findIdentifiersByPlatformOnMachines(List.of("machine-1", "machine-3"), TENANT_ID);
        List<OsUpdateDeviceCount> installedCounts = deviceOsUpdateHistoryRepository
                .countInstalledDevicesByIdentifierOnMachines(identifiers, machine1, TENANT_ID);
        List<String> installedIdentifiers =
                deviceOsUpdateHistoryRepository.findInstalledIdentifiersOnMachines(machine1, TENANT_ID);
        List<DeviceOsPendingUpdate> pendingPage = deviceOsPendingUpdateRepository.findDevicePage(
                TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, NO_MACHINES, List.of("machine-2"), null, 10);
        List<InstalledOsUpdateDevice> installedPage = deviceOsUpdateHistoryRepository.findInstalledDevicePage(
                TENANT_ID, CUMULATIVE, List.of("machine-2"), null, 10);
        List<DeviceOsPendingUpdate> pendingOnNoMachine = deviceOsPendingUpdateRepository.findDevicePage(
                TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, NO_MACHINES, NO_MACHINES, null, 10);

        // verifications
        assertThat(pendingCounts).containsExactlyInAnyOrder(
                new OsUpdateDeviceCount(CUMULATIVE, 1), new OsUpdateDeviceCount(DRIVER, 1));
        assertThat(pendingIdentifiers)
                .extracting(OsUpdateIdentifiersOfPlatform::getPlatform,
                        identifiersOfPlatform -> identifiersOfPlatform.getIdentifiers().stream().sorted().toList())
                .containsExactlyInAnyOrder(
                        tuple(OsPlatform.WINDOWS, List.of(DRIVER, CUMULATIVE).stream().sorted().toList()),
                        tuple(OsPlatform.MACOS, List.of(SEQUOIA)));
        assertThat(installedCounts).containsExactly(new OsUpdateDeviceCount(CUMULATIVE, 1));
        assertThat(installedIdentifiers).containsExactlyInAnyOrder(CUMULATIVE, "installed-only");
        assertThat(pendingPage).extracting(DeviceOsPendingUpdate::getMachineId).containsExactly("machine-2");
        assertThat(installedPage).extracting(InstalledOsUpdateDevice::getMachineId).containsExactly("machine-2");
        assertThat(pendingOnNoMachine).isEmpty();
    }

    @Test
    void findPage_osUpdateIds_onlyThoseUpdates_emptyIdsNoUpdate() {
        // setup
        OsUpdate cumulative = osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, CUMULATIVE, NEWEST));
        osUpdateRepository.save(osUpdate(TENANT_ID, OsPlatform.WINDOWS, DRIVER, MIDDLE));
        OsUpdateFilter ofCumulative = OsUpdateFilter.builder().osUpdateIds(List.of(cumulative.getId())).build();
        OsUpdateFilter ofNone = OsUpdateFilter.builder().osUpdateIds(List.of()).build();

        // execution
        List<OsUpdate> cumulativePage = osUpdateRepository.findPage(TENANT_ID, ofCumulative, NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> nonePage = osUpdateRepository.findPage(TENANT_ID, ofNone, NEWEST_SEEN_FIRST, null, 10);

        // verifications
        assertThat(cumulativePage).extracting(OsUpdate::getIdentifier).containsExactly(CUMULATIVE);
        assertThat(nonePage).isEmpty();
    }

    @Test
    void findPage_severities_anyOfThemAndTheUpdatesWithoutOneWhenAsked() {
        // setup
        osUpdateRepository.save(rated("critical", OsUpdateClassification.SECURITY, OsUpdateSeverity.CRITICAL));
        osUpdateRepository.save(rated("important", OsUpdateClassification.SECURITY, OsUpdateSeverity.IMPORTANT));
        osUpdateRepository.save(rated("low", OsUpdateClassification.QUALITY, OsUpdateSeverity.LOW));
        osUpdateRepository.save(rated("not-rated", OsUpdateClassification.DRIVER, null));
        OsUpdateFilter criticalAndImportant = OsUpdateFilter.builder()
                .severities(List.of(OsUpdateSeverity.CRITICAL, OsUpdateSeverity.IMPORTANT))
                .build();
        OsUpdateFilter notRated = OsUpdateFilter.builder().withoutSeverity(true).build();
        OsUpdateFilter criticalAndNotRated = OsUpdateFilter.builder()
                .severities(List.of(OsUpdateSeverity.CRITICAL))
                .withoutSeverity(true)
                .build();

        // execution
        List<OsUpdate> criticalAndImportantPage =
                osUpdateRepository.findPage(TENANT_ID, criticalAndImportant, NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> notRatedPage = osUpdateRepository.findPage(TENANT_ID, notRated, NEWEST_SEEN_FIRST, null, 10);
        List<OsUpdate> criticalAndNotRatedPage =
                osUpdateRepository.findPage(TENANT_ID, criticalAndNotRated, NEWEST_SEEN_FIRST, null, 10);

        // verifications
        assertThat(criticalAndImportantPage)
                .extracting(OsUpdate::getIdentifier)
                .containsExactlyInAnyOrder("critical", "important");
        assertThat(notRatedPage).extracting(OsUpdate::getIdentifier).containsExactly("not-rated");
        assertThat(criticalAndNotRatedPage)
                .extracting(OsUpdate::getIdentifier)
                .containsExactlyInAnyOrder("critical", "not-rated");
    }

    @Test
    void optionCounts_filterWithBothFields_eachFieldCountsTheUpdatesOfTheOtherOne() {
        // setup
        OsUpdate security1 = rated("security-critical-1", OsUpdateClassification.SECURITY, OsUpdateSeverity.CRITICAL);
        security1.setDisplayName("2026-11 Cumulative Update (KB5051987)");
        OsUpdate security2 = rated("security-critical-2", OsUpdateClassification.SECURITY, OsUpdateSeverity.CRITICAL);
        security2.setDisplayName("2026-10 Cumulative Update (KB5050001)");
        OsUpdate securityImportant =
                rated("security-important", OsUpdateClassification.SECURITY, OsUpdateSeverity.IMPORTANT);
        securityImportant.setDisplayName("2026-11 Security Update (KB5051999)");
        OsUpdate quality = rated("quality-critical", OsUpdateClassification.QUALITY, OsUpdateSeverity.CRITICAL);
        quality.setDisplayName("2026-11 Cumulative Update Preview (KB5052000)");
        OsUpdate driver = rated("driver-not-rated", OsUpdateClassification.DRIVER, null);
        driver.setDisplayName("Intel - Display - 31.0.101.5186");
        OsUpdate unclassified = rated("unclassified-not-rated", null, null);
        unclassified.setDisplayName("Update of an unknown kind");
        OsUpdate ofAnotherTenant = rated("another-tenant", OsUpdateClassification.SECURITY, OsUpdateSeverity.CRITICAL);
        ofAnotherTenant.setTenantId(OTHER_TENANT_ID);
        osUpdateRepository.saveAll(List.of(
                security1, security2, securityImportant, quality, driver, unclassified, ofAnotherTenant));
        OsUpdateFilter criticalSecurity = OsUpdateFilter.builder()
                .classifications(List.of(OsUpdateClassification.SECURITY))
                .severities(List.of(OsUpdateSeverity.CRITICAL))
                .build();
        OsUpdateFilter searched = OsUpdateFilter.builder().search("2026-11").build();

        // execution
        List<OsUpdateOptionCount> classificationCounts =
                osUpdateRepository.countByClassification(TENANT_ID, criticalSecurity);
        List<OsUpdateOptionCount> severityCounts = osUpdateRepository.countBySeverity(TENANT_ID, criticalSecurity);
        long filteredCount = osUpdateRepository.count(TENANT_ID, criticalSecurity);
        List<OsUpdateOptionCount> searchedClassificationCounts =
                osUpdateRepository.countByClassification(TENANT_ID, searched);
        List<OsUpdateOptionCount> unfilteredSeverityCounts =
                osUpdateRepository.countBySeverity(TENANT_ID, OsUpdateFilter.NONE);

        // verifications
        assertThat(classificationCounts).containsExactlyInAnyOrder(
                new OsUpdateOptionCount("SECURITY", 2), new OsUpdateOptionCount("QUALITY", 1));
        assertThat(severityCounts).containsExactlyInAnyOrder(
                new OsUpdateOptionCount("CRITICAL", 2), new OsUpdateOptionCount("IMPORTANT", 1));
        assertThat(filteredCount).isEqualTo(2);
        assertThat(searchedClassificationCounts).containsExactlyInAnyOrder(
                new OsUpdateOptionCount("SECURITY", 2), new OsUpdateOptionCount("QUALITY", 1));
        assertThat(unfilteredSeverityCounts).containsExactlyInAnyOrder(
                new OsUpdateOptionCount("CRITICAL", 3), new OsUpdateOptionCount("IMPORTANT", 1),
                new OsUpdateOptionCount(null, 2));
    }

    @Test
    void findPage_byPublished_bothDirectionsWithTheUpdatesNotPublishedLast() {
        // setup
        osUpdateRepository.save(published("published-oldest", OLDEST));
        osUpdateRepository.save(published("published-newest", NEWEST));
        osUpdateRepository.save(published("published-middle", MIDDLE));
        OsUpdate notPublished1 = osUpdateRepository.save(published("not-published-1", null));
        OsUpdate notPublished2 = osUpdateRepository.save(published("not-published-2", null));
        boolean firstHasTheLowerId = notPublished1.getId().compareTo(notPublished2.getId()) < 0;
        String lowerId = firstHasTheLowerId ? "not-published-1" : "not-published-2";
        String higherId = firstHasTheLowerId ? "not-published-2" : "not-published-1";

        // execution
        List<OsUpdate> newestFirst =
                osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_PUBLISHED_FIRST, null, 10);
        List<OsUpdate> oldestFirst =
                osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, OLDEST_PUBLISHED_FIRST, null, 10);

        // verifications
        assertThat(newestFirst).extracting(OsUpdate::getIdentifier).containsExactly(
                "published-newest", "published-middle", "published-oldest", higherId, lowerId);
        assertThat(oldestFirst).extracting(OsUpdate::getIdentifier).containsExactly(
                "published-oldest", "published-middle", "published-newest", lowerId, higherId);
    }

    @Test
    void findPage_byPublishedPageByPage_everyUpdateOnceInOneOrderAcrossTheUpdatesNotPublished() {
        // setup
        osUpdateRepository.save(published("published-1", NEWEST));
        osUpdateRepository.save(published("published-2", NEWEST));
        osUpdateRepository.save(published("published-3", OLDEST));
        osUpdateRepository.save(published("not-published-1", null));
        osUpdateRepository.save(published("not-published-2", null));
        osUpdateRepository.save(published("not-published-3", null));
        osUpdateRepository.save(published("not-published-4", null));

        for (OsUpdateSort sort : List.of(NEWEST_PUBLISHED_FIRST, OLDEST_PUBLISHED_FIRST)) {
            List<OsUpdate> allAtOnce = osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, sort, null, 10);

            // execution
            List<OsUpdate> pageByPage = new ArrayList<>();
            List<Integer> pageSizes = new ArrayList<>();
            String cursor = null;
            for (int pageNumber = 0; pageNumber < 5; pageNumber++) {
                List<OsUpdate> page = osUpdateRepository.findPage(TENANT_ID, OsUpdateFilter.NONE, sort, cursor, 2);
                pageSizes.add(page.size());
                if (page.isEmpty()) {
                    break;
                }
                pageByPage.addAll(page);
                cursor = osUpdateRepository.encodeCursor(page.getLast(), sort);
            }

            // verifications
            assertThat(pageSizes).containsExactly(2, 2, 2, 1, 0);
            assertThat(pageByPage)
                    .extracting(OsUpdate::getIdentifier)
                    .hasSize(7)
                    .containsExactlyElementsOf(allAtOnce.stream().map(OsUpdate::getIdentifier).toList());
            assertThat(allAtOnce.subList(3, 7)).allSatisfy(osUpdate -> assertThat(osUpdate.getPublishedAt()).isNull());
        }
    }

    @Test
    void findFailedInstalls_installsOfSeveralOutcomes_onlyTheDevicesWhoseLatestInstallFailedOrWasAborted() {
        // setup
        deviceOsUpdateHistoryRepository.saveAll(List.of(
                historyEntry(TENANT_ID, "failed-last", CUMULATIVE, OLDEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "failed-last", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(TENANT_ID, "aborted-only", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.ABORTED),
                historyEntry(TENANT_ID, "succeeded-after-failure", CUMULATIVE, OLDEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(TENANT_ID, "succeeded-after-failure", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "unknown-after-failure", CUMULATIVE, OLDEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(TENANT_ID, "unknown-after-failure", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, null),
                historyEntry(TENANT_ID, "failed-uninstall", CUMULATIVE, NEWEST, OsUpdateOperation.UNINSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(TENANT_ID, "succeeded-only", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "failed-last", DRIVER, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry(TENANT_ID, "aborted-only", DRIVER, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(TENANT_ID, "failed-last", "not-asked-for", NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry(OTHER_TENANT_ID, "another-tenant", CUMULATIVE, NEWEST, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED)));
        List<String> identifiers = List.of(CUMULATIVE, DRIVER, "installed-nowhere");

        // execution
        List<FailedOsUpdateInstall> failedInstalls =
                deviceOsUpdateHistoryRepository.findFailedInstalls(identifiers, TENANT_ID);
        List<FailedOsUpdateInstall> failedInstallsOnMachines = deviceOsUpdateHistoryRepository
                .findFailedInstallsOnMachines(identifiers, List.of("aborted-only", "succeeded-only"), TENANT_ID);
        List<FailedOsUpdateInstall> failedInstallsOnNoMachine =
                deviceOsUpdateHistoryRepository.findFailedInstallsOnMachines(identifiers, NO_MACHINES, TENANT_ID);

        // verifications
        assertThat(failedInstalls).containsExactlyInAnyOrder(
                new FailedOsUpdateInstall(CUMULATIVE, "failed-last"),
                new FailedOsUpdateInstall(CUMULATIVE, "aborted-only"),
                new FailedOsUpdateInstall(DRIVER, "aborted-only"));
        assertThat(failedInstallsOnMachines).containsExactlyInAnyOrder(
                new FailedOsUpdateInstall(CUMULATIVE, "aborted-only"),
                new FailedOsUpdateInstall(DRIVER, "aborted-only"));
        assertThat(failedInstallsOnNoMachine).isEmpty();
    }

    @Test
    void findByTenantIdAndPlatformAndIdentifierInAndMachineIdIn_pendingRows_onlyTheAskedUpdatesOnTheAskedMachines() {
        // setup
        deviceOsPendingUpdateRepository.saveAll(List.of(
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-2", OsPlatform.WINDOWS, CUMULATIVE, NEWEST),
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, DRIVER, NEWEST),
                pendingUpdate(TENANT_ID, "machine-1", OsPlatform.WINDOWS, "not-asked-for", NEWEST),
                pendingUpdate(TENANT_ID, "machine-3", OsPlatform.MACOS, CUMULATIVE, NEWEST),
                pendingUpdate(OTHER_TENANT_ID, "machine-1", OsPlatform.WINDOWS, CUMULATIVE, NEWEST)));

        // execution
        List<DeviceOsPendingUpdate> pendingUpdates =
                deviceOsPendingUpdateRepository.findByTenantIdAndPlatformAndIdentifierInAndMachineIdIn(
                        TENANT_ID, OsPlatform.WINDOWS, List.of(CUMULATIVE, DRIVER), List.of("machine-1", "machine-3"));

        // verifications
        assertThat(pendingUpdates)
                .extracting(DeviceOsPendingUpdate::getTenantId, DeviceOsPendingUpdate::getMachineId,
                        DeviceOsPendingUpdate::getIdentifier)
                .containsExactlyInAnyOrder(tuple(null, "machine-1", CUMULATIVE), tuple(null, "machine-1", DRIVER));
    }

    @Test
    void featureCollections_eachHasTheIndexOfItsTenantWideRead() {
        // setup

        // execution
        List<Document> osUpdateIndexes = indexes("os_updates");
        List<Document> pendingIndexes = indexes("device_os_pending_updates");
        List<Document> historyIndexes = indexes("device_os_update_history");

        // verifications
        assertThat(osUpdateIndexes)
                .extracting(index -> index.getString("name"), index -> index.get("key", Document.class).toJson())
                .contains(
                        tuple("tenant_first_seen", "{\"tenantId\": 1, \"firstSeenAt\": -1, \"_id\": -1}"),
                        tuple("tenant_published", "{\"tenantId\": 1, \"publishedAt\": -1, \"_id\": -1}"));
        assertThat(pendingIndexes)
                .extracting(index -> index.getString("name"), index -> index.get("key", Document.class).toJson())
                .contains(tuple("tenant_identifier_discovered",
                        "{\"tenantId\": 1, \"identifier\": 1, \"discoveredAt\": -1, \"machineId\": -1}"));
        assertThat(historyIndexes)
                .extracting(index -> index.getString("name"), index -> index.get("key", Document.class).toJson())
                .contains(tuple("tenant_identifier_installed",
                        "{\"tenantId\": 1, \"identifier\": 1, \"installedAt\": -1}"));
    }

    private List<Document> indexes(String collection) {
        return mongoTemplate.getCollection(collection).listIndexes().into(new ArrayList<>());
    }

    private static OsUpdateFilter search(String search) {
        return OsUpdateFilter.builder().search(search).build();
    }

    private static OsUpdate osUpdate(String tenantId, OsPlatform platform, String identifier, Instant firstSeenAt) {
        return OsUpdate.builder()
                .tenantId(tenantId)
                .platform(platform)
                .identifier(identifier)
                .firstSeenAt(firstSeenAt)
                .build();
    }

    private static OsUpdate rated(String identifier, OsUpdateClassification classification,
                                  OsUpdateSeverity severity) {
        OsUpdate osUpdate = classified(identifier, OsPlatform.WINDOWS, classification);
        osUpdate.setSeverity(severity);
        return osUpdate;
    }

    // publishedAt null = the vendor gave no date.
    private static OsUpdate published(String identifier, Instant publishedAt) {
        OsUpdate osUpdate = osUpdate(TENANT_ID, OsPlatform.WINDOWS, identifier, NEWEST);
        osUpdate.setPublishedAt(publishedAt);
        return osUpdate;
    }

    private static OsUpdate classified(String identifier, OsPlatform platform, OsUpdateClassification classification) {
        OsUpdate osUpdate = osUpdate(TENANT_ID, platform, identifier, NEWEST);
        osUpdate.setClassification(classification);
        return osUpdate;
    }

    private static DeviceOsState state(String tenantId, String machineId, OsUpdateManageabilityState manageabilityState) {
        OsUpdateManageability manageability = OsUpdateManageability.builder()
                .state(manageabilityState)
                .reasons(List.of())
                .build();
        return DeviceOsState.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .manageability(manageability)
                .receivedAt(NEWEST)
                .build();
    }

    private static DeviceOsPendingUpdate pendingUpdate(String tenantId, String machineId, OsPlatform platform,
                                                       String identifier, Instant discoveredAt) {
        return DeviceOsPendingUpdate.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .platform(platform)
                .identifier(identifier)
                .discoveredAt(discoveredAt)
                .build();
    }

    private static DeviceOsUpdateHistoryEntry historyEntry(String tenantId, String machineId, String identifier,
                                                           Instant installedAt, OsUpdateOperation operation,
                                                           OsUpdateInstallResult result) {
        return DeviceOsUpdateHistoryEntry.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .entryKey(identifier + "|" + installedAt.toEpochMilli() + "|" + operation)
                .identifier(identifier)
                .installedAt(installedAt)
                .operation(operation)
                .result(result)
                .build();
    }
}
