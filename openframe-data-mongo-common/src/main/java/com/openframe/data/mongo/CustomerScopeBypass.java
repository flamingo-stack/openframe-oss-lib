package com.openframe.data.mongo;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Names why a class may use the raw Mongo paths the customer filter cannot see through: the driver collection
 * ({@code getCollection}, {@code execute} with a collection callback). Bulks and fluent aggregations are scoped by
 * the template but still need this name, so every raw path stays a visible, reviewed decision. The ArchUnit rule
 * {@code AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION} enforces it (design doc #55, section 5).
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface CustomerScopeBypass {

    /** Why the raw path is safe here: a system job, a collection with no customer, a migration. */
    String value();
}
