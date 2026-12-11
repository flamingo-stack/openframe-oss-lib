package com.openframe.api.service.mdm;

import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.CreateInput;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService.RuleInput;
import com.openframe.api.service.mdm.WindowsMdmProfileService.Create;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.graphql.relay.RelayIdCodec;
import org.mapstruct.BeanMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

import java.util.List;

import static com.openframe.graphql.relay.NodeType.ORGANIZATION;
import static com.openframe.graphql.relay.NodeType.TICKET_STATUS_DEFINITION;
import static com.openframe.graphql.relay.NodeType.USER;

/** Converts dashboard profile inputs into domain commands and rules. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedSourcePolicy = ReportingPolicy.ERROR, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface WindowsMdmProfileInputMapper {

    @BeanMapping(ignoreUnmappedSourceProperties = {"platform", "scope"})
    @Mapping(target = "organizationIds", qualifiedByName = "decodeOrganizationIds")
    @Mapping(target = "actorId", source = "actorId")
    Create toCreateCommand(CreateInput input, String actorId, @Context RelayIdCodec ids);

    @Mapping(target = "ticketStatusId", qualifiedByName = "decodeStatusId")
    @Mapping(target = "ticketAssigneeId", qualifiedByName = "decodeAssigneeId")
    MdmProfileIncidentRule toIncidentRule(RuleInput input, @Context RelayIdCodec ids);

    @Named("decodeOrganizationIds")
    default List<String> decodeOrganizationIds(List<String> organizationIds, @Context RelayIdCodec ids) {
        return ids.decodeAll(organizationIds, ORGANIZATION);
    }

    @Named("decodeStatusId")
    default String decodeStatusId(String statusId, @Context RelayIdCodec ids) {
        return ids.decode(statusId, TICKET_STATUS_DEFINITION);
    }

    @Named("decodeAssigneeId")
    default String decodeAssigneeId(String assigneeId, @Context RelayIdCodec ids) {
        return ids.decode(assigneeId, USER);
    }
}
