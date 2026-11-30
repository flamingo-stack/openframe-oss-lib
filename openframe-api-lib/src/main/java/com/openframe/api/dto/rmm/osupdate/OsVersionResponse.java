package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.time.LocalDate;
import java.util.List;

@Value
@Builder
public class OsVersionResponse {

    private String osVersion;
    int deviceCount;
    // The product names of the counted devices, the one most devices run first.
    List<String> osProductNames;
    // Null = no latest security build is stored for the version.
    private Integer devicesBehindCount;
    private String currentBuild;
    // Home and Pro editions.
    private LocalDate endOfSupportAt;
    private Boolean supportEnded;
    // Enterprise and Education editions.
    private LocalDate enterpriseEndOfSupportAt;
    private Boolean enterpriseSupportEnded;
    private String cursor;
}
