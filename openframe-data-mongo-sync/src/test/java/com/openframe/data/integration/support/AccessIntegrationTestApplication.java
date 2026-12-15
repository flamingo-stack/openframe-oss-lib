package com.openframe.data.integration.support;

import com.openframe.data.repository.access.RoleRepository;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.data.mongodb.config.EnableMongoAuditing;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

/**
 * Minimal configuration for the role and access assignment integration tests: only the access repositories,
 * with auditing on so a role's dates are filled in as in a service.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EnableMongoAuditing
@EnableMongoRepositories(basePackageClasses = RoleRepository.class)
public class AccessIntegrationTestApplication {
}
