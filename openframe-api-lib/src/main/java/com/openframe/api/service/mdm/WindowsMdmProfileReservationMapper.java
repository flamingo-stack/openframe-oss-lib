package com.openframe.api.service.mdm;

import com.openframe.api.service.mdm.WindowsMdmProfileService.Create;
import com.openframe.api.service.mdm.WindowsMdmProfileService.CreateState;
import com.openframe.data.document.device.mdm.WindowsMdmProfile.WindowsMdmProfileBuilder;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.MappingTarget;
import org.mapstruct.ReportingPolicy;

/** Copies validated profile content into a new reservation. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedSourcePolicy = ReportingPolicy.ERROR, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface WindowsMdmProfileReservationMapper {

    @BeanMapping(ignoreUnmappedSourceProperties = {"name", "organizationIds", "incidentRule"})
    @Mapping(target = "name", source = "validated.name")
    @Mapping(target = "organizationIds", source = "validated.organizationIds")
    @Mapping(target = "incidentRule", source = "validated.incidentRule")
    @Mapping(target = "createdBy", source = "command.actorId")
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "nameKey", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "automaticTicketEnabledAt", ignore = true)
    @Mapping(target = "state", ignore = true)
    @Mapping(target = "leaseOwner", ignore = true)
    @Mapping(target = "leaseUntil", ignore = true)
    @Mapping(target = "assignmentGeneration", ignore = true)
    @Mapping(target = "pendingAssignment", ignore = true)
    void copyReservationFields(Create command, CreateState validated, @MappingTarget WindowsMdmProfileBuilder reservation);
}
