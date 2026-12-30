package com.openframe.stream.model.fleet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class FleetSoftwareRow {

    @JsonProperty("id")
    private Long id;

    @JsonProperty("title_id")
    private Long titleId;

    @JsonProperty("name")
    private String name;

    @JsonProperty("version")
    private String version;

    @JsonProperty("source")
    private String source;

    @JsonProperty("vendor")
    private String vendor;

    @JsonProperty("release")
    private String release;

    @JsonProperty("arch")
    private String arch;

    @JsonProperty("bundle_identifier")
    private String bundleIdentifier;

    @JsonProperty("extension_id")
    private String extensionId;

    @JsonProperty("extension_for")
    private String extensionFor;

    @JsonProperty("application_id")
    private String applicationId;

    @JsonProperty("upgrade_code")
    private String upgradeCode;
}
