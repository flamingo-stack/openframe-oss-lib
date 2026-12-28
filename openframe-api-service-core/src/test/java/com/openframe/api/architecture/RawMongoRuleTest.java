package com.openframe.api.architecture;

import com.openframe.data.mongo.CustomerScopeBypass;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The raw Mongo rule against two fixtures: one names its exemption, one does not. */
class RawMongoRuleTest {

    @Test
    @DisplayName("Given a class that reaches the driver collection and a bulk without a named exemption, then both calls are named")
    void unnamedRawPaths_areViolations() {
        List<String> violations = AccessArchitectureRules.report(AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION,
                new ClassFileImporter().importClasses(UnnamedRawMongo.class));

        assertThat(violations).hasSize(2)
                .anySatisfy(violation -> assertThat(violation).contains("getCollection"))
                .anySatisfy(violation -> assertThat(violation).contains("bulkOps"));
    }

    @Test
    @DisplayName("Given a class with a named exemption, then its raw paths pass")
    void namedExemption_passes() {
        List<String> violations = AccessArchitectureRules.report(AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION,
                new ClassFileImporter().importClasses(NamedRawMongo.class));

        assertThat(violations).isEmpty();
    }

    /** Reaches raw paths with no reason given. */
    static class UnnamedRawMongo {
        void run(MongoTemplate template) {
            template.getCollection("machines");
            template.bulkOps(BulkOperations.BulkMode.UNORDERED, "machines");
        }
    }

    /** Reaches a raw path for a named reason. */
    @CustomerScopeBypass("fixture: a collection with no customer")
    static class NamedRawMongo {
        void run(MongoTemplate template) {
            template.getCollection("tags");
        }
    }
}
