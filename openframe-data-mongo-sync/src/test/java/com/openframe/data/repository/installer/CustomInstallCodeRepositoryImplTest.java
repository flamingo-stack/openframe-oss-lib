package com.openframe.data.repository.installer;

import com.openframe.data.document.installer.InstallCode;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class CustomInstallCodeRepositoryImplTest {

    private static final String CODE_ID = "code-1";
    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    @Mock
    private MongoTemplate mongoTemplate;

    @Captor
    private ArgumentCaptor<Query> queryCaptor;
    @Captor
    private ArgumentCaptor<UpdateDefinition> updateCaptor;

    @InjectMocks
    private CustomInstallCodeRepositoryImpl repository;

    @Test
    void markUsed_codeId_setsOnlyLastUsedAtOfThatCode() {
        // setup

        // execution
        repository.markUsed(CODE_ID, NOW);

        // verifications
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(InstallCode.class));
        assertThat(queryCaptor.getValue().getQueryObject()).isEqualTo(new Document("_id", CODE_ID));
        assertThat(updateCaptor.getValue().getUpdateObject())
                .isEqualTo(new Document("$set", new Document("lastUsedAt", NOW)));
    }

    @Test
    void countEnrolment_codeId_raisesEnrolledCountOfThatCodeByOne() {
        // setup

        // execution
        repository.countEnrolment(CODE_ID);

        // verifications
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(InstallCode.class));
        assertThat(queryCaptor.getValue().getQueryObject()).isEqualTo(new Document("_id", CODE_ID));
        assertThat(updateCaptor.getValue().getUpdateObject())
                .isEqualTo(new Document("$inc", new Document("enrolledCount", 1)));
    }
}
