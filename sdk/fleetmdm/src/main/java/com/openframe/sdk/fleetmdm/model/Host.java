package com.openframe.sdk.fleetmdm.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

import static com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY;
import static lombok.AccessLevel.NONE;

/**
 * Host model from Fleet MDM
 */
@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class Host {
    private Long id;
    private String hostname;
    private String uuid;

    @JsonProperty("mdm")
    @Setter(NONE)
    private Mdm mdm;

    @JsonProperty("osquery_host_id")
    private String osqueryHostId;

    private String platform;

    @JsonProperty("created_at")
    private String createdAt;

    @JsonProperty("updated_at")
    private String updatedAt;

    @JsonProperty("software_updated_at")
    private String softwareUpdatedAt;

    @JsonProperty("detail_updated_at")
    private String detailUpdatedAt;

    @JsonProperty("label_updated_at")
    private String labelUpdatedAt;

    @JsonProperty("policy_updated_at")
    private String policyUpdatedAt;

    @JsonProperty("last_enrolled_at")
    private String lastEnrolledAt;

    @JsonProperty("seen_time")
    private String seenTime;

    @JsonProperty("refetch_requested")
    private Boolean refetchRequested;

    @JsonProperty("osquery_version")
    private String osqueryVersion;

    @JsonProperty("orbit_version")
    private String orbitVersion;

    @JsonProperty("fleet_desktop_version")
    private String fleetDesktopVersion;

    @JsonProperty("scripts_enabled")
    private Boolean scriptsEnabled;

    @JsonProperty("os_version")
    private String osVersion;

    private List<FleetSoftware> software;

    private String build;

    @JsonProperty("platform_like")
    private String platformLike;

    @JsonProperty("code_name")
    private String codeName;

    private Long uptime;
    private Long memory;

    @JsonProperty("cpu_type")
    private String cpuType;

    @JsonProperty("cpu_subtype")
    private String cpuSubtype;

    @JsonProperty("cpu_brand")
    private String cpuBrand;

    @JsonProperty("cpu_physical_cores")
    private Integer cpuPhysicalCores;

    @JsonProperty("cpu_logical_cores")
    private Integer cpuLogicalCores;

    @JsonProperty("hardware_vendor")
    private String hardwareVendor;

    @JsonProperty("hardware_model")
    private String hardwareModel;

    @JsonProperty("hardware_version")
    private String hardwareVersion;

    @JsonProperty("hardware_serial")
    private String hardwareSerial;

    @JsonProperty("computer_name")
    private String computerName;

    @JsonProperty("public_ip")
    private String publicIp;

    @JsonProperty("primary_ip")
    private String primaryIp;

    @JsonProperty("primary_mac")
    private String primaryMac;

    @JsonProperty("distributed_interval")
    private Integer distributedInterval;

    @JsonProperty("config_tls_refresh")
    private Integer configTlsRefresh;

    @JsonProperty("logger_tls_period")
    private Integer loggerTlsPeriod;

    @JsonProperty("team_id")
    private Long teamId;

    @JsonProperty("pack_stats")
    private Object packStats;

    @JsonProperty("team_name")
    private String teamName;

    @JsonProperty("gigs_disk_space_available")
    private Double gigsDiskSpaceAvailable;

    @JsonProperty("percent_disk_space_available")
    private Double percentDiskSpaceAvailable;

    @JsonProperty("gigs_total_disk_space")
    private Double gigsTotalDiskSpace;

    @JsonProperty("refetch_critical_queries_until")
    private String refetchCriticalQueriesUntil;

    @JsonProperty("last_restarted_at")
    private String lastRestartedAt;

    private String status;

    @JsonProperty("display_text")
    private String displayText;

    @JsonProperty("display_name")
    private String displayName;

    @Override
    public String toString() {
        return "Host{" +
                "id=" + id +
                ", hostname='" + hostname + '\'' +
                ", uuid='" + uuid + '\'' +
                ", osqueryHostId='" + osqueryHostId + '\'' +
                ", platform='" + platform + '\'' +
                ", createdAt='" + createdAt + '\'' +
                ", updatedAt='" + updatedAt + '\'' +
                ", softwareUpdatedAt='" + softwareUpdatedAt + '\'' +
                ", detailUpdatedAt='" + detailUpdatedAt + '\'' +
                ", labelUpdatedAt='" + labelUpdatedAt + '\'' +
                ", policyUpdatedAt='" + policyUpdatedAt + '\'' +
                ", lastEnrolledAt='" + lastEnrolledAt + '\'' +
                ", seenTime='" + seenTime + '\'' +
                ", refetchRequested=" + refetchRequested +
                ", osqueryVersion='" + osqueryVersion + '\'' +
                ", orbitVersion='" + orbitVersion + '\'' +
                ", fleetDesktopVersion='" + fleetDesktopVersion + '\'' +
                ", scriptsEnabled=" + scriptsEnabled +
                ", osVersion='" + osVersion + '\'' +
                ", build='" + build + '\'' +
                ", platformLike='" + platformLike + '\'' +
                ", codeName='" + codeName + '\'' +
                ", uptime=" + uptime +
                ", memory=" + memory +
                ", cpuType='" + cpuType + '\'' +
                ", cpuSubtype='" + cpuSubtype + '\'' +
                ", cpuBrand='" + cpuBrand + '\'' +
                ", cpuPhysicalCores=" + cpuPhysicalCores +
                ", cpuLogicalCores=" + cpuLogicalCores +
                ", hardwareVendor='" + hardwareVendor + '\'' +
                ", hardwareModel='" + hardwareModel + '\'' +
                ", hardwareVersion='" + hardwareVersion + '\'' +
                ", hardwareSerial='" + hardwareSerial + '\'' +
                ", computerName='" + computerName + '\'' +
                ", publicIp='" + publicIp + '\'' +
                ", primaryIp='" + primaryIp + '\'' +
                ", primaryMac='" + primaryMac + '\'' +
                ", distributedInterval=" + distributedInterval +
                ", configTlsRefresh=" + configTlsRefresh +
                ", loggerTlsPeriod=" + loggerTlsPeriod +
                ", teamId=" + teamId +
                ", packStats=" + packStats +
                ", teamName='" + teamName + '\'' +
                ", gigsDiskSpaceAvailable=" + gigsDiskSpaceAvailable +
                ", percentDiskSpaceAvailable=" + percentDiskSpaceAvailable +
                ", gigsTotalDiskSpace=" + gigsTotalDiskSpace +
                ", refetchCriticalQueriesUntil='" + refetchCriticalQueriesUntil + '\'' +
                ", lastRestartedAt='" + lastRestartedAt + '\'' +
                ", status='" + status + '\'' +
                ", displayText='" + displayText + '\'' +
                ", displayName='" + displayName + '\'' +
                '}';
    }

    /** Reports how the PC is currently enrolled in device management. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Mdm(
            @JsonProperty(value = "connected_to_fleet", access = WRITE_ONLY) Boolean connectedToFleet,
            @JsonProperty(value = "enrollment_status", access = WRITE_ONLY) String enrollmentStatus,
            @JsonProperty(value = "name", access = WRITE_ONLY) String name
    ) {
    }
}
