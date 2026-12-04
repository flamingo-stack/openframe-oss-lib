package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import org.mapstruct.BeanMapping;
import org.mapstruct.Condition;
import org.mapstruct.InheritConfiguration;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;
import org.mapstruct.NullValuePropertyMappingStrategy;
import org.mapstruct.ReportingPolicy;

import static org.springframework.util.StringUtils.hasText;

/** Copies Fleet event metadata into the stored status for a Windows profile. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedSourcePolicy = ReportingPolicy.ERROR, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface WindowsProfileStatusProjectionMapper {

    @InheritConfiguration(name = "updateProjectionMetadata")
    @BeanMapping(ignoreUnmappedSourceProperties = {"kind", "status", "detail"})
    @Mapping(target = "id", expression = "java(update.projectionId())")
    @Mapping(target = "tenantId", source = "update.tenantId")
    @Mapping(target = "profileUuid", source = "update.profileUuid")
    @Mapping(target = "fleetHostId", source = "update.fleetHostId")
    WindowsProfileDeviceStatus toNewProjection(WindowsProfileStatusUpdate update, String machineId);

    @BeanMapping(ignoreUnmappedSourceProperties = {"tenantId", "profileUuid", "fleetHostId", "kind", "status", "detail"})
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "tenantId", ignore = true)
    @Mapping(target = "profileUuid", ignore = true)
    @Mapping(target = "fleetHostId", ignore = true)
    @Mapping(target = "profileName", conditionQualifiedByName = "hasProfileName",
            nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "machineId", source = "machineId",
            nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.SET_TO_NULL)
    @Mapping(target = "updatedAt", source = "update.occurredAt")
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "detail", ignore = true)
    @Mapping(target = "removed", ignore = true)
    @Mapping(target = "failureCycleId", ignore = true)
    @Mapping(target = "unlinkedFailureAt", ignore = true)
    void updateProjectionMetadata(WindowsProfileStatusUpdate update, String machineId,
                                  @MappingTarget WindowsProfileDeviceStatus projection);

    @Condition
    @Named("hasProfileName")
    default boolean hasProfileName(String profileName) {
        return hasText(profileName);
    }
}
