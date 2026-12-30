package com.openframe.stream.model.fleet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class FleetSoftwareTitleRow {

    @JsonProperty("id")
    private Long id;

    @JsonProperty("name")
    private String name;

    @JsonProperty("source")
    private String source;

    @JsonProperty("extension_for")
    private String extensionFor;

    @JsonProperty("bundle_identifier")
    private String bundleIdentifier;

    @JsonProperty("application_id")
    private String applicationId;

    @JsonProperty("upgrade_code")
    private String upgradeCode;

    @JsonProperty("is_kernel")
    private Boolean kernel;
}
