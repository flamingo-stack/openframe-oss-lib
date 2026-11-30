package com.openframe.data.repository.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdate;

import java.time.Instant;
import java.util.List;

public interface CustomOsUpdateRepository {

    // Updates that have no value in the sort field come last, whatever the direction.
    List<OsUpdate> findPage(String tenantId, OsUpdateFilter filter, OsUpdateSort sort, String cursor, int limit);

    String encodeCursor(OsUpdate osUpdate, OsUpdateSort sort);

    boolean isSortableField(String field);

    OsUpdateSort getDefaultSort();

    long count(String tenantId, OsUpdateFilter filter);

    // The updates of the filter without its classifications, by classification.
    List<OsUpdateOptionCount> countByClassification(String tenantId, OsUpdateFilter filter);

    // The updates of the filter without its severities, by severity.
    List<OsUpdateOptionCount> countBySeverity(String tenantId, OsUpdateFilter filter);

    // Never enriched or enriched before the given time, by id ascending; afterId null = from the first.
    List<OsUpdate> findEnrichedBefore(String tenantId, Instant enrichedBefore, String afterId, int limit);
}
