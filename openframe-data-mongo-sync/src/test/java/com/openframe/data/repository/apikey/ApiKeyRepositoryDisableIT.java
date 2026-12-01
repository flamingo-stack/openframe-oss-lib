package com.openframe.data.repository.apikey;

import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest(classes = ApiKeyRepositoryDisableIT.TestApp.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class ApiKeyRepositoryDisableIT extends BaseMongoIntegrationTest {

    private static final Instant CREATED_AT = Instant.parse("2026-11-01T10:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private ApiKeyRepository repository;

    @BeforeEach
    void clean() {
        mongoTemplate.getCollection("api_keys").deleteMany(new Document());
    }

    @Test
    void disableAllByUserId_userWithEnabledKeys_disablesOnlyThatUsersEnabledKeys() {
        // setup
        repository.save(key("ak_enabled1", "user-1", true));
        repository.save(key("ak_enabled2", "user-1", true));
        repository.save(key("ak_disabled", "user-1", false));
        repository.save(key("ak_otheruser", "user-2", true));

        // execution
        long disabled = repository.disableAllByUserId("user-1", NOW);

        // verifications
        assertThat(disabled).isEqualTo(2);
        assertThat(repository.findAll())
                .extracting(ApiKey::getKeyId, ApiKey::isEnabled, ApiKey::getUpdatedAt)
                .containsExactlyInAnyOrder(
                        tuple("ak_enabled1", false, NOW),
                        tuple("ak_enabled2", false, NOW),
                        tuple("ak_disabled", false, CREATED_AT),
                        tuple("ak_otheruser", true, CREATED_AT));
    }

    @Test
    void disableAllByUserId_userWithoutKeys_matchesNothing() {
        // setup
        repository.save(key("ak_otheruser", "user-2", true));

        // execution
        long disabled = repository.disableAllByUserId("user-1", NOW);

        // verifications
        assertThat(disabled).isZero();
    }

    private static ApiKey key(String keyId, String userId, boolean enabled) {
        return ApiKey.builder()
                .keyId(keyId)
                .userId(userId)
                .enabled(enabled)
                .createdAt(CREATED_AT)
                .updatedAt(CREATED_AT)
                .build();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = ApiKeyRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = ApiKeyRepository.class))
    static class TestApp {
    }
}
