package com.openframe.api.integration.osupdate;

import com.mongodb.client.MongoCollection;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.integration.support.DeviceOsReadTestApplication;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.service.rmm.osupdate.OsUpdateService;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.ClassUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import static com.openframe.api.integration.support.DeviceOsReadTestApplication.TENANT_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;

@SpringBootTest(
        classes = DeviceOsReadTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "openframe.rmm.os-update.enabled=true",
                "openframe.tenant-isolation.enabled=true"
        })
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class OsUpdatesReadIT extends BaseMongoIntegrationTest {

    private static final String OTHER_TENANT_ID = "tenant-b";
    private static final String OWN_MACHINES = "os-updates-read-";
    private static final String WIN_1 = OWN_MACHINES + "win-1";
    private static final String WIN_2 = OWN_MACHINES + "win-2";
    private static final String WIN_NOT_MANAGEABLE = OWN_MACHINES + "win-3";
    private static final String WIN_4 = OWN_MACHINES + "win-4";
    private static final String MAC_1 = OWN_MACHINES + "mac-1";
    private static final String GONE = OWN_MACHINES + "gone";
    private static final String OTHER_TENANT_MACHINE = OWN_MACHINES + "of-tenant-b";

    private static final String ORG_A = "org-a";
    private static final String ORG_B = "org-b";
    private static final Map<String, String> ORGANIZATION_ID_BY_MACHINE_ID = Map.of(
            WIN_1, ORG_A, WIN_NOT_MANAGEABLE, ORG_A, WIN_2, ORG_B, WIN_4, ORG_B, MAC_1, ORG_B,
            OTHER_TENANT_MACHINE, ORG_A);
    private static final String ORG_WITHOUT_DEVICES = "org-without-devices";

    private static final String CUMULATIVE = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String CUMULATIVE_NAME = "2026-11 Cumulative Update for Windows 11 Version 24H2 (KB5051987)";
    private static final String DRIVER = "0d1e2f3a-5555-4666-8777-112233445566:1";
    private static final String SAFARI = "Safari-18.2";
    private static final String UNKNOWN_ID = "6aff19c07ce86a3f0386ff82";

    private static final String NEWEST_SEEN = "2026-11-20T09:14:03.120Z";
    private static final String MIDDLE_SEEN = "2026-11-19T07:02:11Z";
    private static final String OLDEST_SEEN = "2026-11-18T07:02:11Z";
    private static final String ENRICHED_AT = "2026-11-21T08:25:00Z";
    // WARNING: history rows older than the retention are deleted by the TTL monitor where the collection has its
    // TTL index, so every install time of this class is counted from now
    private static final String LATER_INSTALL = stepsAgo(3);
    private static final String EARLIER_INSTALL = stepsAgo(20);
    private static final String EARLIEST_INSTALL = stepsAgo(25);

    private static final String OS_UPDATES = """
            query($filter: OsUpdateFilterInput, $sort: SortInput, $first: Int, $after: String) {
              osUpdates(filter: $filter, sort: $sort, first: $first, after: $after) {
                edges { cursor node {
                  id platform identifier displayName displayVersion kbArticleIds releaseNotesUrl severity categories
                  categoryIds updateType classification cveIds publishedAt sizeBytes rebootBehavior browseOnly
                  firstSeenAt exploited enrichedAt
                  pendingDeviceCount installedDeviceCount failedDeviceCount
                } }
                pageInfo { hasNextPage hasPreviousPage startCursor endCursor }
              }
            }
            """;
    private static final String OS_PRODUCT_NAMES = """
            query($filter: OsUpdateFilterInput) {
              osUpdates(filter: $filter) { edges { node { identifier osProductNames } } }
            }
            """;
    private static final String OS_UPDATE_FILTERS = """
            query($filter: OsUpdateFilterInput) {
              osUpdateFilters(filter: $filter) {
                classifications { value label count }
                severities { value label count }
                filteredCount
              }
            }
            """;
    private static final String OS_UPDATE = """
            query($id: ID!) {
              osUpdate(id: $id) { id identifier classification pendingDeviceCount installedDeviceCount }
            }
            """;
    private static final String DEVICES = """
            query($osUpdateId: ID!, $filter: OsUpdateDeviceFilterInput, $sort: SortInput, $first: Int,
                  $after: String) {
              osUpdateDevices(osUpdateId: $osUpdateId, filter: $filter, sort: $sort, first: $first, after: $after) {
                edges { cursor node { machineId status pendingSince installedAt lastInstallFailedAt
                  lastInstallErrorCode lastScanAt machine { machineId hostname } } }
                pageInfo { hasNextPage hasPreviousPage startCursor endCursor }
              }
            }
            """;
    private static final String DEVICE_FILTERS = """
            query($osUpdateId: ID!, $filter: OsUpdateDeviceFilterInput) {
              osUpdateDeviceFilters(osUpdateId: $osUpdateId, filter: $filter) {
                statuses { value count }
                filteredCount
                notManageableDeviceCount
              }
            }
            """;
    private static final List<String> EVERY_STATUS = null;
    private static final List<String> EVERY_ORGANIZATION = null;
    private static final Map<String, Object> DEFAULT_SORT = null;
    private static final String ERROR_CODE = "0x80070002";

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private ApplicationContext context;

    @MockitoSpyBean
    private OsUpdateService osUpdateService;

    private String cumulativeId;
    private String driverId;
    private String safariId;
    private String otherTenantCumulativeId;

    // WARNING: deleteMany, not drop: the unique indexes of the feature collections must outlive a test
    // WARNING: the lists count the device rows only: the pending and history rows here give other numbers
    @BeforeEach
    void storeTheUpdatesAndDevicesOfTheTenant() {
        machines().deleteMany(new Document("machineId", new Document("$regex", "^" + OWN_MACHINES)));
        stateCollection().deleteMany(new Document());
        pendingCollection().deleteMany(new Document());
        historyCollection().deleteMany(new Document());
        osUpdateOnDeviceCollection().deleteMany(new Document());
        osUpdateCollection().deleteMany(new Document());

        Stream.of(WIN_1, WIN_NOT_MANAGEABLE, WIN_2, WIN_4, MAC_1).forEach(machineId -> machines().insertOne(
                machine(machineId, TENANT_ID, ORGANIZATION_ID_BY_MACHINE_ID.get(machineId))));
        machines().insertOne(machine(OTHER_TENANT_MACHINE, OTHER_TENANT_ID,
                ORGANIZATION_ID_BY_MACHINE_ID.get(OTHER_TENANT_MACHINE)));
        stateCollection().insertOne(state(WIN_1, TENANT_ID, "MANAGEABLE")
                .append("organizationId", ORG_A).append("lastScanAt", date(MIDDLE_SEEN)));
        stateCollection().insertOne(state(WIN_NOT_MANAGEABLE, TENANT_ID, "NOT_MANAGEABLE")
                .append("organizationId", ORG_A));
        stateCollection().insertOne(state(OTHER_TENANT_MACHINE, OTHER_TENANT_ID, "MANAGEABLE"));

        cumulativeId = saveOsUpdate(cumulative(TENANT_ID));
        driverId = saveOsUpdate(osUpdate(TENANT_ID, "WINDOWS", DRIVER, "Intel - Display - 31.0.101.5186", MIDDLE_SEEN)
                .append("updateType", "DRIVER").append("classification", "DRIVER"));
        safariId = saveOsUpdate(osUpdate(TENANT_ID, "MACOS", SAFARI, "Safari", OLDEST_SEEN)
                .append("displayVersion", "18.2").append("classification", "OTHER"));
        otherTenantCumulativeId = saveOsUpdate(cumulative(OTHER_TENANT_ID));

        pendingCollection().insertMany(List.of(
                pendingUpdate(WIN_1, TENANT_ID, "WINDOWS", CUMULATIVE, MIDDLE_SEEN),
                pendingUpdate(WIN_2, TENANT_ID, "WINDOWS", CUMULATIVE, NEWEST_SEEN)
                        .append("lastInstallFailedAt", date(LATER_INSTALL)),
                pendingUpdate(WIN_NOT_MANAGEABLE, TENANT_ID, "WINDOWS", CUMULATIVE, NEWEST_SEEN),
                pendingUpdate(WIN_1, TENANT_ID, "WINDOWS", DRIVER, MIDDLE_SEEN),
                pendingUpdate(MAC_1, TENANT_ID, "MACOS", SAFARI, OLDEST_SEEN),
                pendingUpdate(OTHER_TENANT_MACHINE, OTHER_TENANT_ID, "WINDOWS", CUMULATIVE, NEWEST_SEEN)));
        historyCollection().insertMany(List.of(
                historyEntry(WIN_4, TENANT_ID, CUMULATIVE, EARLIEST_INSTALL, "INSTALL", "SUCCEEDED"),
                historyEntry(WIN_4, TENANT_ID, CUMULATIVE, EARLIER_INSTALL, "INSTALL", "SUCCEEDED"),
                historyEntry(WIN_1, TENANT_ID, CUMULATIVE, LATER_INSTALL, "INSTALL", "SUCCEEDED_WITH_ERRORS"),
                historyEntry(WIN_2, TENANT_ID, CUMULATIVE, LATER_INSTALL, "INSTALL", "FAILED"),
                historyEntry(WIN_NOT_MANAGEABLE, TENANT_ID, CUMULATIVE, LATER_INSTALL, "UNINSTALL", "SUCCEEDED"),
                historyEntry(GONE, TENANT_ID, CUMULATIVE, EARLIEST_INSTALL, "INSTALL", "SUCCEEDED"),
                historyEntry(OTHER_TENANT_MACHINE, OTHER_TENANT_ID, CUMULATIVE, LATER_INSTALL, "INSTALL", "SUCCEEDED")));
        osUpdateOnDeviceCollection().insertMany(List.of(
                osUpdateOnDevice(WIN_2, TENANT_ID, CUMULATIVE, "FAILED")
                        .append("pendingSince", date(NEWEST_SEEN))
                        .append("lastInstallFailedAt", date(LATER_INSTALL))
                        .append("lastInstallErrorCode", ERROR_CODE),
                osUpdateOnDevice(WIN_1, TENANT_ID, CUMULATIVE, "RESTART_PENDING")
                        .append("pendingSince", date(MIDDLE_SEEN))
                        .append("installedAt", date(LATER_INSTALL)),
                osUpdateOnDevice(WIN_4, TENANT_ID, CUMULATIVE, "INSTALLED").append("installedAt", date(EARLIER_INSTALL)),
                osUpdateOnDevice(GONE, TENANT_ID, CUMULATIVE, "INSTALLED").append("installedAt", date(EARLIEST_INSTALL)),
                osUpdateOnDevice(WIN_1, TENANT_ID, DRIVER, "NOT_INSTALLED").append("pendingSince", date(MIDDLE_SEEN)),
                osUpdateOnDevice(MAC_1, TENANT_ID, SAFARI, "NOT_INSTALLED")
                        .append("platform", "MACOS")
                        .append("pendingSince", date(OLDEST_SEEN)),
                osUpdateOnDevice(OTHER_TENANT_MACHINE, OTHER_TENANT_ID, CUMULATIVE, "NOT_INSTALLED")
                        .append("pendingSince", date(NEWEST_SEEN))));
        clearInvocations(osUpdateService);
    }

    @Test
    void osUpdateFlagOn_tenantWideReadSideRuns() {
        // setup

        // execution
        List<String> beans = Arrays.stream(context.getBeanDefinitionNames())
                .map(context::getType).filter(Objects::nonNull)
                .map(ClassUtils::getUserClass).map(Class::getSimpleName).toList();

        // verifications
        assertThat(beans).contains("OsUpdateDataFetcher", "OsUpdateService", "OsUpdateOnDeviceService", "OsUpdateResponseMapper",
                "OsUpdateGraphQLMapper", "OsUpdateDeviceCountsDataLoader");
    }

    @Test
    void osUpdates_updatesOfTheTenant_latestSeenFirst_withBothCountsLoadedInOneBatch() {
        // setup

        // execution
        Page page = osUpdates(null, null, null);

        // verifications
        assertThat(page.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("installedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 2, 2), tuple(DRIVER, 1, 0), tuple(SAFARI, 1, 0));
        assertThat(page.hasNextPage()).isFalse();
        verify(osUpdateService).countDevices(List.of(cumulativeId, driverId, safariId), OsUpdateDeviceScope.EVERY_DEVICE);
    }

    @Test
    void osUpdates_devicesOfTwoEditions_eachUpdateNamesTheEditionsOfItsOwnTenantsDevices() {
        // setup
        setOsProductName(WIN_1, TENANT_ID, CUMULATIVE, "Windows 11 Pro");
        setOsProductName(WIN_1, TENANT_ID, DRIVER, "Windows 11 Pro");
        setOsProductName(WIN_2, TENANT_ID, CUMULATIVE, "Windows 11 Enterprise Evaluation");
        setOsProductName(WIN_4, TENANT_ID, CUMULATIVE, "");
        setOsProductName(OTHER_TENANT_MACHINE, OTHER_TENANT_ID, CUMULATIVE, "Windows 10 Home");

        // execution
        List<Map<String, Object>> everyDevice = productNameNodes(null);
        List<Map<String, Object>> orgA = productNameNodes(Map.of("organizationIds", List.of(ORG_A)));

        // verifications
        assertThat(everyDevice)
                .extracting(node -> node.get("identifier"), node -> node.get("osProductNames"))
                .containsExactly(
                        tuple(CUMULATIVE, List.of("Windows 11 Enterprise Evaluation", "Windows 11 Pro")),
                        tuple(DRIVER, List.of("Windows 11 Pro")),
                        tuple(SAFARI, List.of()));
        assertThat(orgA)
                .extracting(node -> node.get("identifier"), node -> node.get("osProductNames"))
                .containsExactly(tuple(CUMULATIVE, List.of("Windows 11 Pro")), tuple(DRIVER, List.of("Windows 11 Pro")));
    }

    @Test
    void osUpdates_windowsUpdate_everyFieldReturned() {
        // setup
        Map<String, Object> expected = new HashMap<>();
        expected.put("id", cumulativeId);
        expected.put("platform", "WINDOWS");
        expected.put("identifier", CUMULATIVE);
        expected.put("displayName", CUMULATIVE_NAME);
        expected.put("displayVersion", null);
        expected.put("kbArticleIds", List.of("5051987"));
        expected.put("releaseNotesUrl", "https://support.microsoft.com/help/5051987");
        expected.put("severity", "CRITICAL");
        expected.put("categories", List.of("Security Updates"));
        expected.put("categoryIds", List.of("0fa1201d-4330-4fa8-8ae9-b877473b6441"));
        expected.put("updateType", "SOFTWARE");
        expected.put("classification", "SECURITY");
        expected.put("cveIds", List.of("CVE-2026-21309", "CVE-2026-21311"));
        expected.put("publishedAt", "2026-11-11T18:00:00Z");
        expected.put("sizeBytes", 764317696L);
        expected.put("rebootBehavior", "ALWAYS");
        expected.put("browseOnly", false);
        expected.put("firstSeenAt", NEWEST_SEEN);
        expected.put("exploited", true);
        expected.put("enrichedAt", ENRICHED_AT);
        expected.put("pendingDeviceCount", 2);
        expected.put("installedDeviceCount", 2);
        expected.put("failedDeviceCount", 1);

        // execution
        Page page = osUpdates(Map.of("search", "KB5051987"), null, null);

        // verifications
        assertThat(page.nodes()).singleElement()
                .satisfies(node -> assertThat(node).containsExactlyInAnyOrderEntriesOf(expected));
    }

    @Test
    void osUpdates_updateStoredBeforeClassificationExisted_listsEmptyAndTheNewFieldsNull() {
        // setup
        saveOsUpdate(new Document("tenantId", TENANT_ID)
                .append("platform", "WINDOWS")
                .append("identifier", "stored-by-an-earlier-version")
                .append("displayName", "Stored by an earlier version")
                .append("firstSeenAt", date(OLDEST_SEEN)));

        // execution
        Page page = osUpdates(Map.of("search", "earlier version"), null, null);

        // verifications
        assertThat(page.nodes()).singleElement().satisfies(node -> assertThat(node)
                .containsEntry("categoryIds", List.of())
                .containsEntry("classification", null)
                .containsEntry("updateType", null)
                .containsEntry("exploited", null)
                .containsEntry("enrichedAt", null)
                .containsEntry("pendingDeviceCount", 0)
                .containsEntry("installedDeviceCount", 0));
    }

    @Test
    void osUpdates_filters_platformClassificationsAndSearchEachNarrowTheList() {
        // setup
        Map<String, Object> securityAndDrivers = Map.of("classifications", List.of("SECURITY", "DRIVER"));
        Map<String, Object> driversOfMacos = Map.of("platform", "MACOS", "classifications", List.of("DRIVER"));

        // execution
        Page macos = osUpdates(Map.of("platform", "MACOS"), null, null);
        Page bySecurityAndDrivers = osUpdates(securityAndDrivers, null, null);
        Page byBoth = osUpdates(driversOfMacos, null, null);
        Page byName = osUpdates(Map.of("search", "intel - display"), null, null);
        Page byKbId = osUpdates(Map.of("search", "50519"), null, null);
        Page byCveId = osUpdates(Map.of("search", "cve-2026-21311"), null, null);
        Page byPattern = osUpdates(Map.of("search", ".*"), null, null);

        // verifications
        assertThat(identifiers(macos)).containsExactly(SAFARI);
        assertThat(identifiers(bySecurityAndDrivers)).containsExactly(CUMULATIVE, DRIVER);
        assertThat(identifiers(byBoth)).isEmpty();
        assertThat(identifiers(byName)).containsExactly(DRIVER);
        assertThat(identifiers(byKbId)).containsExactly(CUMULATIVE);
        assertThat(identifiers(byCveId)).containsExactly(CUMULATIVE);
        assertThat(identifiers(byPattern)).isEmpty();
    }

    @Test
    void osUpdates_inPagesOfTwo_everyUpdateOnce_countsLoadedOncePerPage() {
        // setup

        // execution
        Page firstPage = osUpdates(null, 2, null);
        Page secondPage = osUpdates(null, 2, firstPage.endCursor());

        // verifications
        assertThat(identifiers(firstPage)).containsExactly(CUMULATIVE, DRIVER);
        assertThat(firstPage.hasNextPage()).isTrue();
        assertThat(firstPage.hasPreviousPage()).isFalse();
        assertThat(firstPage.endCursor()).isEqualTo(firstPage.cursors().getLast());
        assertThat(identifiers(secondPage)).containsExactly(SAFARI);
        assertThat(secondPage.hasNextPage()).isFalse();
        assertThat(secondPage.hasPreviousPage()).isTrue();
        verify(osUpdateService).countDevices(List.of(cumulativeId, driverId), OsUpdateDeviceScope.EVERY_DEVICE);
        verify(osUpdateService).countDevices(List.of(safariId), OsUpdateDeviceScope.EVERY_DEVICE);
    }

    @Test
    void osUpdates_updatesSeenAtTheSameInstant_splitOverPagesWithoutLossOrRepeat() {
        // setup
        osUpdateCollection().deleteMany(new Document());
        List<String> stored = Stream.of("same-1", "same-2", "same-3", "same-4", "same-5").toList();
        stored.forEach(identifier ->
                saveOsUpdate(osUpdate(TENANT_ID, "WINDOWS", identifier, identifier, NEWEST_SEEN)));

        // execution
        Page firstPage = osUpdates(null, 2, null);
        Page secondPage = osUpdates(null, 2, firstPage.endCursor());
        Page thirdPage = osUpdates(null, 2, secondPage.endCursor());

        // verifications
        assertThat(identifiers(firstPage, secondPage, thirdPage)).containsExactlyInAnyOrderElementsOf(stored);
        assertThat(thirdPage.nodes()).hasSize(1);
        assertThat(thirdPage.hasNextPage()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"no-separator", "yesterday|6aff19c07ce86a3f0386ff82", "1795142470000|not-an-object-id"})
    void osUpdates_afterThatIsNotACursorOfTheList_answersWithAnErrorAndNoPage(String rawCursor) {
        // setup
        String after = Base64.getEncoder().encodeToString(rawCursor.getBytes(StandardCharsets.UTF_8));

        // execution
        ExecutionResult result = queryExecutor.execute(OS_UPDATES, Map.of("after", after));

        // verifications
        assertThat(result.getErrors()).hasSize(1);
        assertThat(result.<Object>getData()).isNull();
    }

    @Test
    void osUpdate_updateOfTheTenant_returnedWithBothCounts() {
        // setup
        Map<String, Object> expected = Map.of(
                "id", cumulativeId,
                "identifier", CUMULATIVE,
                "classification", "SECURITY",
                "pendingDeviceCount", 2,
                "installedDeviceCount", 2);

        // execution
        Map<String, Object> osUpdate = osUpdate(cumulativeId);

        // verifications
        assertThat(osUpdate).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void osUpdate_macUpdate_pendingCountedAndNothingInstalled() {
        // setup

        // execution
        Map<String, Object> osUpdate = osUpdate(safariId);

        // verifications
        assertThat(osUpdate)
                .containsEntry("identifier", SAFARI)
                .containsEntry("pendingDeviceCount", 1)
                .containsEntry("installedDeviceCount", 0);
    }

    @Test
    void osUpdate_idTheTenantDoesNotHave_null() {
        // setup

        // execution
        Map<String, Object> unknown = osUpdate(UNKNOWN_ID);
        Map<String, Object> notAnId = osUpdate("not-an-id");
        Map<String, Object> ofAnotherTenant = osUpdate(otherTenantCumulativeId);

        // verifications
        assertThat(unknown).isNull();
        assertThat(notAnId).isNull();
        assertThat(ofAnotherTenant).isNull();
    }

    @Test
    void osUpdateDevices_everyStatus_pendingNewestFirstThenTheInstalledOnes_eachWithItsValuesAndMachine() {
        // setup
        Map<String, Object> goneMachine = null;

        // execution
        Page page = devices(cumulativeId, EVERY_STATUS, EVERY_ORGANIZATION, DEFAULT_SORT, null, null);

        // verifications
        assertThat(page.nodes())
                .extracting(node -> node.get("machineId"), node -> node.get("status"),
                        node -> node.get("pendingSince"), node -> node.get("installedAt"))
                .containsExactly(
                        tuple(WIN_2, "FAILED", NEWEST_SEEN, null),
                        tuple(WIN_1, "RESTART_PENDING", MIDDLE_SEEN, LATER_INSTALL),
                        tuple(GONE, "INSTALLED", null, EARLIEST_INSTALL),
                        tuple(WIN_4, "INSTALLED", null, EARLIER_INSTALL));
        assertThat(page.nodes())
                .extracting(node -> node.get("lastInstallFailedAt"), node -> node.get("lastInstallErrorCode"),
                        node -> node.get("lastScanAt"))
                .containsExactly(
                        tuple(LATER_INSTALL, ERROR_CODE, null),
                        tuple(null, null, MIDDLE_SEEN),
                        tuple(null, null, null),
                        tuple(null, null, null));
        assertThat(page.nodes().get(0).get("machine")).isEqualTo(Map.of("machineId", WIN_2, "hostname", "host-" + WIN_2));
        assertThat(page.nodes().get(2).get("machine")).isEqualTo(goneMachine);
        assertThat(page.hasNextPage()).isFalse();
    }

    @Test
    void osUpdateDevices_inPagesOfOne_everyDeviceOnceAcrossTheRowsWithAndWithoutTheSortValue() {
        // setup
        List<String> machineIds = new ArrayList<>();
        String after = null;
        boolean hasNextPage = true;

        // execution
        while (hasNextPage) {
            Page page = devices(cumulativeId, EVERY_STATUS, EVERY_ORGANIZATION, DEFAULT_SORT, 1, after);
            machineIds.addAll(machineIds(page));
            after = page.endCursor();
            hasNextPage = page.hasNextPage();
        }

        // verifications
        assertThat(machineIds).containsExactly(WIN_2, WIN_1, GONE, WIN_4);
    }

    @Test
    void osUpdateDevices_sortedByInstallTime_installedDevicesInThatOrderThenTheOnesNeverInstalled() {
        // setup
        Map<String, Object> oldestInstalledFirst = Map.of("field", "installedAt", "direction", "ASC");
        Map<String, Object> latestInstalledFirst = Map.of("field", "installedAt", "direction", "DESC");

        // execution
        Page ascending = devices(cumulativeId, EVERY_STATUS, EVERY_ORGANIZATION, oldestInstalledFirst, null, null);
        Page descending = devices(cumulativeId, EVERY_STATUS, EVERY_ORGANIZATION, latestInstalledFirst, null, null);

        // verifications
        assertThat(machineIds(ascending)).containsExactly(GONE, WIN_4, WIN_1, WIN_2);
        assertThat(machineIds(descending)).containsExactly(WIN_1, WIN_4, GONE, WIN_2);
    }

    @Test
    void osUpdateDevices_someStatuses_onlyTheDevicesInThem() {
        // setup

        // execution
        Page failedOrInstalled = devices(
                cumulativeId, List.of("FAILED", "INSTALLED"), EVERY_ORGANIZATION, DEFAULT_SORT, null, null);
        Page notInstalled = devices(cumulativeId, List.of("NOT_INSTALLED"), EVERY_ORGANIZATION, DEFAULT_SORT, null, null);

        // verifications
        assertThat(machineIds(failedOrInstalled)).containsExactly(WIN_2, GONE, WIN_4);
        assertThat(machineIds(notInstalled)).isEmpty();
    }

    @Test
    void osUpdateDevices_organizations_onlyTheirDevices_noneForAnOrganizationWithoutDevices_allForAnEmptyList() {
        // setup

        // execution
        Page ofOrgA = devices(cumulativeId, EVERY_STATUS, List.of(ORG_A), DEFAULT_SORT, null, null);
        Page ofOrgB = devices(cumulativeId, EVERY_STATUS, List.of(ORG_B), DEFAULT_SORT, null, null);
        Page ofNoDevices = devices(cumulativeId, EVERY_STATUS, List.of(ORG_WITHOUT_DEVICES), DEFAULT_SORT, null, null);
        Page ofEmptyList = devices(cumulativeId, EVERY_STATUS, List.of(), DEFAULT_SORT, null, null);

        // verifications
        assertThat(machineIds(ofOrgA)).containsExactly(WIN_1);
        assertThat(machineIds(ofOrgB)).containsExactly(WIN_2, WIN_4);
        assertThat(machineIds(ofNoDevices)).isEmpty();
        assertThat(machineIds(ofEmptyList)).containsExactly(WIN_2, WIN_1, GONE, WIN_4);
    }

    @Test
    void osUpdateDevices_anotherUpdateOrPlatform_onlyItsOwnRows() {
        // setup

        // execution
        Page ofDriver = devices(driverId, EVERY_STATUS, EVERY_ORGANIZATION, DEFAULT_SORT, null, null);
        Page ofSafari = devices(safariId, EVERY_STATUS, EVERY_ORGANIZATION, DEFAULT_SORT, null, null);

        // verifications
        assertThat(machineIds(ofDriver)).containsExactly(WIN_1);
        assertThat(machineIds(ofSafari)).containsExactly(MAC_1);
    }

    @Test
    void osUpdateDevices_idTheTenantDoesNotHave_answersOsUpdateNotFound() {
        // setup
        Map<String, Object> unknown = Map.of("osUpdateId", UNKNOWN_ID);
        Map<String, Object> ofAnotherTenant = Map.of("osUpdateId", otherTenantCumulativeId);

        // execution
        ExecutionResult unknownResult = queryExecutor.execute(DEVICES, unknown);
        ExecutionResult otherTenantResult = queryExecutor.execute(DEVICES, ofAnotherTenant);
        ExecutionResult unknownFiltersResult = queryExecutor.execute(DEVICE_FILTERS, unknown);

        // verifications
        assertOsUpdateNotFound(unknownResult);
        assertOsUpdateNotFound(otherTenantResult);
        assertOsUpdateNotFound(unknownFiltersResult);
    }

    @Test
    void osUpdateDeviceFilters_everyDevice_everyStatusWithItsCount_theFilteredCountAndTheDevicesWeCannotManage() {
        // setup

        // execution
        Map<String, Object> filters = deviceFilters(cumulativeId, EVERY_STATUS, EVERY_ORGANIZATION);

        // verifications
        assertThat(list(filters.get("statuses")))
                .extracting(option -> option.get("value"), option -> option.get("count"))
                .containsExactly(
                        tuple("NOT_INSTALLED", 0), tuple("INSTALLING", 0), tuple("FAILED", 1),
                        tuple("RESTART_PENDING", 1),
                        tuple("INSTALLED", 2));
        assertThat(filters).containsEntry("filteredCount", 4).containsEntry("notManageableDeviceCount", 1);
    }

    @Test
    void osUpdateDeviceFilters_statusesAndAnOrganization_optionsOfTheOrganizationAndTheCountOfThoseStatuses() {
        // setup

        // execution
        Map<String, Object> filtersOfOrgB = deviceFilters(cumulativeId, List.of("FAILED"), List.of(ORG_B));

        // verifications
        assertThat(list(filtersOfOrgB.get("statuses")))
                .extracting(option -> option.get("value"), option -> option.get("count"))
                .containsExactly(
                        tuple("NOT_INSTALLED", 0), tuple("INSTALLING", 0), tuple("FAILED", 1),
                        tuple("RESTART_PENDING", 0),
                        tuple("INSTALLED", 1));
        assertThat(filtersOfOrgB).containsEntry("filteredCount", 1).containsEntry("notManageableDeviceCount", 0);
    }

    @Test
    void osUpdates_oneOrganization_onlyItsDevicesUpdates_countedOnItsDevicesOnly() {
        // setup

        // execution
        Page orgA = osUpdates(Map.of("organizationIds", List.of(ORG_A)), null, null);
        Page orgB = osUpdates(Map.of("organizationIds", List.of(ORG_B)), null, null);
        Page both = osUpdates(Map.of("organizationIds", List.of(ORG_A, ORG_B)), null, null);

        // verifications
        assertThat(orgA.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("installedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 1, 0), tuple(DRIVER, 1, 0));
        assertThat(orgB.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("installedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 1, 1), tuple(SAFARI, 1, 0));
        assertThat(both.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("installedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 2, 1), tuple(DRIVER, 1, 0), tuple(SAFARI, 1, 0));
    }

    @Test
    void osUpdates_organizationWithoutDevices_noUpdate() {
        // setup

        // execution
        Page page = osUpdates(Map.of("organizationIds", List.of(ORG_WITHOUT_DEVICES)), null, null);

        // verifications
        assertThat(page.nodes()).isEmpty();
        assertThat(page.hasNextPage()).isFalse();
    }

    @Test
    void osUpdates_emptyOrganizationList_everyUpdateOfTheTenantCountedOnAllDevices() {
        // setup

        // execution
        Page page = osUpdates(Map.of("organizationIds", List.of()), null, null);

        // verifications
        assertThat(page.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("installedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 2, 2), tuple(DRIVER, 1, 0), tuple(SAFARI, 1, 0));
    }

    @Test
    void osUpdates_organizationAndOtherFilterInPagesOfOne_everyUpdateOnce() {
        // setup
        Map<String, Object> windowsOfOrgA = Map.of("organizationIds", List.of(ORG_A), "platform", "WINDOWS");

        // execution
        Page firstPage = osUpdates(windowsOfOrgA, 1, null);
        Page secondPage = osUpdates(windowsOfOrgA, 1, firstPage.endCursor());

        // verifications
        assertThat(identifiers(firstPage)).containsExactly(CUMULATIVE);
        assertThat(firstPage.hasNextPage()).isTrue();
        assertThat(identifiers(secondPage)).containsExactly(DRIVER);
        assertThat(secondPage.hasNextPage()).isFalse();
    }

    @Test
    void osUpdates_failedDeviceCount_devicesInStatusFailed() {
        // setup
        osUpdateOnDeviceCollection().insertOne(osUpdateOnDevice(WIN_2, TENANT_ID, DRIVER, "FAILED")
                .append("pendingSince", date(NEWEST_SEEN))
                .append("lastInstallFailedAt", date(LATER_INSTALL)));
        Document cumulativeOfTheOtherTenant = new Document("identifier", CUMULATIVE)
                .append("machineId", OTHER_TENANT_MACHINE);
        Document failed = new Document("$set", new Document("status", "FAILED"));
        osUpdateOnDeviceCollection().updateOne(cumulativeOfTheOtherTenant, failed);

        // execution
        Page everyOrganization = osUpdates(null, null, null);
        Page orgA = osUpdates(Map.of("organizationIds", List.of(ORG_A)), null, null);
        Page orgB = osUpdates(Map.of("organizationIds", List.of(ORG_B)), null, null);

        // verifications
        assertThat(everyOrganization.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("failedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 2, 1), tuple(DRIVER, 2, 1), tuple(SAFARI, 1, 0));
        assertThat(orgA.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("failedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 0), tuple(DRIVER, 0));
        assertThat(orgB.nodes())
                .extracting(node -> node.get("identifier"), node -> node.get("failedDeviceCount"))
                .containsExactly(tuple(CUMULATIVE, 1), tuple(DRIVER, 1), tuple(SAFARI, 0));
        verify(osUpdateService).countDevices(List.of(cumulativeId, driverId, safariId), OsUpdateDeviceScope.EVERY_DEVICE);
    }

    @Test
    void osUpdates_severities_anyOfThemAndNoneForTheUpdatesWithoutOne() {
        // setup

        // execution
        Page critical = osUpdates(Map.of("severities", List.of("CRITICAL")), null, null);
        Page notRated = osUpdates(Map.of("severities", List.of("NONE")), null, null);
        Page important = osUpdates(Map.of("severities", List.of("IMPORTANT")), null, null);
        Page criticalAndNotRated = osUpdates(Map.of("severities", List.of("NONE", "CRITICAL")), null, null);
        Page notRatedDrivers =
                osUpdates(Map.of("severities", List.of("NONE"), "classifications", List.of("DRIVER")), null, null);

        // verifications
        assertThat(identifiers(critical)).containsExactly(CUMULATIVE);
        assertThat(identifiers(notRated)).containsExactly(DRIVER, SAFARI);
        assertThat(identifiers(important)).isEmpty();
        assertThat(identifiers(criticalAndNotRated)).containsExactly(CUMULATIVE, DRIVER, SAFARI);
        assertThat(identifiers(notRatedDrivers)).containsExactly(DRIVER);
    }

    @Test
    void osUpdateFilters_noFilter_everyOptionWithTheUpdatesOfTheTenantBehindIt() {
        // setup

        // execution
        Map<String, Object> osUpdateFilters = osUpdateFilters(null);

        // verifications
        assertThat(options(osUpdateFilters, "classifications")).containsExactly(
                "SECURITY 1", "QUALITY 0", "PREVIEW 0", "OS_VERSION 0", "DRIVER 1", "OTHER 1");
        assertThat(options(osUpdateFilters, "severities")).containsExactly(
                "CRITICAL 1", "IMPORTANT 0", "MODERATE 0", "LOW 0", "NONE 2");
        assertThat(osUpdateFilters.get("filteredCount")).isEqualTo(3);
    }

    @Test
    void osUpdateFilters_filterOfBothFields_eachFieldCountedWithoutItselfAndTheCountOfTheWholeFilter() {
        // setup
        Map<String, Object> notRatedSecurity =
                Map.of("classifications", List.of("SECURITY"), "severities", List.of("NONE"));

        // execution
        Map<String, Object> osUpdateFilters = osUpdateFilters(notRatedSecurity);

        // verifications
        assertThat(options(osUpdateFilters, "classifications")).containsExactly(
                "SECURITY 0", "QUALITY 0", "PREVIEW 0", "OS_VERSION 0", "DRIVER 1", "OTHER 1");
        assertThat(options(osUpdateFilters, "severities")).containsExactly(
                "CRITICAL 1", "IMPORTANT 0", "MODERATE 0", "LOW 0", "NONE 0");
        assertThat(osUpdateFilters.get("filteredCount")).isEqualTo(0);
    }

    @Test
    void osUpdateFilters_searchPlatformAndOrganizations_countOnlyTheUpdatesTheyLeave() {
        // setup

        // execution
        Map<String, Object> searched = osUpdateFilters(Map.of("search", "intel"));
        Map<String, Object> windows = osUpdateFilters(Map.of("platform", "WINDOWS"));
        Map<String, Object> orgA = osUpdateFilters(Map.of("organizationIds", List.of(ORG_A)));
        Map<String, Object> withoutDevices = osUpdateFilters(Map.of("organizationIds", List.of(ORG_WITHOUT_DEVICES)));

        // verifications
        assertThat(options(searched, "classifications")).containsExactly(
                "SECURITY 0", "QUALITY 0", "PREVIEW 0", "OS_VERSION 0", "DRIVER 1", "OTHER 0");
        assertThat(options(searched, "severities")).containsExactly(
                "CRITICAL 0", "IMPORTANT 0", "MODERATE 0", "LOW 0", "NONE 1");
        assertThat(searched.get("filteredCount")).isEqualTo(1);
        assertThat(options(windows, "classifications")).containsExactly(
                "SECURITY 1", "QUALITY 0", "PREVIEW 0", "OS_VERSION 0", "DRIVER 1", "OTHER 0");
        assertThat(windows.get("filteredCount")).isEqualTo(2);
        assertThat(options(orgA, "classifications")).containsExactly(
                "SECURITY 1", "QUALITY 0", "PREVIEW 0", "OS_VERSION 0", "DRIVER 1", "OTHER 0");
        assertThat(options(orgA, "severities")).containsExactly(
                "CRITICAL 1", "IMPORTANT 0", "MODERATE 0", "LOW 0", "NONE 1");
        assertThat(orgA.get("filteredCount")).isEqualTo(2);
        assertThat(withoutDevices.get("filteredCount")).isEqualTo(0);
        assertThat(options(withoutDevices, "severities")).containsExactly(
                "CRITICAL 0", "IMPORTANT 0", "MODERATE 0", "LOW 0", "NONE 0");
    }

    @Test
    void osUpdates_sortedByPublished_bothDirectionsWithTheUpdatesNotPublishedLast() {
        // setup
        storeUpdatesPublishedAndNot();

        // execution
        Page newestFirst = osUpdates(null, Map.of("field", "publishedAt", "direction", "DESC"), null, null);
        Page oldestFirst = osUpdates(null, Map.of("field", "publishedAt", "direction", "ASC"), null, null);
        Page withoutADirection = osUpdates(null, Map.of("field", "publishedAt"), null, null);

        // verifications
        assertThat(identifiers(newestFirst))
                .containsExactly(CUMULATIVE, DRIVER, "not-published-2", "not-published-1", SAFARI);
        assertThat(identifiers(oldestFirst))
                .containsExactly(DRIVER, CUMULATIVE, SAFARI, "not-published-1", "not-published-2");
        assertThat(identifiers(withoutADirection)).containsExactlyElementsOf(identifiers(newestFirst));
        assertThat(newestFirst.nodes().subList(2, 5)).allSatisfy(node -> assertThat(node.get("publishedAt")).isNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"DESC", "ASC"})
    void osUpdates_sortedByPublishedPageByPage_everyUpdateOnceInTheOrderOfTheWholeList(String direction) {
        // setup
        storeUpdatesPublishedAndNot();
        Map<String, Object> sort = Map.of("field", "publishedAt", "direction", direction);
        List<String> allAtOnce = identifiers(osUpdates(null, sort, null, null));

        // execution
        List<String> inPagesOfOne = identifiersPageByPage(sort, 1);
        List<String> inPagesOfTwo = identifiersPageByPage(sort, 2);

        // verifications
        assertThat(allAtOnce).hasSize(5);
        assertThat(inPagesOfOne).containsExactlyElementsOf(allAtOnce);
        assertThat(inPagesOfTwo).containsExactlyElementsOf(allAtOnce);
    }

    @Test
    void osUpdates_sortedByFirstSeenAscending_earliestSeenFirst() {
        // setup

        // execution
        Page earliestSeenFirst = osUpdates(null, Map.of("field", "firstSeenAt", "direction", "ASC"), null, null);

        // verifications
        assertThat(identifiers(earliestSeenFirst)).containsExactly(SAFARI, DRIVER, CUMULATIVE);
    }

    @Test
    void osUpdates_sortFieldTheListCannotSortBy_latestSeenFirstAsWithoutASort() {
        // setup

        // execution
        Page page = osUpdates(null, Map.of("field", "displayName", "direction", "ASC"), null, null);

        // verifications
        assertThat(identifiers(page)).containsExactly(CUMULATIVE, DRIVER, SAFARI);
    }

    // CUMULATIVE is published on 2026-11-11; SAFARI has no date and the lowest id of the three without one.
    private void storeUpdatesPublishedAndNot() {
        osUpdateCollection().updateOne(new Document("tenantId", TENANT_ID).append("identifier", DRIVER),
                new Document("$set", new Document("publishedAt", date("2026-10-01T10:00:00Z"))));
        saveOsUpdate(osUpdate(TENANT_ID, "WINDOWS", "not-published-1", "Update without a date 1", OLDEST_SEEN));
        saveOsUpdate(osUpdate(TENANT_ID, "WINDOWS", "not-published-2", "Update without a date 2", NEWEST_SEEN));
        saveOsUpdate(osUpdate(OTHER_TENANT_ID, "WINDOWS", "not-published-of-tenant-b", "Update of tenant b",
                NEWEST_SEEN));
    }

    private Page osUpdates(Map<String, Object> filter, Integer first, String after) {
        return osUpdates(filter, null, first, after);
    }

    private Page osUpdates(Map<String, Object> filter, Map<String, Object> sort, Integer first, String after) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("filter", filter);
        variables.put("sort", sort);
        variables.put("first", first);
        variables.put("after", after);
        return page(data(OS_UPDATES, variables).get("osUpdates"));
    }

    private List<Map<String, Object>> productNameNodes(Map<String, Object> filter) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("filter", filter);
        Map<String, Object> osUpdates = map(data(OS_PRODUCT_NAMES, variables).get("osUpdates"));
        return list(osUpdates.get("edges")).stream()
                .map(edge -> map(edge.get("node")))
                .toList();
    }

    private Map<String, Object> osUpdateFilters(Map<String, Object> filter) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("filter", filter);
        return map(data(OS_UPDATE_FILTERS, variables).get("osUpdateFilters"));
    }

    // Value and count of every option, in the order they came in.
    private static List<String> options(Map<String, Object> osUpdateFilters, String field) {
        return list(osUpdateFilters.get(field)).stream()
                .peek(option -> assertThat(option.get("label")).isEqualTo(option.get("value")))
                .map(option -> option.get("value") + " " + option.get("count"))
                .toList();
    }

    private List<String> identifiersPageByPage(Map<String, Object> sort, int pageSize) {
        List<String> identifiers = new ArrayList<>();
        String after = null;
        boolean hasNextPage = true;
        while (hasNextPage) {
            Page page = osUpdates(null, sort, pageSize, after);
            identifiers.addAll(identifiers(page));
            hasNextPage = page.hasNextPage();
            after = page.endCursor();
        }
        return identifiers;
    }

    private Map<String, Object> osUpdate(String id) {
        return map(data(OS_UPDATE, Map.of("id", id)).get("osUpdate"));
    }

    private Page devices(String osUpdateId, List<String> statuses, List<String> organizationIds,
                         Map<String, Object> sort, Integer first, String after) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("osUpdateId", osUpdateId);
        variables.put("filter", deviceFilter(statuses, organizationIds));
        variables.put("sort", sort);
        variables.put("first", first);
        variables.put("after", after);
        return page(data(DEVICES, variables).get("osUpdateDevices"));
    }

    private Map<String, Object> deviceFilters(String osUpdateId, List<String> statuses, List<String> organizationIds) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("osUpdateId", osUpdateId);
        variables.put("filter", deviceFilter(statuses, organizationIds));
        return map(data(DEVICE_FILTERS, variables).get("osUpdateDeviceFilters"));
    }

    private static Map<String, Object> deviceFilter(List<String> statuses, List<String> organizationIds) {
        Map<String, Object> filter = new HashMap<>();
        filter.put("statuses", statuses);
        filter.put("organizationIds", organizationIds);
        return filter;
    }

    @Test
    void skipOsUpdate_kbPublishedUnderAnotherUpdateIdToo_bothRowsOfTheTenantSkipped() {
        // setup
        String otherEditionId = saveOsUpdate(osUpdate(TENANT_ID, "WINDOWS", "f7671e21-0000-4444-8888-99aabbccddee:1",
                CUMULATIVE_NAME, MIDDLE_SEEN).append("kbArticleIds", List.of("5051987")));

        // execution
        osUpdateService.skipOsUpdate(cumulativeId, "user-1");

        // verifications
        assertThat(Stream.of(cumulativeId, otherEditionId, driverId, otherTenantCumulativeId)
                .map(id -> osUpdateCollection().find(new Document("_id", new ObjectId(id))).first())
                .map(osUpdate -> osUpdate.getString("skippedBy")))
                .containsExactly("user-1", "user-1", null, null);
    }

    private Map<String, Object> data(String query, Map<String, Object> variables) {
        ExecutionResult result = queryExecutor.execute(query, variables);
        assertThat(result.getErrors()).as("GraphQL errors").isEmpty();
        return result.getData();
    }

    private static Page page(Object connection) {
        Map<String, Object> pageInfo = map(map(connection).get("pageInfo"));
        List<Map<String, Object>> edges = list(map(connection).get("edges"));
        List<Map<String, Object>> nodes = edges.stream().map(edge -> map(edge.get("node"))).toList();
        List<String> cursors = edges.stream().map(edge -> (String) edge.get("cursor")).toList();
        return new Page(nodes, cursors, (boolean) pageInfo.get("hasNextPage"),
                (boolean) pageInfo.get("hasPreviousPage"), (String) pageInfo.get("endCursor"));
    }

    private static void assertOsUpdateNotFound(ExecutionResult result) {
        assertThat(result.getErrors()).singleElement().extracting(GraphQLError::getExtensions)
                .satisfies(extensions -> assertThat(extensions).containsEntry("code", "OS_UPDATE_NOT_FOUND"));
        assertThat(result.<Object>getData()).isNull();
    }

    private static List<String> identifiers(Page... pages) {
        return Arrays.stream(pages)
                .flatMap(page -> page.nodes().stream())
                .map(node -> (String) node.get("identifier"))
                .toList();
    }

    private static List<String> machineIds(Page page) {
        return page.nodes().stream().map(node -> (String) node.get("machineId")).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    private record Page(List<Map<String, Object>> nodes, List<String> cursors, boolean hasNextPage,
                        boolean hasPreviousPage, String endCursor) {
    }

    private static Document machine(String machineId, String tenantId, String organizationId) {
        return new Document("machineId", machineId)
                .append("tenantId", tenantId)
                .append("organizationId", organizationId)
                .append("status", "ONLINE")
                .append("hostname", "host-" + machineId)
                .append("osType", "WINDOWS");
    }

    private static Document state(String machineId, String tenantId, String manageabilityState) {
        return new Document("tenantId", tenantId)
                .append("machineId", machineId)
                .append("platform", "WINDOWS")
                .append("manageability", new Document("state", manageabilityState).append("reasons", List.of()))
                .append("version", 0L)
                .append("receivedAt", date(NEWEST_SEEN));
    }

    private static Document osUpdateOnDevice(String machineId, String tenantId, String identifier, String status) {
        return new Document("tenantId", tenantId)
                .append("machineId", machineId)
                .append("organizationId", ORGANIZATION_ID_BY_MACHINE_ID.get(machineId))
                .append("platform", "WINDOWS")
                .append("identifier", identifier)
                .append("status", status);
    }

    private static Document osUpdate(String tenantId, String platform, String identifier, String displayName,
                                     String firstSeenAt) {
        return new Document("tenantId", tenantId)
                .append("platform", platform)
                .append("identifier", identifier)
                .append("displayName", displayName)
                .append("firstSeenAt", date(firstSeenAt));
    }

    private static Document cumulative(String tenantId) {
        return osUpdate(tenantId, "WINDOWS", CUMULATIVE, CUMULATIVE_NAME, NEWEST_SEEN)
                .append("kbArticleIds", List.of("5051987"))
                .append("severity", "CRITICAL")
                .append("categories", List.of("Security Updates"))
                .append("categoryIds", List.of("0fa1201d-4330-4fa8-8ae9-b877473b6441"))
                .append("updateType", "SOFTWARE")
                .append("classification", "SECURITY")
                .append("cveIds", List.of("CVE-2026-21309", "CVE-2026-21311"))
                .append("publishedAt", date("2026-11-11T18:00:00Z"))
                .append("sizeBytes", 764317696L)
                .append("rebootBehavior", "ALWAYS")
                .append("browseOnly", false)
                .append("exploited", true)
                .append("enrichedAt", date(ENRICHED_AT));
    }

    private static Document pendingUpdate(String machineId, String tenantId, String platform, String identifier,
                                          String discoveredAt) {
        return new Document("tenantId", tenantId)
                .append("machineId", machineId)
                .append("organizationId", ORGANIZATION_ID_BY_MACHINE_ID.get(machineId))
                .append("platform", platform)
                .append("identifier", identifier)
                .append("discoveredAt", date(discoveredAt));
    }

    private static Document historyEntry(String machineId, String tenantId, String identifier, String installedAt,
                                         String operation, String result) {
        return new Document("tenantId", tenantId)
                .append("machineId", machineId)
                .append("organizationId", ORGANIZATION_ID_BY_MACHINE_ID.get(machineId))
                .append("entryKey", identifier + "|" + Instant.parse(installedAt).toEpochMilli() + "|" + operation)
                .append("identifier", identifier)
                .append("installedAt", date(installedAt))
                .append("operation", operation)
                .append("result", result);
    }

    // forty steps make the retention of the history: any step count below forty is inside it
    private static String stepsAgo(int steps) {
        Duration step = DeviceOsUpdateHistoryEntry.RETENTION.dividedBy(40);
        return Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(step.multipliedBy(steps)).toString();
    }

    private static Date date(String instant) {
        return Date.from(Instant.parse(instant));
    }

    private String saveOsUpdate(Document osUpdate) {
        osUpdateCollection().insertOne(osUpdate);
        return osUpdate.getObjectId("_id").toHexString();
    }

    private MongoCollection<Document> machines() {
        return mongoTemplate.getCollection("machines");
    }

    private MongoCollection<Document> stateCollection() {
        return mongoTemplate.getCollection("device_os_states");
    }

    private MongoCollection<Document> pendingCollection() {
        return mongoTemplate.getCollection("device_os_pending_updates");
    }

    private MongoCollection<Document> osUpdateCollection() {
        return mongoTemplate.getCollection("os_updates");
    }

    private MongoCollection<Document> historyCollection() {
        return mongoTemplate.getCollection("device_os_update_history");
    }

    private void setOsProductName(String machineId, String tenantId, String identifier, String osProductName) {
        Document row = new Document("tenantId", tenantId).append("machineId", machineId).append("identifier", identifier);
        Document osProductNameSet = new Document("$set", new Document("osProductName", osProductName));
        osUpdateOnDeviceCollection().updateOne(row, osProductNameSet);
    }

    private MongoCollection<Document> osUpdateOnDeviceCollection() {
        return mongoTemplate.getCollection("os_update_devices");
    }
}
