package com.openframe.core.choco;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class ChocoFeedCatalog {

    private List<Package> packages = List.of();

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Package {

        private String id;
        private String version;
        private String reason;
        private String sha256;
        @JsonProperty("winget_id")
        private String wingetId;
    }
}
