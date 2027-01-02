package com.openframe.data.repository.oauth;

import com.mongodb.client.result.UpdateResult;
import com.openframe.data.document.oauth.MongoOAuth2Authorization;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

@RequiredArgsConstructor
public class CustomMongoOAuth2AuthorizationRepositoryImpl implements CustomMongoOAuth2AuthorizationRepository {

    private static final String ID_FIELD = "_id";
    private static final String REFRESH_TOKEN_FIELD = "refreshTokenValue";

    private final MongoTemplate mongoTemplate;

    @Override
    public boolean replaceIfRefreshTokenIs(String storedRefreshToken, MongoOAuth2Authorization replacement) {
        String id = replacement.getId();
        Criteria unchangedRow = Criteria.where(ID_FIELD).is(id).and(REFRESH_TOKEN_FIELD).is(storedRefreshToken);
        Query query = new Query(unchangedRow);
        UpdateResult result = mongoTemplate.replace(query, replacement);
        return result.getMatchedCount() > 0;
    }
}
