package com.openframe.api.service.mdm;

import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceState;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.Profile;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.Row;
import org.mapstruct.BeanMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

import java.util.Map;

/** Projects stored profile and device information for the dashboard and Mingo. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, imports = WindowsProfileStatus.class,
        unmappedSourcePolicy = ReportingPolicy.ERROR, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface WindowsMdmProfileViewMapper {

    @BeanMapping(ignoreUnmappedSourceProperties = {"tenantId", "nameKey", "automaticTicketEnabledAt", "state", "leaseOwner", "leaseUntil",
            "assignmentGeneration", "pendingAssignment"})
    @Mapping(target = "verified", expression = "java(counts.getOrDefault(WindowsProfileStatus.VERIFIED, 0))")
    @Mapping(target = "verifying", expression = "java(counts.getOrDefault(WindowsProfileStatus.VERIFYING, 0))")
    @Mapping(target = "pending", expression = "java(counts.getOrDefault(WindowsProfileStatus.PENDING, 0))")
    @Mapping(target = "failed", expression = "java(counts.getOrDefault(WindowsProfileStatus.FAILED, 0))")
    Profile toProfile(WindowsMdmProfile profile, @Context Map<WindowsProfileStatus, Integer> counts);

    @BeanMapping(ignoreUnmappedSourceProperties = {"exposedProfileId", "profileName", "machineId"})
    @Mapping(target = "profileId", source = "profileUuid")
    DeviceState toDeviceState(Row row);

    @BeanMapping(ignoreUnmappedSourceProperties = {"profileUuid", "machine"})
    @Mapping(target = "profileId", source = "exposedProfileId")
    @Mapping(target = "name", source = "profileName")
    DeviceProfile toDeviceProfile(Row row);
}
