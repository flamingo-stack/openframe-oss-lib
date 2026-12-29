package com.openframe.data.repository.oauth;

import com.openframe.data.document.oauth.MongoOAuth2Authorization;

public interface CustomMongoOAuth2AuthorizationRepository {

    boolean replaceIfRefreshTokenIs(String storedRefreshToken, MongoOAuth2Authorization replacement);
}
