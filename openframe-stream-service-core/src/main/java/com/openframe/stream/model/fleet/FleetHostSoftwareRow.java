package com.openframe.stream.model.fleet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class FleetHostSoftwareRow {

    @JsonProperty("host_id")
    private Long hostId;

    @JsonProperty("software_id")
    private Long softwareId;
}
