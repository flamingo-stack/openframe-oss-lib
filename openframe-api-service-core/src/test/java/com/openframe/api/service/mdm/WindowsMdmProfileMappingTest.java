package com.openframe.api.service.mdm;

import com.netflix.graphql.dgs.internal.DefaultInputObjectMapper;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.CreateInput;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.UpdateInput;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.MdmProfileSeverity;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.Row;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.graphql.relay.NodeType.ORGANIZATION;
import static com.openframe.graphql.relay.NodeType.TICKET_STATUS_DEFINITION;
import static org.assertj.core.api.Assertions.assertThat;

class WindowsMdmProfileMappingTest {

    @Test
    void createCommandDecodesEachRelayIdOnceAndAllowsTheDefaultIncidentRule() {
        var ids = new RelayIdCodec();
        String opaqueStatus = ids.encode(TICKET_STATUS_DEFINITION, "triage");
        var input = new HashMap<>(Map.<String, Object>of(
                "name", "Camera settings", "platform", "WINDOWS", "payload", "<Replace/>",
                "scope", "SELECTED_ORGANIZATIONS", "organizationIds", List.of(ids.encode(ORGANIZATION, "customer"))));
        var inputMapper = new DefaultInputObjectMapper();
        var mapper = new WindowsMdmProfileInputMapperImpl();
        assertThat(mapper.toCreateCommand(inputMapper.mapToJavaObject(input, CreateInput.class), "technician", ids)
                .incidentRule()).isNull();
        input.put("incidentRule", Map.of("createIncident", true, "severity", "HIGH", "createTicket", true,
                "ticketStatusId", ids.encode(TICKET_STATUS_DEFINITION, opaqueStatus)));

        var command = mapper.toCreateCommand(inputMapper.mapToJavaObject(input, CreateInput.class), "technician", ids);

        assertThat(command.name()).isEqualTo("Camera settings");
        assertThat(command.payload()).isEqualTo("<Replace/>");
        assertThat(command.actorId()).isEqualTo("technician");
        assertThat(command.organizationIds()).containsExactly("customer");
        assertThat(command.incidentRule()).isEqualTo(
                new MdmProfileIncidentRule(true, MdmProfileSeverity.HIGH, true, opaqueStatus, null));
    }

    @Test
    void updateInputBindsWithoutOptionalFields() {
        var inputMapper = new DefaultInputObjectMapper();
        var input = inputMapper.mapToJavaObject(
                Map.of("id", "profile-1", "scope", "SELECTED_ORGANIZATIONS"), UpdateInput.class);

        assertThat(input).isEqualTo(new UpdateInput("profile-1", "SELECTED_ORGANIZATIONS", null, null));
    }

    @Test
    void viewsDefaultMissingCountsAndOnlyExposeAnAssignedProfileIdOnDeviceDetails() {
        var mapper = new WindowsMdmProfileViewMapperImpl();
        var profile = WindowsMdmProfile.builder().id("w-profile").name("Camera settings").build();
        var row = new Row("w-fleet", null, "Camera settings", null, null, FAILED, null, null);

        var view = mapper.toProfile(profile, Map.of(FAILED, 2));
        var deviceState = mapper.toDeviceState(row);
        var deviceProfile = mapper.toDeviceProfile(row);

        assertThat(view.id()).isEqualTo("w-profile");
        assertThat(view.failed()).isEqualTo(2);
        assertThat(view.verified()).isZero();
        assertThat(view.verifying()).isZero();
        assertThat(view.pending()).isZero();
        assertThat(deviceState.profileId()).isEqualTo("w-fleet");
        assertThat(deviceProfile.profileId()).isNull();
        assertThat(deviceProfile.name()).isEqualTo("Camera settings");
        assertThat(deviceProfile.status()).isEqualTo(FAILED);
    }
}
