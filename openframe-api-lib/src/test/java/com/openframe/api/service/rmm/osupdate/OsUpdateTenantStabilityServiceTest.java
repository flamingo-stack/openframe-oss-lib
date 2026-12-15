package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstalledTogether;
import com.openframe.api.dto.rmm.osupdate.OsUpdateProblemCause;
import com.openframe.api.dto.rmm.osupdate.OsUpdateTenantStability;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary.DeviceCounts;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary.InstalledTogether;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import com.openframe.data.service.TenantIdProvider;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

// The decisions on the database's sums; the sums themselves: OsUpdateTenantStabilityServiceIT.
@ExtendWith(MockitoExtension.class)
class OsUpdateTenantStabilityServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String CUMULATIVE = "cu-1:200";
    private static final String DOTNET = "net-1:100";
    private static final String DOTNET_TITLE = "2026-12 Cumulative Update for .NET Framework (KB5070002)";
    private static final String SERVICING_STACK = "ssu-1:100";

    @Mock private OsUpdateStabilityRepository osUpdateStabilityRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private OsUpdateTenantStabilityService osUpdateTenantStabilityService;

    @BeforeEach
    void setUp() {
        OsUpdateStabilityProperties osUpdateStabilityProperties = new OsUpdateStabilityProperties();
        osUpdateTenantStabilityService = new OsUpdateTenantStabilityService(osUpdateStabilityRepository,
                osUpdateStabilityProperties, new OsUpdateResponseMapper(), tenantIdProvider,
                new OsUpdateTenantStabilityMetrics(meterRegistry),
                new OsUpdateRatingStatistics(osUpdateStabilityProperties));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
    }

    @Test
    void findTenantStabilities_summaryAndAnUpdateNoDeviceInstalled_countsRoundedAndNone() {
        // setup
        OsUpdateStabilitySummary cumulative = OsUpdateStabilitySummary.builder()
                .identifier(CUMULATIVE)
                .devices(counts(5, 4, 1, 1, 0.04))
                .collectingDeviceCount(1)
                .medianScore(7.75)
                .installedTogether(List.of())
                .build();
        summaries(List.of(CUMULATIVE, DOTNET), cumulative);

        // execution
        Map<String, OsUpdateTenantStability> found =
                osUpdateTenantStabilityService.findTenantStabilities(List.of(CUMULATIVE, DOTNET));

        // verifications
        OsUpdateTenantStability expected = OsUpdateTenantStability.builder()
                .ratedDeviceCount(4)
                .collectingDeviceCount(1)
                .medianScore(7.8)
                .worseDeviceCount(1)
                .blueScreenDeviceCount(1)
                .expectedBlueScreenDeviceCount(0.0)
                .problem(false)
                .installedTogether(List.of())
                .build();
        assertThat(found).isEqualTo(Map.of(CUMULATIVE, expected, DOTNET, OsUpdateTenantStability.NONE));
        assertThat(meterRegistry.get("openframe.rmm.os_update.tenant_stability.duration").timer().count())
                .isEqualTo(1L);
    }

    @Test
    void findTenantStabilities_updatesInstalledTogetherNotOnThePage_summarizedForTheirTitles() {
        // setup
        OsUpdateStabilitySummary cumulative = summary(CUMULATIVE, counts(4, 4, 0, 0, 0.0),
                together(SERVICING_STACK, counts(1, 1, 0, 0, 0.0)), together(DOTNET, counts(3, 3, 0, 0, 0.0)));
        OsUpdateStabilitySummary dotnet = summary(DOTNET, counts(1, 1, 0, 0, 0.0));
        dotnet.setTitle(DOTNET_TITLE);
        summaries(List.of(CUMULATIVE), cumulative);
        summaries(List.of(DOTNET, SERVICING_STACK), dotnet);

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
        OsUpdateStabilitySummary cumulative = summary(CUMULATIVE, counts(4, 4, 4, 0, 0.0),
                together(DOTNET, counts(2, 2, 2, 0, 0.0)));
        summaries(List.of(CUMULATIVE), cumulative);
        summaries(List.of(DOTNET), summary(DOTNET, counts(2, 2, 2, 0, 0.0),
                together(CUMULATIVE, counts(2, 2, 2, 0, 0.0))));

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
        OsUpdateStabilitySummary cumulative = summary(CUMULATIVE, counts(4, 4, 2, 0, 0.0),
                together(DOTNET, counts(2, 2, 2, 0, 0.0)));
        summaries(List.of(CUMULATIVE), cumulative);
        summaries(List.of(DOTNET), summary(DOTNET, counts(4, 4, 4, 0, 0.0),
                together(CUMULATIVE, counts(2, 2, 2, 0, 0.0))));

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::isProblem, OsUpdateTenantStability::getProblemCause)
                .containsExactly(false, null);
    }

    @Test
    void findTenantStabilities_alwaysInstalledWithTheOtherUpdate_installedTogetherIsTheCause() {
        // setup
        OsUpdateStabilitySummary cumulative = summary(CUMULATIVE, counts(3, 3, 3, 0, 0.0),
                together(DOTNET, counts(3, 3, 3, 0, 0.0)));
        summaries(List.of(CUMULATIVE), cumulative);
        summaries(List.of(DOTNET), summary(DOTNET, counts(3, 3, 3, 0, 0.0),
                together(CUMULATIVE, counts(3, 3, 3, 0, 0.0))));

        // execution
        OsUpdateTenantStability found = findOne();

        // verifications
        assertThat(found)
                .extracting(OsUpdateTenantStability::isProblem, OsUpdateTenantStability::getProblemCause)
                .containsExactly(true, OsUpdateProblemCause.INSTALLED_TOGETHER);
    }

    private OsUpdateTenantStability findOne() {
        return osUpdateTenantStabilityService.findTenantStabilities(List.of(CUMULATIVE)).get(CUMULATIVE);
    }

    private void summaries(List<String> identifiers, OsUpdateStabilitySummary... summaries) {
        when(osUpdateStabilityRepository.summarize(eq(TENANT_ID), eq(identifiers), anyDouble(), any()))
                .thenReturn(List.of(summaries));
    }

    private static OsUpdateStabilitySummary summary(String identifier, DeviceCounts devices,
                                                    InstalledTogether... installedTogether) {
        return OsUpdateStabilitySummary.builder()
                .identifier(identifier)
                .devices(devices)
                .medianScore(4.0)
                .installedTogether(List.of(installedTogether))
                .build();
    }

    private static InstalledTogether together(String identifier, DeviceCounts devices) {
        return InstalledTogether.builder().identifier(identifier).devices(devices).build();
    }

    private static DeviceCounts counts(int devices, int rated, int worse, int blueScreens, double expected) {
        return DeviceCounts.builder()
                .deviceCount(devices)
                .ratedDeviceCount(rated)
                .worseDeviceCount(worse)
                .blueScreenDeviceCount(blueScreens)
                .expectedBlueScreenDeviceCount(expected)
                .build();
    }
}
