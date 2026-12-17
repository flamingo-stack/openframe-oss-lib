package com.openframe.data.config;

import com.openframe.data.document.access.Role;
import com.openframe.data.document.agent.AgentTokenKey;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

import java.util.List;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MongoIndexConfigTest {

    @Mock(answer = Answers.RETURNS_DEEP_STUBS) private MongoTemplate mongoTemplate;

    @Captor private ArgumentCaptor<IndexDefinition> indexCaptor;

    @InjectMocks private MongoIndexConfig mongoIndexConfig;

    @Test
    void initIndexes_osUpdateHistory_ttlIndexOnTheInstallTimeWithTheRetentionOfTheDocument() {
        // setup
        Document expectedKeys = new Document("installedAt", 1);
        Document expectedOptions = new Document("name", "device_os_update_history_ttl")
                .append("expireAfterSeconds", DeviceOsUpdateHistoryEntry.RETENTION.toSeconds());

        // execution
        mongoIndexConfig.initIndexes();

        // verifications
        verify(mongoTemplate.indexOps(DeviceOsUpdateHistoryEntry.class)).createIndex(indexCaptor.capture());
        assertThat(indexCaptor.getValue().getIndexKeys()).isEqualTo(expectedKeys);
        assertThat(indexCaptor.getValue().getIndexOptions()).isEqualTo(expectedOptions);
    }

    @Test
    void initIndexes_osUpdateStability_ttlIndexOnTheWindowCloseWithTheRetentionOfTheDocument() {
        // setup
        Document expectedKeys = new Document("closesAt", 1);
        Document expectedOptions = new Document("name", "os_update_stabilities_ttl")
                .append("expireAfterSeconds", OsUpdateStability.RETENTION.toSeconds());

        // execution
        mongoIndexConfig.initIndexes();

        // verifications
        verify(mongoTemplate.indexOps(OsUpdateStability.class)).createIndex(indexCaptor.capture());
        assertThat(indexCaptor.getValue().getIndexKeys()).isEqualTo(expectedKeys);
        assertThat(indexCaptor.getValue().getIndexOptions()).isEqualTo(expectedOptions);
    }

    @Test
    void initIndexes_agentTokenKeys_oneActiveKeyPerTenantAndKeyIdsUniquePerTenant() {
        // setup
        Document activeOnly = new Document("active", true);
        Document oneActivePerTenantKeys = new Document("tenantId", 1).append("active", 1);
        Document oneActivePerTenantOptions = new Document("name", "agent_token_keys_tenant_active_unique")
                .append("unique", true)
                .append("partialFilterExpression", activeOnly);
        Document keyIdPerTenantKeys = new Document("tenantId", 1).append("keyId", 1);
        Document keyIdPerTenantOptions = new Document("name", "agent_token_keys_tenant_key_unique")
                .append("unique", true);

        // execution
        mongoIndexConfig.initIndexes();

        // verifications
        verify(mongoTemplate.indexOps("agent_token_keys"), times(2)).createIndex(indexCaptor.capture());
        assertThat(indexCaptor.getAllValues())
                .extracting(IndexDefinition::getIndexKeys, IndexDefinition::getIndexOptions)
                .containsExactlyInAnyOrder(
                        tuple(oneActivePerTenantKeys, oneActivePerTenantOptions),
                        tuple(keyIdPerTenantKeys, keyIdPerTenantOptions));
    }

    @Test
    void initIndexes_agentTokenKeys_sameIndexesAsTheDocumentDeclares() {
        // setup
        Iterable<? extends IndexDefinition> declared = declaredIndexesOf(AgentTokenKey.class);

        // execution
        mongoIndexConfig.initIndexes();

        // verifications
        verify(mongoTemplate.indexOps("agent_token_keys"), times(2)).createIndex(indexCaptor.capture());
        assertThat(indexCaptor.getAllValues())
                .extracting(IndexDefinition::getIndexKeys, IndexDefinition::getIndexOptions)
                .containsExactlyInAnyOrderElementsOf(keysAndOptionsOf(declared));
    }

    @Test
    void initIndexes_roles_sameIndexesAsTheDocumentDeclares() {
        // setup
        Iterable<? extends IndexDefinition> declared = declaredIndexesOf(Role.class);

        // execution
        mongoIndexConfig.initIndexes();

        // verifications
        verify(mongoTemplate.indexOps(Role.class), times(2)).createIndex(indexCaptor.capture());
        assertThat(indexCaptor.getAllValues())
                .extracting(IndexDefinition::getIndexKeys, IndexDefinition::getIndexOptions)
                .containsExactlyInAnyOrderElementsOf(keysAndOptionsOf(declared));
    }

    @Test
    void initIndexes_staleTagIndexIsGone_doesNotAskMongoToDropIt() {
        // setup
        List<IndexInfo> indexes = List.of(indexNamed("tenant_key_entity_idx"));
        when(mongoTemplate.indexOps("tags").getIndexInfo()).thenReturn(indexes);

        // execution
        mongoIndexConfig.initIndexes();

        // verifications
        verify(mongoTemplate.indexOps("tags"), never()).dropIndex(anyString());
    }

    @Test
    void initIndexes_staleTagIndexIsStillThere_dropsOnlyThatIndex() {
        // setup
        List<IndexInfo> indexes = List.of(indexNamed("tenant_key_entity_idx"), indexNamed("key_org_idx"));
        when(mongoTemplate.indexOps("tags").getIndexInfo()).thenReturn(indexes);

        // execution
        mongoIndexConfig.initIndexes();

        // verifications
        verify(mongoTemplate.indexOps("tags")).dropIndex("key_org_idx");
        verify(mongoTemplate.indexOps("tags"), never()).dropIndex("name");
        verify(mongoTemplate.indexOps("tags"), never()).dropIndex("key_org_entity_idx");
    }

    private static IndexInfo indexNamed(String name) {
        IndexInfo index = mock(IndexInfo.class);
        when(index.getName()).thenReturn(name);
        return index;
    }

    /** The indexes the document's annotations declare, as Spring Data would create them. */
    private static Iterable<? extends IndexDefinition> declaredIndexesOf(Class<?> document) {
        MongoCustomConversions conversions = new MongoCustomConversions(List.of());
        MongoMappingContext mappingContext = new MongoMappingContext();
        mappingContext.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        return new MongoPersistentEntityIndexResolver(mappingContext).resolveIndexFor(document);
    }

    private static List<Tuple> keysAndOptionsOf(Iterable<? extends IndexDefinition> indexes) {
        return StreamSupport.stream(indexes.spliterator(), false)
                .map(index -> tuple(index.getIndexKeys(), index.getIndexOptions()))
                .toList();
    }
}
