package com.openframe.data.config;

import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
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
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexInfo;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

}
