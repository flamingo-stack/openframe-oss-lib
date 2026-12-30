package com.openframe.data.integration.support;

import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.data.mongodb.config.EnableMongoAuditing;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

/**
 * Minimal configuration for the role and access assignment integration tests: the role, user, invitation and
 * API key repositories,
 * with auditing on so a role's dates are filled in as in a service.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EnableMongoAuditing
@EnableMongoRepositories(basePackageClasses = {RoleRepository.class, UserRepository.class, ApiKeyRepository.class})
public class AccessIntegrationTestApplication {
}
