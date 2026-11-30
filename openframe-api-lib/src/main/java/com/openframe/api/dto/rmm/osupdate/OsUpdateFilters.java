package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateFilters {

    private List<OsUpdateFilterOption> classifications;
    private List<OsUpdateFilterOption> severities;
    private Integer filteredCount;
}
