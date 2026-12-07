package com.openframe.api.mapper;

import java.time.DayOfWeek;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyResponseMapperTest {

    private static final Instant CREATED_AT = Instant.parse("2026-10-20T12:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-10-21T08:30:00Z");

    private final OsUpdatePolicyResponseMapper osUpdatePolicyResponseMapper = new OsUpdatePolicyResponseMapper();

    @Test
    void toResponse_policy_itsIdNameSettingsDevicesOrganizationsProductTypeAndDates() {
        // setup
        OsUpdateInstallWindow installWindow = OsUpdateInstallWindow.builder()
                .daysOfWeek(List.of(DayOfWeek.SATURDAY)).fromTime("22:00").toTime("06:00").build();
        OsUpdateIncidentSettings incidentSettings = OsUpdateIncidentSettings.builder()
                .createIncident(true).severity(OsUpdateIncidentSeverity.HIGH).createTicket(true).build();
        OsUpdatePolicy osUpdatePolicy = OsUpdatePolicy.builder()
                .id("policy-1")
                .name("Servers")
                .enabled(true)
                .restartDeadlineSeconds(86_400L)
                .restartCountdownSeconds(300)
                .installWindow(installWindow)
                .daysAfterRelease(7)
                .incidentSettings(incidentSettings)
                .machineIds(List.of("machine-1", "machine-2"))
                .organizationIds(List.of("org-1", "org-2"))
                .osProductType(OsProductType.SERVER)
                .createdAt(CREATED_AT)
                .updatedAt(UPDATED_AT)
                .build();

        // execution
        OsUpdatePolicyResponse response = osUpdatePolicyResponseMapper.toResponse(osUpdatePolicy);

        // verifications
        assertThat(response.getId()).isEqualTo("policy-1");
        assertThat(response.getName()).isEqualTo("Servers");
        assertThat(response.isEnabled()).isTrue();
        assertThat(response.getRestartDeadlineSeconds()).isEqualTo(86_400L);
        assertThat(response.getRestartCountdownSeconds()).isEqualTo(300);
        assertThat(response.getInstallWindow()).isEqualTo(installWindow);
        assertThat(response.getDaysAfterRelease()).isEqualTo(7);
        assertThat(response.getIncidentSettings()).isEqualTo(incidentSettings);
        assertThat(response.getMachineIds()).containsExactly("machine-1", "machine-2");
        assertThat(response.getDeviceCount()).isEqualTo(2);
        assertThat(response.getOrganizationIds()).containsExactly("org-1", "org-2");
        assertThat(response.getOsProductType()).isEqualTo(OsProductType.SERVER);
        assertThat(response.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(response.getUpdatedAt()).isEqualTo(UPDATED_AT);
    }

    @Test
    void toResponse_policyOfTheOldShapeWithoutADeviceList_noDevicesEveryOrganizationNoProductTypeAndTheSettingsOff() {
        // setup
        OsUpdatePolicy oldShapePolicy = OsUpdatePolicy.builder().id("policy-1").name("Servers").build();

        // execution
        OsUpdatePolicyResponse response = osUpdatePolicyResponseMapper.toResponse(oldShapePolicy);

        // verifications
        assertThat(response.getMachineIds()).isEmpty();
        assertThat(response.getDeviceCount()).isZero();
        assertThat(response.getOrganizationIds()).isEmpty();
        assertThat(response.getOsProductType()).isNull();
        assertThat(response.isEnabled()).isFalse();
        assertThat(response.getRestartDeadlineSeconds()).isNull();
        assertThat(response.getInstallWindow()).isNull();
        assertThat(response.getIncidentSettings()).isEqualTo(new OsUpdateIncidentSettings());
    }
}
