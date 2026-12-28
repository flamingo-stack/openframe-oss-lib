package com.openframe.data.architecture;

import com.openframe.data.document.CustomerScoped;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import org.junit.jupiter.api.Test;

/** The raw Mongo rule of design doc #55 on this module's own classes. */
class RawMongoAccessTest {

    @Test
    void rawMongoPathsNeedANamedExemption() {
        AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION.check(
                AccessArchitectureRules.productionClasses(CustomerScoped.class, "com.openframe"));
    }
}
