package com.openframe.sdk.fleetmdm.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class HostMdm {

    public static final String ENROLLMENT_STATUS_PENDING = "Pending";
    private static final String ENROLLMENT_STATUS_ON_PREFIX = "On";

    @JsonProperty("enrollment_status")
    private String enrollmentStatus;

    @JsonProperty("server_url")
    private String serverUrl;

    private String name;

    @JsonProperty("connected_to_fleet")
    private Boolean connectedToFleet;

    public boolean isEnrolled() {
        return enrollmentStatus != null && enrollmentStatus.startsWith(ENROLLMENT_STATUS_ON_PREFIX);
    }

    public boolean isPending() {
        return ENROLLMENT_STATUS_PENDING.equals(enrollmentStatus);
    }

    public boolean isConnectedToFleet() {
        return Boolean.TRUE.equals(connectedToFleet);
    }
}
