package com.openframe.data.repository.fleet.software;

import com.openframe.data.document.fleet.software.FleetHostSoftwareWindowsDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Map;

/** Writes the copies of Fleet's software tables. They are not tenant scoped: Fleet's rows carry no tenant. */
@Repository
@RequiredArgsConstructor
public class FleetSoftwareMirrorRepository {

    private static final String ID = "_id";

    private final MongoTemplate mongoTemplate;

    /** Saves and deletes rows of one table in a single bulk write. An id must not be in both arguments. */
    public <T> void write(Class<T> type, Map<?, T> savedById, Collection<?> deletedIds) {
        if (savedById.isEmpty() && deletedIds.isEmpty()) {
            return;
        }
        BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, type);
        FindAndReplaceOptions upsert = FindAndReplaceOptions.options().upsert();
        savedById.forEach((id, row) -> bulk.replaceOne(Query.query(Criteria.where(ID).is(id)), row, upsert));
        if (!deletedIds.isEmpty()) {
            bulk.remove(Query.query(Criteria.where(ID).in(deletedIds)));
        }
        bulk.execute();
    }

    public void deleteWindowsDetailsOf(Collection<Long> softwareIds) {
        Criteria ofSoftware = Criteria.where(FleetHostSoftwareWindowsDetails.SOFTWARE_ID).in(softwareIds);
        mongoTemplate.remove(Query.query(ofSoftware), FleetHostSoftwareWindowsDetails.class);
    }
}
