package com.openframe.data.integration.repository.oauth;

import com.openframe.data.document.oauth.MongoOAuth2Authorization;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.OAuthAuthorizationIntegrationTestApplication;
import com.openframe.data.repository.oauth.MongoOAuth2AuthorizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = OAuthAuthorizationIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomMongoOAuth2AuthorizationRepositoryIT extends BaseMongoIntegrationTest {

    private static final String ID = "authorization-1";
    private static final String OTHER_ID = "authorization-2";
    private static final String STORED = "token-0";
    private static final String NEW = "token-1";

    @Autowired
    private MongoOAuth2AuthorizationRepository repository;
    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void emptyCollection() {
        mongoTemplate.remove(new Query(), MongoOAuth2Authorization.class);
    }

    @Test
    void replaceIfRefreshTokenIs_tokenStillStored_wholeRowReplacedAndNoOther() {
        // setup
        MongoOAuth2Authorization stored = row(ID, STORED);
        stored.setState("state-of-the-old-row");
        repository.save(stored);
        repository.save(row(OTHER_ID, STORED));
        MongoOAuth2Authorization replacement = row(ID, NEW);

        // execution
        boolean replaced = repository.replaceIfRefreshTokenIs(STORED, replacement);

        // verifications
        assertThat(replaced).isTrue();
        assertThat(repository.findAll()).containsExactlyInAnyOrder(replacement, row(OTHER_ID, STORED));
    }

    @Test
    void replaceIfRefreshTokenIs_anotherTokenStored_nothingWritten() {
        // setup
        MongoOAuth2Authorization stored = row(ID, "token-of-another-renewal");
        repository.save(stored);
        MongoOAuth2Authorization replacement = row(ID, NEW);

        // execution
        boolean replaced = repository.replaceIfRefreshTokenIs(STORED, replacement);

        // verifications
        assertThat(replaced).isFalse();
        assertThat(repository.findAll()).containsExactly(stored);
    }

    @Test
    void replaceIfRefreshTokenIs_noTokenStoredYetAsRead_replaced() {
        // setup
        repository.save(row(ID, null));
        MongoOAuth2Authorization replacement = row(ID, NEW);

        // execution
        boolean replaced = repository.replaceIfRefreshTokenIs(null, replacement);

        // verifications
        assertThat(replaced).isTrue();
        assertThat(repository.findAll()).containsExactly(replacement);
    }

    @Test
    void replaceIfRefreshTokenIs_rowGone_notCreated() {
        // setup
        MongoOAuth2Authorization replacement = row(ID, NEW);

        // execution
        boolean replaced = repository.replaceIfRefreshTokenIs(STORED, replacement);

        // verifications
        assertThat(replaced).isFalse();
        assertThat(repository.findAll()).isEmpty();
    }

    @Test
    void findOnPrimaryById_rowStored_found() {
        // setup
        MongoOAuth2Authorization stored = row(ID, STORED);
        repository.save(stored);

        // verifications
        assertThat(repository.findOnPrimaryById(ID)).contains(stored);
        assertThat(repository.findOnPrimaryById(OTHER_ID)).isEmpty();
    }

    private static MongoOAuth2Authorization row(String id, String refreshToken) {
        return MongoOAuth2Authorization.builder().id(id).refreshTokenValue(refreshToken).build();
    }
}
