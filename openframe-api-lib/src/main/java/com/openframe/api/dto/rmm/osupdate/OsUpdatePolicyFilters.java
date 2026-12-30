package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class OsUpdatePolicyFilters {

    List<OsUpdateFilterOption> osProductTypes;
    Integer withoutOsProductTypeCount;
    List<OsUpdateFilterOption> organizationIds;
    Integer filteredCount;
}
