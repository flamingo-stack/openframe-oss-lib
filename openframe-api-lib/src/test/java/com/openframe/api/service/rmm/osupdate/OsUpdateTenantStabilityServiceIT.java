package com.openframe.api.service.rmm.osupdate;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstalledTogether;
import com.openframe.api.dto.rmm.osupdate.OsUpdateProblemCause;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsStabilityFailures;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import com.openframe.data.service.TenantIdProvider;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

// The service on a real Mongo: the summaries come from the aggregation of OsUpdateStabilityRepository.
@ExtendWith(MockitoExtension.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class OsUpdateTenantStabilityServiceIT {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String CUMULATIVE = "cu-1:200";
    private static final String DOTNET = "net-1:100";
    private static final String DOTNET_TITLE = "2026-12 Cumulative Update for .NET Framework (KB5070002)";
    private static final String SERVICING_STACK = "ssu-1:100";
    private static final Instant INSTALLED_AT = Instant.parse("2026-12-01T03:00:00Z");

    private static final GenericContainer<?> MONGO =
            new GenericContainer<>(DockerImageName.parse("mongo:7")).withExposedPorts(27017);

    private static MongoClient mongoClient;
    private static MongoTemplate mongoTemplate;
    private static OsUpdateStabilityRepository osUpdateStabilityRepository;

    @Mock private TenantIdProvider tenantIdProvider;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private OsUpdateTenantStabilityService osUpdateTenantStabilityService;

    @BeforeAll
    static void startMongo() {
        MONGO.start();
        mongoClient = MongoClients.create("mongodb://" + MONGO.getHost() + ":" + MONGO.getMappedPort(27017));
        mongoTemplate = new MongoTemplate(mongoClient, "test");
        osUpdateStabilityRepository =
                new MongoRepositoryFactory(mongoTemplate).getRepository(OsUpdateStabilityRepository.class);
    }

    @AfterAll
    static void stopMongo() {
        mongoClient.close();
        MONGO.stop();
    }

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(OsUpdateStability.class);
        OsUpdateStabilityProperties osUpdateStabilityProperties = new OsUpdateStabilityProperties();
        osUpdateTenantStabilityService = new OsUpdateTenantStabilityService(osUpdateStabilityRepository,
                osUpdateStabilityProperties, new OsUpdateResponseMapper(), tenantIdProvider,
                new OsUpdateTenantStabilityMetrics(meterRegistry),
                new OsUpdateRatingStatistics(osUpdateStabilityProperties));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
    }

    @Test
    void findTenantStabilities_ratedAndCollectingDevices_countsMedianAndWorseDevices() {
        // setup
        List<String> identifiers = List.of(CUMULATIVE, DOTNET);
        List<OsUpdateStability> stabilities = List.of(
                rated("m1", CUMULATIVE, 10.0, 0, 0.0),
                rated("m2", CUMULATIVE, 9.0, 0, 0.0),
                rated("m3", CUMULATIVE, 6.5, 0, 0.0),
                rated("m4", CUMULATIVE, 4.0, 1, 0.0),
                collecting("m5", Instant.now().plus(Duration.ofDays(3))));
        mongoTemplate.insertAll(stabilities);

        // execution
        Map<String, OsUpdateTenantStability> found = osUpdateTenantStabilityService.findTenantStabilities(identifiers);

        // verifications
        OsUpdateTenantStability expected = OsUpdateTenantStability.builder()
                .ratedDeviceCount(4)
                .collectingDeviceCount(1)
                .medianScore(7.8)
                .worseDeviceCount(2)
                .blueScreenDeviceCount(1)
                .expectedBlueScreenDeviceCount(0.0)
                .problem(true)
                .problemCause(OsUpdateProblemCause.THIS_UPDATE)
                .build();
        assertThat(found).isEqualTo(Map.of(
                CUMULATIVE, expected, DOTNET, OsUpdateTenantStability.NONE));
        assertThat(meterRegistry.get("openframe.rmm.os_update.tenant_stability.duration").timer().count())
                .isEqualTo(1L);
    }

    @Test
    void findTenantStabilities_collectingDeviceWhoseWindowClosed_notCollecting() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                collecting("m1", Instant.now().minus(Duration.ofDays(1))),
                collecting("m2", Instant.now().plus(Duration.ofDays(1))));
        mongoTemplate.insertAll(stabilities);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getCollectingDeviceCount,
                        OsUpdateTenantStability::getRatedDeviceCount)
                .containsExactly(1, 0);
    }

    @Test
    void findTenantStabilities_twoInstallsOnOneDevice_onlyTheLatestCounts() {
        // setup
        OsUpdateStability earlier = rated(MACHINE_ID, CUMULATIVE, 3.0, 0, 0.0);
        OsUpdateStability latest = rated(MACHINE_ID, CUMULATIVE, 9.0, 0, 0.0);
        latest.setInstalledAt(INSTALLED_AT.plus(Duration.ofDays(20)));
        mongoTemplate.insertAll(List.of(earlier, latest));

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getRatedDeviceCount, OsUpdateTenantStability::getMedianScore)
                .containsExactly(1, 9.0);
    }

    @Test
    void findTenantStabilities_installOfAnotherTenant_notCounted() {
        // setup
        OsUpdateStability otherTenants = rated("m2", CUMULATIVE, 1.0, 0, 0.0);
        otherTenants.setTenantId("tenant-2");
        mongoTemplate.insertAll(List.of(rated("m1", CUMULATIVE, 9.0, 0, 0.0), otherTenants));

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getRatedDeviceCount, OsUpdateTenantStability::getMedianScore)
                .containsExactly(1, 9.0);
    }

    @Test
    void findTenantStabilities_oneWorseDeviceOfMany_noProblem() {
        // setup
        List<OsUpdateStability> stabilities = new ArrayList<>();
        for (int device = 0; device < 9; device++) {
            stabilities.add(rated("m" + device, CUMULATIVE, 10.0, 0, 0.0));
        }
        stabilities.add(rated("m9", CUMULATIVE, 5.0, 0, 0.0));
        mongoTemplate.insertAll(stabilities);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getWorseDeviceCount, OsUpdateTenantStability::getMedianScore,
                        OsUpdateTenantStability::isProblem, OsUpdateTenantStability::getProblemCause)
                .containsExactly(1, 10.0, false, null);
    }

    @Test
    void findTenantStabilities_oneDeviceInABlueScreenLoop_noProblem() {
        // setup
        List<OsUpdateStability> stabilities = new ArrayList<>();
        stabilities.add(rated("m0", CUMULATIVE, 1.0, 12, 0.01));
        for (int device = 1; device < 10; device++) {
            stabilities.add(rated("m" + device, CUMULATIVE, 10.0, 0, 0.01));
        }
        mongoTemplate.insertAll(stabilities);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getBlueScreenDeviceCount, OsUpdateTenantStability::isProblem)
                .containsExactly(1, false);
    }

    @Test
    void findTenantStabilities_twoDevicesWithABlueScreenWhereOneIsRare_problemBeyondChance() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated("m1", CUMULATIVE, 8.0, 1, 0.01),
                rated("m2", CUMULATIVE, 8.0, 1, 0.01),
                rated("m3", CUMULATIVE, 8.0, 0, 0.01));
        mongoTemplate.insertAll(stabilities);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getBlueScreenDeviceCount,
                        OsUpdateTenantStability::getExpectedBlueScreenDeviceCount,
                        OsUpdateTenantStability::isProblem, OsUpdateTenantStability::getProblemCause)
                .containsExactly(2, 0.0, true, OsUpdateProblemCause.THIS_UPDATE);
    }

    @Test
    void findTenantStabilities_twoDevicesWithABlueScreenWhereOneIsUsual_noProblem() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated("m1", CUMULATIVE, 8.0, 1, 1.0),
                rated("m2", CUMULATIVE, 8.0, 1, 1.0),
                rated("m3", CUMULATIVE, 8.0, 0, 1.0));
        mongoTemplate.insertAll(stabilities);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getExpectedBlueScreenDeviceCount,
                        OsUpdateTenantStability::isProblem)
                .containsExactly(1.9, false);
    }

    @Test
    void findTenantStabilities_updatesInstalledTogether_sharesOfTheDevicesWithTheirTitles() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated("m1", CUMULATIVE, 10.0, 0, 0.0, DOTNET, SERVICING_STACK),
                rated("m2", CUMULATIVE, 10.0, 0, 0.0, DOTNET),
                rated("m3", CUMULATIVE, 10.0, 0, 0.0, DOTNET),
                rated("m4", CUMULATIVE, 10.0, 0, 0.0));
        OsUpdateStability dotnet = rated("m1", DOTNET, 10.0, 0, 0.0, CUMULATIVE);
        dotnet.setTitle(DOTNET_TITLE);
        mongoTemplate.insertAll(stabilities);
        mongoTemplate.insertAll(List.of(dotnet));

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found.getInstalledTogether())
                .extracting(OsUpdateInstalledTogether::getIdentifier, OsUpdateInstalledTogether::getTitle,
                        OsUpdateInstalledTogether::getShare)
                .containsExactly(tuple(DOTNET, DOTNET_TITLE, 0.75), tuple(SERVICING_STACK, null, 0.25));
    }

    @Test
    void findTenantStabilities_devicesWithoutTheUsualOtherUpdateWorseToo_thisUpdateIsTheCause() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated("m1", CUMULATIVE, 4.0, 0, 0.0, DOTNET),
                rated("m2", CUMULATIVE, 4.0, 0, 0.0, DOTNET),
                rated("m3", CUMULATIVE, 4.0, 0, 0.0),
                rated("m4", CUMULATIVE, 4.0, 0, 0.0));
        List<OsUpdateStability> dotnets = List.of(
                rated("m1", DOTNET, 4.0, 0, 0.0, CUMULATIVE),
                rated("m2", DOTNET, 4.0, 0, 0.0, CUMULATIVE));
        mongoTemplate.insertAll(stabilities);
        mongoTemplate.insertAll(dotnets);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::isProblem, OsUpdateTenantStability::getProblemCause)
                .containsExactly(true, OsUpdateProblemCause.THIS_UPDATE);
    }

    @Test
    void findTenantStabilities_onlyDevicesWithTheOtherUpdateWorseAndItIsWorseAlone_noProblem() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated("m1", CUMULATIVE, 4.0, 0, 0.0, DOTNET),
                rated("m2", CUMULATIVE, 4.0, 0, 0.0, DOTNET),
                rated("m3", CUMULATIVE, 10.0, 0, 0.0),
                rated("m4", CUMULATIVE, 10.0, 0, 0.0));
        List<OsUpdateStability> dotnets = List.of(
                rated("m1", DOTNET, 4.0, 0, 0.0, CUMULATIVE),
                rated("m2", DOTNET, 4.0, 0, 0.0, CUMULATIVE),
                rated("m5", DOTNET, 4.0, 0, 0.0),
                rated("m6", DOTNET, 4.0, 0, 0.0));
        mongoTemplate.insertAll(stabilities);
        mongoTemplate.insertAll(dotnets);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getWorseDeviceCount, OsUpdateTenantStability::isProblem,
                        OsUpdateTenantStability::getProblemCause)
                .containsExactly(2, false, null);
    }

    @Test
    void findTenantStabilities_alwaysInstalledWithTheOtherUpdate_installedTogetherIsTheCause() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated("m1", CUMULATIVE, 4.0, 0, 0.0, DOTNET),
                rated("m2", CUMULATIVE, 4.0, 0, 0.0, DOTNET),
                rated("m3", CUMULATIVE, 4.0, 0, 0.0, DOTNET));
        List<OsUpdateStability> dotnets = List.of(
                rated("m1", DOTNET, 4.0, 0, 0.0, CUMULATIVE),
                rated("m2", DOTNET, 4.0, 0, 0.0, CUMULATIVE),
                rated("m3", DOTNET, 4.0, 0, 0.0, CUMULATIVE));
        mongoTemplate.insertAll(stabilities);
        mongoTemplate.insertAll(dotnets);

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::isProblem, OsUpdateTenantStability::getProblemCause)
                .containsExactly(true, OsUpdateProblemCause.INSTALLED_TOGETHER);
    }

    @Test
    void findDeviceStabilities_twoInstallsOfTheUpdate_theLatestOneAndNothingForAnUpdateNeverRated() {
        // setup
        OsUpdateStability earlier = OsUpdateStability.builder().tenantId(TENANT_ID).machineId(MACHINE_ID)
                .identifier(CUMULATIVE).installedAt(INSTALLED_AT).reasons(List.of()).build();
        OsUpdateStability latest = OsUpdateStability.builder().tenantId(TENANT_ID).machineId(MACHINE_ID)
                .identifier(CUMULATIVE).installedTogether(List.of(DOTNET)).installedAt(INSTALLED_AT.plusSeconds(86_400))
                .status(OsUpdateStabilityStatus.FINAL).score(3.0).onlineHours(40)
                .reasons(List.of(OsUpdateStabilityReason.builder().type(OsUpdateStabilityReasonType.BLUE_SCREEN)
                        .afterInstall(2).expected(0.1).firstDay(1).penalty(7.0).programs(List.of()).build()))
                .build();
        OsUpdateStabilityResponse expected = OsUpdateStabilityResponse.builder()
                .installedTogether(List.of(DOTNET)).installedAt(INSTALLED_AT.plusSeconds(86_400))
                .status(OsUpdateStabilityStatus.FINAL).score(3.0).onlineHours(40)
                .reasons(List.of(OsUpdateStabilityResponse.Reason.builder()
                        .type(OsUpdateStabilityReasonType.BLUE_SCREEN)
                        .afterInstall(2).expected(0.1).firstDay(1).penalty(7.0).programs(List.of()).build()))
                .build();
        List<String> identifiers = List.of(CUMULATIVE, DOTNET);
        mongoTemplate.insertAll(List.of(latest, earlier));

        // execution
        Map<String, OsUpdateStabilityResponse> found =
                osUpdateTenantStabilityService.findDeviceStabilities(MACHINE_ID, identifiers);

        // verifications
        assertThat(found).isEqualTo(Map.of(CUMULATIVE, expected));
    }

    private OsUpdateTenantStability findOne() {
        return osUpdateTenantStabilityService.findTenantStabilities(List.of(CUMULATIVE)).get(CUMULATIVE);
    }

    // afterInstall.days = 1, so blueScreensPerDay is the expected count.
    private static OsUpdateStability rated(String machineId, String identifier, double score, int blueScreens,
                                           double blueScreensPerDay, String... installedTogether) {
        return OsUpdateStability.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .identifier(identifier)
                .installedTogether(List.of(installedTogether))
                .installedAt(INSTALLED_AT)
                .status(OsUpdateStabilityStatus.PRELIMINARY)
                .score(score)
                .baseline(OsStabilityBaseline.builder().blueScreensPerDay(blueScreensPerDay).build())
                .afterInstall(OsStabilityFailures.builder().days(1).blueScreens(blueScreens).build())
                .build();
    }

    private static OsUpdateStability collecting(String machineId, Instant closesAt) {
        return OsUpdateStability.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .identifier(CUMULATIVE)
                .installedTogether(List.of())
                .installedAt(INSTALLED_AT)
                .closesAt(closesAt)
                .status(OsUpdateStabilityStatus.COLLECTING)
                .baseline(OsStabilityBaseline.builder().blueScreensPerDay(0.0).build())
                .afterInstall(OsStabilityFailures.builder().days(0.01).blueScreens(0).build())
                .build();
    }
}
