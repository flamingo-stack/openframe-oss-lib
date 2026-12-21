package com.openframe.data.repository.rmm.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class CustomDeviceSoftwareRepositoryImpl implements CustomDeviceSoftwareRepository {

    private static final String ID = "_id";

    private final MongoTemplate mongoTemplate;

    @Override
    public void upsertByTitle(List<DeviceSoftware> rows) {
        if (rows.isEmpty()) {
            return;
        }
        BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, DeviceSoftware.class);
        FindAndReplaceOptions upsert = FindAndReplaceOptions.options().upsert();
        for (DeviceSoftware row : rows) {
            Query key = keyOf(row);
            Document replacement = replacementOf(row);
            bulk.replaceOne(key, replacement, upsert);
        }
        bulk.execute();
    }

    private static Query keyOf(DeviceSoftware row) {
        Criteria key = Criteria.where("tenantId").is(row.getTenantId())
                .and("machineId").is(row.getMachineId())
                .and("softwareTitleId").is(row.getSoftwareTitleId());
        return Query.query(key);
    }

    private Document replacementOf(DeviceSoftware row) {
        Document replacement = new Document();
        mongoTemplate.getConverter().write(row, replacement);
        replacement.remove(ID);
        return replacement;
    }
}
