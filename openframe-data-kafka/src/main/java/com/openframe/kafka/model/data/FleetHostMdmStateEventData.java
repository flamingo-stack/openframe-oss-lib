package com.openframe.kafka.model.data;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonTypeName("FleetHostMdmStateEventData")
public class FleetHostMdmStateEventData {

    private String tenantId;
    private long fleetHostId;
    private Kind kind;
    private Boolean enrolled;
    private String mdmName;
    private Boolean server;
    private String editionId;
    private String enrollError;
    private Integer bitLockerConversionStatus;
    private Integer bitLockerProtectionStatus;
    private Instant lastCheckInAt;
    private boolean required;
    private String clientError;
    private Instant keyStoredAt;
    private String keyProtectorId;
    private Instant updatedAt;
    private boolean deleted;

    public enum Kind {
        HOST_MDM,
        DISK_ENCRYPTION
    }

    public static FleetHostMdmStateEventData of(HostMdmStateRow row, String tenantId) {
        return builder()
                .tenantId(tenantId)
                .fleetHostId(row.getFleetHostId())
                .kind(Kind.HOST_MDM)
                .enrolled(row.getEnrolled())
                .mdmName(row.getMdmName())
                .server(row.getServer())
                .editionId(row.getEditionId())
                .enrollError(row.getEnrollError())
                .bitLockerConversionStatus(row.getBitLockerConversionStatus())
                .bitLockerProtectionStatus(row.getBitLockerProtectionStatus())
                .lastCheckInAt(row.getLastCheckInAt())
                .updatedAt(row.getUpdatedAt())
                .build();
    }

    public static FleetHostMdmStateEventData of(HostDiskEncryptionRow row, String tenantId) {
        return builder()
                .tenantId(tenantId)
                .fleetHostId(row.getFleetHostId())
                .kind(Kind.DISK_ENCRYPTION)
                .required(row.isRequired())
                .clientError(row.getClientError())
                .keyStoredAt(row.getKeyStoredAt())
                .keyProtectorId(row.getKeyProtectorId())
                .updatedAt(row.getUpdatedAt())
                .deleted(row.isDeleted())
                .build();
    }
}
