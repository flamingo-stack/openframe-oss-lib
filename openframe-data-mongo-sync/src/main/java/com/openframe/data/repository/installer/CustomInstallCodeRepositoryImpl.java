package com.openframe.data.repository.installer;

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

    private static Query byId(String codeId) {
        return Query.query(Criteria.where(ID).is(codeId));
    }
}
