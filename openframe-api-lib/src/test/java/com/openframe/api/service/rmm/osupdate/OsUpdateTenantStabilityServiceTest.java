package com.openframe.api.service.rmm.osupdate;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateStabilityServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String CUMULATIVE = "cu-1:200";
    private static final String DOTNET = "net-1:100";
    private static final Instant INSTALLED_AT = Instant.parse("2026-12-01T03:00:00Z");

    @Mock private OsUpdateStabilityRepository osUpdateStabilityRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    private OsUpdateTenantStabilityService osUpdateTenantStabilityService;

    @BeforeEach
    void setUp() {
        osUpdateTenantStabilityService = new OsUpdateTenantStabilityService(osUpdateStabilityRepository,
                new OsUpdateStabilityProperties(), new OsUpdateResponseMapper(), tenantIdProvider);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
    }

    @Test
    void findTenantStabilities_ratedAndCollectingDevices_countsMedianAndWorseDevices() {
        // setup
        List<String> identifiers = List.of(CUMULATIVE, DOTNET);
        List<OsUpdateStability> stabilities = List.of(
                rated(10.0, 0, 0.0),
                rated(9.0, 0, 0.0),
                rated(6.5, 0, 0.0),
                rated(4.0, 1, 0.0),
                collecting());
        when(osUpdateStabilityRepository.findByTenantIdAndIdentifiersIn(TENANT_ID, identifiers))
                .thenReturn(stabilities);

        // execution
        Map<String, OsUpdateTenantStability> found = osUpdateTenantStabilityService.findTenantStabilities(identifiers);

        // verifications
        OsUpdateTenantStability expected = OsUpdateTenantStability.builder()
                .ratedDeviceCount(4)
                .collectingDeviceCount(1)
                .medianScore(7.8)
                .worseDeviceCount(2)
                .blueScreens(1)
                .expectedBlueScreens(0.0)
                .problem(true)
                .build();
        assertThat(found).isEqualTo(Map.of(
                CUMULATIVE, expected, DOTNET, OsUpdateTenantStability.NONE));
    }

    @Test
    void findTenantStabilities_oneWorseDeviceOfMany_noProblem() {
        // setup
        List<OsUpdateStability> stabilities = new ArrayList<>();
        for (int device = 0; device < 9; device++) {
            stabilities.add(rated(10.0, 0, 0.0));
        }
        stabilities.add(rated(5.0, 0, 0.0));
        when(osUpdateStabilityRepository.findByTenantIdAndIdentifiersIn(TENANT_ID, List.of(CUMULATIVE)))
                .thenReturn(stabilities);

        // execution
        OsUpdateTenantStability found =
                osUpdateTenantStabilityService.findTenantStabilities(List.of(CUMULATIVE)).get(CUMULATIVE);

        // verifications
        assertThat(found.getWorseDeviceCount()).isEqualTo(1);
        assertThat(found.getMedianScore()).isEqualTo(10.0);
        assertThat(found.isProblem()).isFalse();
    }

    @Test
    void findTenantStabilities_threeBlueScreensWhereAThirdIsUsual_problemBeyondChance() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated(8.0, 1, 0.1), rated(8.0, 1, 0.1), rated(8.0, 1, 0.1));
        when(osUpdateStabilityRepository.findByTenantIdAndIdentifiersIn(TENANT_ID, List.of(CUMULATIVE)))
                .thenReturn(stabilities);

        // execution
        OsUpdateTenantStability found =
                osUpdateTenantStabilityService.findTenantStabilities(List.of(CUMULATIVE)).get(CUMULATIVE);

        // verifications
        assertThat(found.getBlueScreens()).isEqualTo(3);
        assertThat(found.getExpectedBlueScreens()).isEqualTo(0.3);
        assertThat(found.isProblem()).isTrue();
    }

    @Test
    void findTenantStabilities_threeBlueScreensWhereThreeAreUsual_noProblem() {
        // setup
        List<OsUpdateStability> stabilities = List.of(
                rated(8.0, 1, 1.0), rated(8.0, 1, 1.0), rated(8.0, 1, 1.0));
        when(osUpdateStabilityRepository.findByTenantIdAndIdentifiersIn(TENANT_ID, List.of(CUMULATIVE)))
                .thenReturn(stabilities);

        // execution
        OsUpdateTenantStability found =
                osUpdateTenantStabilityService.findTenantStabilities(List.of(CUMULATIVE)).get(CUMULATIVE);

        // verifications
        assertThat(found.getExpectedBlueScreens()).isEqualTo(3.0);
        assertThat(found.isProblem()).isFalse();
    }

    @Test
    void findDeviceStabilities_twoInstallsOfTheUpdate_theLatestOneAndNothingForAnUpdateNeverRated() {
        // setup
        OsUpdateStability earlier = OsUpdateStability.builder()
                .identifiers(List.of(CUMULATIVE)).installedAt(INSTALLED_AT).reasons(List.of()).build();
        OsUpdateStability latest = OsUpdateStability.builder()
                .identifiers(List.of(CUMULATIVE)).installedAt(INSTALLED_AT.plusSeconds(86_400))
                .status(OsUpdateStabilityStatus.FINAL).score(3.0).onlineHours(40)
                .reasons(List.of(OsUpdateStabilityReason.builder().type(OsUpdateStabilityReasonType.BLUE_SCREEN)
                        .afterInstall(2).expected(0.1).firstDay(1).penalty(7.0).build()))
                .build();
        OsUpdateStabilityResponse expected = OsUpdateStabilityResponse.builder()
                .identifiers(List.of(CUMULATIVE)).installedAt(INSTALLED_AT.plusSeconds(86_400))
                .status(OsUpdateStabilityStatus.FINAL).score(3.0).onlineHours(40)
                .reasons(List.of(OsUpdateStabilityResponse.Reason.builder()
                        .type(OsUpdateStabilityReasonType.BLUE_SCREEN)
                        .afterInstall(2).expected(0.1).firstDay(1).penalty(7.0).build()))
                .build();
        List<String> identifiers = List.of(CUMULATIVE, DOTNET);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndIdentifiersIn(TENANT_ID, MACHINE_ID, identifiers))
                .thenReturn(List.of(latest, earlier));

        // execution
        Map<String, OsUpdateStabilityResponse> found =
                osUpdateTenantStabilityService.findDeviceStabilities(MACHINE_ID, identifiers);

        // verifications
        assertThat(found).isEqualTo(Map.of(CUMULATIVE, expected));
    }

    // afterInstall.days = 1, so blueScreensPerDay is the expected count.
    private static OsUpdateStability rated(double score, int blueScreens, double blueScreensPerDay) {
        return OsUpdateStability.builder()
                .identifiers(List.of(CUMULATIVE))
                .status(OsUpdateStabilityStatus.PRELIMINARY)
                .score(score)
                .baseline(OsStabilityBaseline.builder().blueScreensPerDay(blueScreensPerDay).build())
                .afterInstall(OsStabilityFailures.builder().days(1).blueScreens(blueScreens).build())
                .build();
    }

    private static OsUpdateStability collecting() {
        return OsUpdateStability.builder()
                .identifiers(List.of(CUMULATIVE))
                .status(OsUpdateStabilityStatus.COLLECTING)
                .baseline(OsStabilityBaseline.builder().blueScreensPerDay(0.0).build())
                .afterInstall(OsStabilityFailures.builder().days(0.01).blueScreens(0).build())
                .build();
    }
}
