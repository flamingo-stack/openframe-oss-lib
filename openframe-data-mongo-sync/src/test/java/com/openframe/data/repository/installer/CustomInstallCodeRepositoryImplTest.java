package com.openframe.data.repository.installer;

import com.mongodb.client.result.UpdateResult;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomInstallCodeRepositoryImplTest {

    private static final String CODE_ID = "code-1";
    private static final String ORGANIZATION_ID = "org-1";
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

    @Test
    void revokeAll_organization_setsRevokedAtOnlyOnItsCodesNotYetRevoked() {
        // setup
        when(mongoTemplate.updateMulti(any(Query.class), any(UpdateDefinition.class), eq(InstallCode.class)))
                .thenReturn(UpdateResult.acknowledged(3, 2L, null));

        // execution
        repository.revokeAll(ORGANIZATION_ID, NOW);

        // verifications
        verify(mongoTemplate).updateMulti(queryCaptor.capture(), updateCaptor.capture(), eq(InstallCode.class));
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("organizationId", ORGANIZATION_ID).append("revokedAt", null));
        assertThat(updateCaptor.getValue().getUpdateObject())
                .isEqualTo(new Document("$set", new Document("revokedAt", NOW)));
    }

    @Test
    void revokeAll_codesChanged_returnsHowManyWereRevoked() {
        // setup
        when(mongoTemplate.updateMulti(any(Query.class), any(UpdateDefinition.class), eq(InstallCode.class)))
                .thenReturn(UpdateResult.acknowledged(3, 2L, null));

        // execution
        long revoked = repository.revokeAll(ORGANIZATION_ID, NOW);

        // verifications
        assertThat(revoked).isEqualTo(2L);
    }

    @Test
    void countActive_organization_countsItsCodesNotRevoked() {
        // setup
        when(mongoTemplate.count(any(Query.class), eq(InstallCode.class))).thenReturn(4L);

        // execution
        long count = repository.countActive(ORGANIZATION_ID);

        // verifications
        verify(mongoTemplate).count(queryCaptor.capture(), eq(InstallCode.class));
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("organizationId", ORGANIZATION_ID).append("revokedAt", null));
        assertThat(count).isEqualTo(4L);
    }
}
