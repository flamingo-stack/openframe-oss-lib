package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateFilterInput {

    private OsPlatform platform;
    private List<OsUpdateClassification> classifications;
    private List<OsUpdateSeverityFilter> severities;
    private String search;
    private List<String> organizationIds;
}
