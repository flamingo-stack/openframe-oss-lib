package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import lombok.Builder;
import lombok.Value;

import java.util.Collection;
import java.util.List;

@Value
@Builder(toBuilder = true)
public class OsUpdateFilter {

    public static final OsUpdateFilter NONE = OsUpdateFilter.builder().build();

    OsPlatform platform;
    List<OsUpdateClassification> classifications;
    List<OsUpdateSeverity> severities;
    // true = the updates the vendor gave no severity match too.
    boolean withoutSeverity;
    String search;
    // null = every update; empty = none
    Collection<String> osUpdateIds;
}
