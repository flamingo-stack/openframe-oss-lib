package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstalledTogether;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstalledTogetherCount;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityCounts;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import com.openframe.data.service.TenantIdProvider;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// The figures from the database's groups; the groups themselves: OsUpdateTenantStabilityServiceIT.
@ExtendWith(MockitoExtension.class)
class OsUpdateTenantStabilityServiceTest {

    private static final List<String> MACHINE_IDS = List.of("machine-1", "machine-gone");
    private static final Set<String> GONE_MACHINE_IDS = Set.of("machine-gone");
    private static final String TENANT_ID = "tenant-1";
    private static final String CUMULATIVE = "cu-1:200";
    private static final String DOTNET = "net-1:100";
    private static final String DOTNET_TITLE = "2026-12 Cumulative Update for .NET Framework (KB5070002)";

    @Mock private OsUpdateStabilityRepository osUpdateStabilityRepository;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private DeviceService deviceService;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private OsUpdateTenantStabilityService osUpdateTenantStabilityService;

    @BeforeEach
    void setUp() {
        osUpdateTenantStabilityService = new OsUpdateTenantStabilityService(osUpdateStabilityRepository,
                new OsUpdateResponseMapper(), tenantIdProvider, deviceService, new OsUpdateTenantStabilityMetrics(meterRegistry),
                new OsUpdateRatingStatistics(new OsUpdateStabilityProperties()));
    }

    @Test
    void findTenantStabilities_ratedAndCollectingDevicesAndAnUpdateNoDeviceInstalled_figuresAndNone() {
        // setup
        List<String> identifiers = List.of(CUMULATIVE, DOTNET);
        OsUpdateStabilityCounts cumulative = counts(CUMULATIVE, 5, 1, 1,
                Arrays.asList(10.0, 9.0, 6.5, 4.0, null), List.of(0.0, 0.0, 0.0, 0.0, 0.04));
        found(identifiers, List.of(cumulative), List.of());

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
                .installedTogether(List.of())
                .build();
        assertThat(found).isEqualTo(Map.of(CUMULATIVE, expected, DOTNET, OsUpdateTenantStability.NONE));
        assertThat(meterRegistry.get("openframe.rmm.os_update.tenant_stability.duration").timer().count())
                .isEqualTo(1L);
    }

    @Test
    void findTenantStabilities_sixUpdatesInstalledTogether_fiveWithMostDevicesWithSharesAndTitles() {
        // setup
        List<String> identifiers = List.of(CUMULATIVE);
        List<OsUpdateInstalledTogetherCount> together = List.of(
                together("a", 1), together(DOTNET, 3), together("b", 1), together("c", 2), together("d", 1),
                together("e", 1));
        found(identifiers, List.of(counts(CUMULATIVE, 4, 0, 0, List.of(), List.of())), together);
        OsUpdateStability dotnetTitle = OsUpdateStability.builder().identifier(DOTNET).title(DOTNET_TITLE).build();
        when(osUpdateStabilityRepository.findTitles(TENANT_ID, List.of(DOTNET, "c", "a", "b", "d")))
                .thenReturn(List.of(dotnetTitle));

        // execution
        OsUpdateTenantStability found = osUpdateTenantStabilityService.findTenantStabilities(identifiers)
                .get(CUMULATIVE);

        // verifications
        assertThat(found.getInstalledTogether())
                .extracting(OsUpdateInstalledTogether::getIdentifier, OsUpdateInstalledTogether::getTitle,
                        OsUpdateInstalledTogether::getShare)
                .containsExactly(tuple(DOTNET, DOTNET_TITLE, 0.75), tuple("c", null, 0.5),
                        tuple("a", null, 0.25), tuple("b", null, 0.25), tuple("d", null, 0.25));
    }

    @Test
    void findTenantStabilities_twoDevicesWithARareBlueScreen_problemBeyondChance() {
        // setup
        List<String> identifiers = List.of(CUMULATIVE);
        OsUpdateStabilityCounts cumulative = counts(CUMULATIVE, 3, 0, 2,
                List.of(8.0, 8.0, 8.0), List.of(0.01, 0.01, 0.01));
        found(identifiers, List.of(cumulative), List.of());

        // execution
        OsUpdateTenantStability found = osUpdateTenantStabilityService.findTenantStabilities(identifiers)
                .get(CUMULATIVE);

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::getWorseDeviceCount, OsUpdateTenantStability::isProblem)
                .containsExactly(0, true);
    }

    @Test
    void findTenantStabilities_noUpdate_nothingAsked() {
        // execution
        Map<String, OsUpdateTenantStability> found = osUpdateTenantStabilityService.findTenantStabilities(List.of());

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(osUpdateStabilityRepository);
    }

    private void found(List<String> identifiers, List<OsUpdateStabilityCounts> counts,
                       List<OsUpdateInstalledTogetherCount> together) {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateStabilityRepository.findMachineIds(TENANT_ID, identifiers)).thenReturn(MACHINE_IDS);
        when(deviceService.findMachineIdsWithStatusIn(MACHINE_IDS, DeviceStatus.FROZEN)).thenReturn(GONE_MACHINE_IDS);
        when(osUpdateStabilityRepository.countLatestInstalls(
                eq(TENANT_ID), eq(identifiers), any(), eq(GONE_MACHINE_IDS)))
                .thenReturn(counts);
        when(osUpdateStabilityRepository.countInstalledTogether(TENANT_ID, identifiers, GONE_MACHINE_IDS))
                .thenReturn(together);
    }

    private static OsUpdateStabilityCounts counts(String identifier, int devices, int collecting, int blueScreens,
                                                  List<Double> scores, List<Double> expectedBlueScreens) {
        return OsUpdateStabilityCounts.builder()
                .identifier(identifier)
                .deviceCount(devices)
                .collectingDeviceCount(collecting)
                .blueScreenDeviceCount(blueScreens)
                .scores(scores)
                .expectedBlueScreens(expectedBlueScreens)
                .build();
    }

    private static OsUpdateInstalledTogetherCount together(String togetherIdentifier, int devices) {
        return OsUpdateInstalledTogetherCount.builder()
                .identifier(CUMULATIVE)
                .togetherIdentifier(togetherIdentifier)
                .deviceCount(devices)
                .build();
    }
}
