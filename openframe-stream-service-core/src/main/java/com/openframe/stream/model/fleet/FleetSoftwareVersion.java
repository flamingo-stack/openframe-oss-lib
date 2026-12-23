package com.openframe.stream.model.fleet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@Document(collection = "fleet_software")
public class FleetSoftwareVersion {

    @Id
    @JsonProperty("id")
    private Long id;

    @JsonProperty("title_id")
    private Long titleId;

    @JsonProperty("version")
    private String version;

    @JsonProperty("vendor")
    private String vendor;
}
