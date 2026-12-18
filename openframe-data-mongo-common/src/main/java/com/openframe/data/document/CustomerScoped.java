package com.openframe.data.document;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a collection whose records belong to a customer (design doc #55, section 5, "Scope"). For a caller limited
 * to some customers, the tenant-aware Mongo template adds the customer filter to every read, update and delete of
 * the collection and refuses to write a record of a customer outside the caller's scope. A caller with every
 * customer, a device and a system job are not filtered.
 */
@Documented
@Inherited
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface CustomerScoped {

    /** The stored field (dot path allowed) that holds the customer's organization id, or ids for {@link #many()}. */
    String field() default "organizationId";

    /**
     * The field is a list of customers (a schedule, a software action, a policy): a record is inside the scope only
     * when it names at least one customer and every one of them is inside (decisions 5 and 11).
     */
    boolean many() default false;

    /**
     * A record without a customer is visible to everyone (a staff member's own chat). Off by default: a record with
     * no customer is visible with every customer only.
     */
    boolean unlinkedVisible() default false;
}
