package com.openframe.data.repository.installer;

import com.mongodb.client.result.UpdateResult;
import com.openframe.data.document.installer.InstallCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;

@RequiredArgsConstructor
public class CustomInstallCodeRepositoryImpl implements CustomInstallCodeRepository {

    private static final String ID = "_id";
    private static final String LAST_USED_AT = "lastUsedAt";
    private static final String ENROLLED_COUNT = "enrolledCount";
    private static final String ORGANIZATION_ID = "organizationId";
    private static final String REVOKED_AT = "revokedAt";

    private final MongoTemplate mongoTemplate;

    @Override
    public void markUsed(String codeId, Instant usedAt) {
        Query byId = byId(codeId);
        Update lastUsed = new Update().set(LAST_USED_AT, usedAt);
        mongoTemplate.updateFirst(byId, lastUsed, InstallCode.class);
    }

    @Override
    public void countEnrolment(String codeId) {
        Query byId = byId(codeId);
        Update oneMore = new Update().inc(ENROLLED_COUNT, 1);
        mongoTemplate.updateFirst(byId, oneMore, InstallCode.class);
    }

    @Override
    public long revokeAll(String organizationId, Instant revokedAt) {
        Query active = activeOf(organizationId);
        Update revoked = new Update().set(REVOKED_AT, revokedAt);
        UpdateResult result = mongoTemplate.updateMulti(active, revoked, InstallCode.class);
        return result.getModifiedCount();
    }

    @Override
    public long countActive(String organizationId) {
        Query active = activeOf(organizationId);
        return mongoTemplate.count(active, InstallCode.class);
    }

    private static Query activeOf(String organizationId) {
        Criteria notRevoked = Criteria.where(ORGANIZATION_ID).is(organizationId).and(REVOKED_AT).is(null);
        return Query.query(notRevoked);
    }

    private static Query byId(String codeId) {
        return Query.query(Criteria.where(ID).is(codeId));
    }
}
