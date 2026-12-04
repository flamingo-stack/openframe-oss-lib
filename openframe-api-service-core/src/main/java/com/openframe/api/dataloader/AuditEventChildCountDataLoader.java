package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.service.AuditEventQueryService;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

@DgsDataLoader(name = AuditEventChildCountDataLoader.NAME)
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventChildCountDataLoader implements BatchLoader<String, Integer> {

    public static final String NAME = "auditEventChildCountDataLoader";

    private final AuditEventQueryService auditEventQueryService;

    @Override
    public CompletionStage<List<Integer>> load(List<String> eventIds) {
        Map<String, Integer> counts = auditEventQueryService.countChildren(eventIds);
        List<Integer> countsInOrder = eventIds.stream().map(id -> counts.getOrDefault(id, 0)).toList();
        return CompletableFuture.completedFuture(countsInOrder);
    }
}
