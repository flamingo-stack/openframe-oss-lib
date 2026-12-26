package com.openframe.data.repository.rmm;

import com.openframe.data.document.rmm.software.SoftwareActionResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationUpdate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.List;

@Slf4j
@Repository
@RequiredArgsConstructor
public class CustomSoftwareActionResultRepositoryImpl implements CustomSoftwareActionResultRepository {

    private final MongoTemplate mongoTemplate;

    @Override
    public void addMachines(SoftwareActionResult onInsert, Collection<String> machineIds,
                            Collection<String> organizationIds) {
        Query query = Query.query(Criteria.where("_id").is(onInsert.getId()).and("tenantId").is(onInsert.getTenantId()));
        AggregationUpdate update = AggregationUpdate.from(List.of(
                set(keptFields(onInsert)
                        .append("machineIds", union("$machineIds", machineIds))
                        .append("organizationIds", union("$organizationIds", organizationIds))),
                set(new Document("totalMachineCount", new Document("$size", "$machineIds")))));
        try {
            mongoTemplate.upsert(query, update, SoftwareActionResult.class);
        } catch (DuplicateKeyException concurrentInsert) {
            log.debug("Software action {} was inserted concurrently; adding its devices again", onInsert.getId());
            mongoTemplate.upsert(query, update, SoftwareActionResult.class);
        }
    }

    private static Document keptFields(SoftwareActionResult run) {
        Document fields = new Document();
        keep(fields, "executionId", run.getExecutionId());
        keep(fields, "action", run.getAction() == null ? null : run.getAction().name());
        keep(fields, "kind", run.getKind() == null ? null : run.getKind().name());
        keep(fields, "packageManager", run.getPackageManager() == null ? null : run.getPackageManager().name());
        keep(fields, "packageName", run.getPackageName());
        keep(fields, "status", run.getStatus() == null ? null : run.getStatus().name());
        keep(fields, "mode", run.getMode() == null ? null : run.getMode().name());
        keep(fields, "scheduleId", run.getScheduleId());
        keep(fields, "scheduledAt", date(run.getScheduledAt()));
        keep(fields, "initiatedBy", run.getInitiatedBy());
        keep(fields, "createdAt", date(run.getCreatedAt()));
        return fields;
    }

    private static void keep(Document fields, String field, Object insertValue) {
        if (insertValue != null) {
            fields.append(field, new Document("$ifNull", Arrays.asList("$" + field, insertValue)));
        }
    }

    private static Document union(String field, Collection<String> added) {
        return new Document("$setUnion", Arrays.asList(
                new Document("$ifNull", Arrays.asList(field, List.of())), new ArrayList<>(added)));
    }

    private static AggregationOperation set(Document fields) {
        return context -> new Document("$set", fields);
    }

    private static Date date(Instant instant) {
        return instant == null ? null : Date.from(instant);
    }
}
