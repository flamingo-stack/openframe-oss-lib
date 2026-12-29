package com.openframe.api.dataloader;

import com.netflix.graphql.dgs.DgsDataLoader;
import com.openframe.api.service.AuditEventQueryService;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

@DgsDataLoader(name = AuditEventHasFailuresDataLoader.NAME)
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditEventHasFailuresDataLoader implements BatchLoader<String, Boolean> {

    public static final String NAME = "auditEventHasFailuresDataLoader";

    private final AuditEventQueryService auditEventQueryService;

    @Override
    public CompletionStage<List<Boolean>> load(List<String> eventIds) {
        Set<String> withFailedDescendants = auditEventQueryService.findEventsWithFailedDescendants(eventIds);
        List<Boolean> flagsInOrder = eventIds.stream().map(withFailedDescendants::contains).toList();
        return CompletableFuture.completedFuture(flagsInOrder);
    }
}
