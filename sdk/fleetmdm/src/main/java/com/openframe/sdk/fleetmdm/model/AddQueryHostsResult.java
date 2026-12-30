package com.openframe.sdk.fleetmdm.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Outcome of assigning hosts to a query with unknown hosts skipped.
 *
 * @param added          newly assigned hosts; hosts that were already assigned are not counted
 * @param unknownHostIds requested hosts Fleet does not know in this tenant, empty when it knows them all
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AddQueryHostsResult(
        @JsonProperty("added") long added,
        @JsonProperty("unknown_host_ids") List<Long> unknownHostIds
) {
    public AddQueryHostsResult {
        unknownHostIds = unknownHostIds == null ? List.of() : List.copyOf(unknownHostIds);
    }
}
