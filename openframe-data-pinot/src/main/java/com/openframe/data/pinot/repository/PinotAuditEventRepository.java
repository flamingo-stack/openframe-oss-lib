package com.openframe.data.pinot.repository;

import com.openframe.data.pinot.model.AuditEventCountColumn;
import com.openframe.data.pinot.model.AuditEventProjection;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventResultCounts;
import com.openframe.data.repository.cursor.KeysetCursor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface PinotAuditEventRepository {

    List<AuditEventProjection> findEvents(AuditEventQueryFilter filter, String sortDirection, KeysetCursor position,
                                          int limit);

    List<AuditEventProjection> findEventsByIds(String tenantId, List<String> ids, Instant from);

    List<AuditEventProjection> findDeviceResults(AuditEventQueryFilter filter);

    int countEvents(AuditEventQueryFilter filter);

    Map<String, Integer> countEventsBy(AuditEventCountColumn column, AuditEventQueryFilter filter);

    /**
     * Counts how many times each status change happened. For example, 5 tickets went from open to resolved, and 2 went
     * from resolved back to open.
     * <p>
     * Example of the result:
     * <pre>
     * "ticket.status.change: MY_CUSTOM_STATUS to RESOLVED" = 1
     * "device.status.change: MANAGED to DELETED" = 3
     * </pre>
     */
    Map<String, Integer> countStatusChanges(AuditEventQueryFilter filter);

    AuditEventResultCounts countResultsByOutcome(AuditEventQueryFilter filter);

    Set<String> findDevicesWithResult(AuditEventQueryFilter filter);
}
