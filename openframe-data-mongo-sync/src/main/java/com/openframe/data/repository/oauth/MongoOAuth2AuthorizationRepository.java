package com.openframe.data.repository.oauth;

import com.openframe.data.document.oauth.MongoOAuth2Authorization;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MongoOAuth2AuthorizationRepository
        extends MongoRepository<MongoOAuth2Authorization, String>, CustomMongoOAuth2AuthorizationRepository {
    @ReadPreference("primary")
    Optional<MongoOAuth2Authorization> findOnPrimaryById(String id);

    Optional<MongoOAuth2Authorization> findByState(String state);

    Optional<MongoOAuth2Authorization> findByAuthorizationCodeValue(String code);

    Optional<MongoOAuth2Authorization> findByAccessTokenValue(String accessToken);

    Optional<MongoOAuth2Authorization> findByRefreshTokenValue(String refreshToken);

    Optional<MongoOAuth2Authorization> findByRetiredRefreshTokensValue(String refreshToken);

    List<MongoOAuth2Authorization> findAllByPrincipalNameIgnoreCaseAndRefreshTokenValueNotNull(String principalName);
}
