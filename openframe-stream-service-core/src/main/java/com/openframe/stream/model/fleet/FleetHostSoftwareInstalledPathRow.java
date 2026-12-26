package com.openframe.stream.model.fleet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class FleetHostSoftwareInstalledPathRow {

    private Long id;

    @JsonProperty("host_id")
    private Long hostId;

    @JsonProperty("software_id")
    private Long softwareId;

    @JsonProperty("installed_path")
    private String installedPath;
}
