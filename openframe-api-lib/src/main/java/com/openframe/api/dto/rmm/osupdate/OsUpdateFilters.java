package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class OsUpdateFilters {

    List<OsUpdateFilterOption> classifications;
    List<OsUpdateFilterOption> severities;
    Integer filteredCount;
}
