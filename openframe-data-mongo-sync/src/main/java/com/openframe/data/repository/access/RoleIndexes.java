package com.openframe.data.repository.access;

import com.openframe.data.document.access.Role;
import lombok.experimental.UtilityClass;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Collation;

/**
 * Creates the unique indexes on {@code roles} explicitly, so a plane without {@code auto-index-creation} still
 * has them. The resolver reads at most one edited copy of each built-in role, and this index is what keeps it
 * at one. Same names, keys and options as the {@code @CompoundIndex} on {@link Role}, so the two are idempotent.
 */
@UtilityClass
public class RoleIndexes {

    /** Creates both indexes, or does nothing when they already exist. */
    public static void ensure(MongoTemplate mongoTemplate) {
        IndexOperations roles = mongoTemplate.indexOps(Role.class);
        roles.createIndex(new Index()
                .on("tenantId", Sort.Direction.ASC)
                .on("name", Sort.Direction.ASC)
                .unique()
                .collation(Collation.from(Document.parse(Role.NAME_COLLATION)))
                .named(Role.TENANT_NAME_INDEX));
        roles.createIndex(new Index()
                .on("tenantId", Sort.Direction.ASC)
                .on("overrides", Sort.Direction.ASC)
                .unique()
                .partial(PartialIndexFilter.of(Document.parse(Role.OVERRIDES_SET)))
                .named(Role.TENANT_OVERRIDES_INDEX));
    }
}
