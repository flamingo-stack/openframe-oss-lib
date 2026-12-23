package com.openframe.stream.model.fleet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class FleetHostSoftwareRow {

    @JsonProperty("host_id")
    private Long hostId;

    @JsonProperty("software_id")
    private Long softwareId;

    @JsonProperty("arp_key")
    private String arpKey;

    @JsonProperty("package_family_name")
    private String packageFamilyName;

    @JsonProperty("system_component")
    private Boolean systemComponent;

    @JsonProperty("installer_type")
    private String installerType;

    @JsonProperty("install_scope")
    private String installScope;

    @JsonProperty("install_arch")
    private String installArch;

    @JsonProperty("winget_id")
    private String wingetId;
}
