package com.openframe.data.config;

import com.openframe.data.mongo.CustomerScopeBypass;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.repository.access.RoleIndexes;
import com.openframe.data.repository.knowledgebase.CustomKnowledgeBaseItemRepositoryImpl;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Duration;
import java.util.Optional;

@Slf4j
@Configuration
@CustomerScopeBypass("index maintenance at startup (collMod on a TTL index), no record is read or written")
public class MongoIndexConfig implements SmartLifecycle {

    /**
     * Partial-unique name index on {@code scripts}. Explicitly named so it
     * survives redeploys and can be dropped/recreated cleanly.
     */
    private static final String SCRIPTS_NAME_UNIQUE_INDEX = "scripts_tenant_name_notDeleted_unique";

    /**
     * Partial-unique name index on {@code script_schedules}. Same rationale as
     * {@link #SCRIPTS_NAME_UNIQUE_INDEX}: uniqueness ignores soft-deleted rows.
     */
    private static final String SCRIPT_SCHEDULES_NAME_UNIQUE_INDEX = "script_schedules_tenant_name_notDeleted_unique";

    @Autowired
    private MongoTemplate mongoTemplate;

    @Getter(onMethod_ = @Override)
    private volatile boolean running;

    /**
     * Phase 0: before the web server (phase {@code Integer.MAX_VALUE - 1}) takes traffic, but after the
     * context refresh, so a refresh alone needs no Mongo (the JVM AOT cache training run exits there).
     */
    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public void start() {
        // Every step is idempotent, so a primary step-down mid-way reruns them all.
        StepDownRetry.DEFAULT.run("Mongo indexes", this::initIndexes);
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    public void initIndexes() {
        // One service client per tenant: two would leave the tenant reading a secret the auth-server no longer accepts
        mongoTemplate.indexOps("tenant_service_clients")
            .ensureIndex(new Index().on("tenantId", Sort.Direction.ASC)
                                    .unique()
                                    .named("tenant_service_clients_tenant_unique"));

        mongoTemplate.indexOps(WindowsMdmProfile.class)
            .ensureIndex(new Index().on("tenantId", Sort.Direction.ASC)
                                    .on("nameKey", Sort.Direction.ASC)
                                    .unique()
                                    .named("windows_profiles_tenant_name_unique"));

        // Load-bearing: the (provider, subject) unique index IS the enforcement of the
        // one-SSO-account-one-user invariant (registration guards rely on it, and
        // findByProviderAndSubject assumes at most one match). Created explicitly here so a single
        // missing auto-index-creation config in a new environment cannot silently drop it. Shares
        // the EXACT name of the @CompoundIndex on SsoIdentity — same name + same keys + same
        // options makes the two idempotent (Mongo would reject a second name for these keys with
        // IndexOptionsConflict/85).
        mongoTemplate.indexOps("sso_identities")
            .ensureIndex(new Index().on("provider", Sort.Direction.ASC)
                                    .on("subject", Sort.Direction.ASC)
                                    .unique()
                                    .named("sso_identities_provider_subject_unique"));

        // Load-bearing: the access resolver reads at most one edited copy of each built-in role per tenant.
        RoleIndexes.ensure(mongoTemplate);

        // Every unknown refresh token ends in this lookup. Same name and options as the
        // @CompoundIndex on MongoOAuth2Authorization, so the two stay idempotent.
        mongoTemplate.indexOps("oauth2_authorizations")
            .ensureIndex(new Index().on("retiredRefreshTokens.value", Sort.Direction.ASC)
                                    .sparse()
                                    .named("oauth2_authorizations_retired_refresh_token"));

        // Every invitation accept is this lookup. Sparse: invitations sent before the token have no hash.
        mongoTemplate.indexOps("invitations")
            .ensureIndex(new Index().on("acceptTokenHash", Sort.Direction.ASC)
                                    .sparse()
                                    .named("invitations_accept_token_hash"));

        mongoTemplate.indexOps("application_events")
            .ensureIndex(new Index().on("userId", Sort.Direction.ASC)
                                  .on("timestamp", Sort.Direction.DESC));

        mongoTemplate.indexOps("application_events")
            .ensureIndex(new Index().on("type", Sort.Direction.ASC)
                                  .on("metadata.tags", Sort.Direction.ASC));

        createAgentTokenKeyIndexes();

        ensureTtlIndex(DeviceOsUpdateHistoryEntry.class, "device_os_update_history_ttl", "installedAt", DeviceOsUpdateHistoryEntry.RETENTION);
        // WARNING: only installed rows expire: a row still pending keeps its install time while the device waits
        // for a restart.
        Criteria installed = Criteria.where("status").is(OsUpdateOnDeviceStatus.INSTALLED.name());
        PartialIndexFilter installedOnly = PartialIndexFilter.of(installed);
        Index osUpdateOnDevicesTtl = new Index().on("installedAt", Sort.Direction.ASC)
                .expire(DeviceOsUpdateHistoryEntry.RETENTION)
                .named("os_update_devices_ttl")
                .partial(installedOnly);
        ensureTtlIndex(OsUpdateOnDevice.class, osUpdateOnDevicesTtl, "os_update_devices_ttl", DeviceOsUpdateHistoryEntry.RETENTION);
        ensureTtlIndex(OsUpdateStability.class, "os_update_stabilities_ttl", "closesAt", OsUpdateStability.RETENTION);

        // Drop stale 'name' unique index from tags collection (legacy schema)
        dropStaleIndex("tags", "name");

        // Drop legacy org-scoped indexes — tags are now tenant-wide and uniqueness is
        // enforced by {key, entityType} via 'key_entity_idx'.
        dropStaleIndex("tags", "key_org_idx");
        dropStaleIndex("tags", "key_org_entity_idx");

        dropStaleIndex("device_software", "tenant_title");
        dropStaleIndex("device_software", "tenant_vuln");
        dropStaleIndex("software", "installations_machine");

        // Scripts: name uniqueness IGNORES soft-deleted rows so a user can
        // reuse the name of a script they previously deleted — a PARTIAL unique
        // index scoped to the non-deleted statuses. The plain {tenantId, name}
        // index from @CompoundIndex on Script (auto-named "tenantId_1_name_1")
        // must NOT be dropped here: Spring recreates it at every boot, and on
        // the shared 'scripts' collection a drop aborts the build another pod
        // is running (IndexBuildAborted).
        //
        // NOTE: the filter is expressed as {status: {$in: [ACTIVE, ARCHIVED]}}
        // rather than {status: {$ne: DELETED}}. MongoDB partial indexes reject
        // $ne (it rewrites to an unsupported $not) — see error 67
        // "Expression not supported in partial index: $not". $in is supported
        // (MongoDB 6.3+; server is 7.x). Keep this list in sync with every
        // non-DELETED value of ScriptStatus.
        mongoTemplate.indexOps("scripts").ensureIndex(
                new Index().on("tenantId", Sort.Direction.ASC)
                        .on("name", Sort.Direction.ASC)
                        .unique()
                        .named(SCRIPTS_NAME_UNIQUE_INDEX)
                        .partial(PartialIndexFilter.of(Criteria.where("status")
                                .in(ScriptStatus.ACTIVE.name(), ScriptStatus.ARCHIVED.name()))));

        // Script schedules: same partial-unique name semantics as scripts —
        // (tenantId, name) unique, scoped to non-DELETED statuses so a deleted
        // schedule's name can be reused.
        mongoTemplate.indexOps("script_schedules").ensureIndex(
                new Index().on("tenantId", Sort.Direction.ASC)
                        .on("name", Sort.Direction.ASC)
                        .unique()
                        .named(SCRIPT_SCHEDULES_NAME_UNIQUE_INDEX)
                        .partial(PartialIndexFilter.of(Criteria.where("status")
                                .in(ScriptStatus.ACTIVE.name(), ScriptStatus.ARCHIVED.name()))));

        initKnowledgeBaseFolderIndexes();
    }

    /**
     * Knowledge base folders are listed by name under a collation (case-insensitive, digits by
     * value). A query that names a collation can use an index only if the index was built with the
     * same one — for the sort, and for the string equalities on tenantId/parentId/type in front of
     * it. So these two are created here, from the very constant the query uses, rather than by a
     * @CompoundIndex that would have to restate it. The first serves a level or a subtree, the
     * second the whole knowledge base.
     */
    private void initKnowledgeBaseFolderIndexes() {
        mongoTemplate.indexOps("knowledge_base_items").ensureIndex(
                new Index().on("tenantId", Sort.Direction.ASC)
                        .on("parentId", Sort.Direction.ASC)
                        .on("type", Sort.Direction.ASC)
                        .on("name", Sort.Direction.ASC)
                        .on("_id", Sort.Direction.DESC)
                        .named("knowledge_base_items_parent_type_name_collated")
                        .collation(CustomKnowledgeBaseItemRepositoryImpl.FOLDER_NAME_COLLATION));

        mongoTemplate.indexOps("knowledge_base_items").ensureIndex(
                new Index().on("tenantId", Sort.Direction.ASC)
                        .on("type", Sort.Direction.ASC)
                        .on("name", Sort.Direction.ASC)
                        .on("_id", Sort.Direction.DESC)
                        .named("knowledge_base_items_type_name_collated")
                        .collation(CustomKnowledgeBaseItemRepositoryImpl.FOLDER_NAME_COLLATION));
    }

    private void ensureTtlIndex(Class<?> documentClass, String indexName, String field, Duration retention) {
        Index ttlIndex = new Index().on(field, Sort.Direction.ASC).expire(retention).named(indexName);
        ensureTtlIndex(documentClass, ttlIndex, indexName, retention);
    }

    private void createAgentTokenKeyIndexes() {
        Criteria active = Criteria.where("active").is(true);
        PartialIndexFilter activeOnly = PartialIndexFilter.of(active);
        Index oneActiveKeyPerTenant = new Index().on("tenantId", Sort.Direction.ASC)
                .on("active", Sort.Direction.ASC)
                .unique()
                .partial(activeOnly)
                .named("agent_token_keys_tenant_active_unique");
        Index keyIdUniquePerTenant = new Index().on("tenantId", Sort.Direction.ASC)
                .on("keyId", Sort.Direction.ASC)
                .unique()
                .named("agent_token_keys_tenant_key_unique");
        IndexOperations indexes = mongoTemplate.indexOps("agent_token_keys");
        indexes.createIndex(oneActiveKeyPerTenant);
        indexes.createIndex(keyIdUniquePerTenant);
    }

    private void ensureTtlIndex(Class<?> documentClass, Index ttlIndex, String indexName, Duration retention) {
        Optional<IndexInfo> existingIndex = mongoTemplate.indexOps(documentClass).getIndexInfo().stream()
                .filter(indexInfo -> indexName.equals(indexInfo.getName()))
                .findFirst();
        if (existingIndex.isEmpty()) {
            mongoTemplate.indexOps(documentClass).createIndex(ttlIndex);
            return;
        }
        boolean retentionChanged = existingIndex.map(IndexInfo::getExpireAfter)
                .filter(expireAfter -> !expireAfter.equals(Optional.of(retention)))
                .isPresent();
        if (retentionChanged) {
            // createIndex with a new expireAfterSeconds fails with IndexOptionsConflict (85); collMod changes it in place.
            String collection = mongoTemplate.getCollectionName(documentClass);
            long expireAfterSeconds = retention.toSeconds();
            Document indexChange = new Document("name", indexName).append("expireAfterSeconds", expireAfterSeconds);
            Document collMod = new Document("collMod", collection).append("index", indexChange);
            mongoTemplate.getDb().runCommand(collMod);
            log.info("Changed the TTL of index '{}' on collection '{}' to {}", indexName, collection, retention);
        }
    }

    /**
     * Reads the index list before dropping. A dropIndex call asks for an exclusive lock on the collection even
     * when the index is already gone, and these collections are shared by every tenant: each service start
     * queued that lock and made transactions that hold the collection fail with LockTimeout.
     */
    private void dropStaleIndex(String collection, String indexName) {
        try {
            IndexOperations indexes = mongoTemplate.indexOps(collection);
            boolean present = indexes.getIndexInfo().stream()
                    .anyMatch(index -> indexName.equals(index.getName()));
            if (!present) {
                log.debug("Index '{}' not found on collection '{}', skipping", indexName, collection);
                return;
            }
            indexes.dropIndex(indexName);
            log.info("Dropped stale index '{}' from collection '{}'", indexName, collection);
        } catch (Exception e) {
            log.warn("Could not drop stale index '{}' from collection '{}'", indexName, collection, e);
        }
    }
}
