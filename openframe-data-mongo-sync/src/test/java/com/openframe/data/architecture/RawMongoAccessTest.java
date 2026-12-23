package com.openframe.data.architecture;

import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import org.junit.jupiter.api.Test;

/** The raw Mongo rule of design doc #55 on this module's own classes, where most repository implementations live. */
class RawMongoAccessTest {

    @Test
    void rawMongoPathsNeedANamedExemption() {
        AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION.check(
                AccessArchitectureRules.productionClasses(TenantAwareMongoTemplate.class, "com.openframe"));
    }
}
