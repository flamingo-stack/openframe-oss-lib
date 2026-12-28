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
 * <p>
 * A record without a customer (the field missing, {@code null}, or for {@link #many()} an empty list: a device with no
 * customer, a session older than the stamp, a software action whose devices have none) is seen only by callers with
 * every customer, unless {@link #unlinkedVisible()} says otherwise. A collection that names an {@link #ownerField()}
 * also shows such a record to the person it names (the author or the one who asked for it), never someone else's.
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
     * A record without a customer is visible to everyone. Only for a collection where a missing customer means the
     * record belongs to no customer by design and another rule guards it: a staff member's own Mingo chat, whose
     * reader is decided by the dialog access rule. Off by default.
     */
    boolean unlinkedVisible() default false;

    /**
     * The stored field holding the user id of the person a record belongs to (its author or requester): a record
     * without a customer is also visible to, and writable by, that person when they are limited to some customers.
     * Empty (the default) when no such exception applies. Only for single-customer collections.
     */
    String ownerField() default "";

    /**
     * With {@link #many()}: a record is inside the scope when it names at least one of the caller's customers, not
     * all of them. For a person who belongs to several customers (a contact profile, a duplicate pair, a directory
     * search row), where each customer must still find its own people. Writes follow the same rule.
     */
    boolean anyOf() default false;

    /**
     * A record without a customer is a tenant-wide default (remote access policy, client assistant view, incident
     * settings): a person limited to some customers may read it, since their customers inherit it, but not change
     * it. Off by default.
     */
    boolean unlinkedReadOnly() default false;

    /**
     * With {@link #many()}: a record saved by a person limited to some customers with no customer named ("all
     * devices") is stored as their customers instead (decision 5), so it never reaches a customer outside their
     * scope. Off by default.
     */
    boolean fillEmptyWithScope() default false;

    /**
     * The stored field (dot path allowed) naming the key through which a record reaches its customers in another
     * collection, {@link #linkCollection()}: a synced directory row names its {@code connectionId}, and the
     * connection's customers are the records of {@code directory_connection_links}. Such a record is also inside the
     * scope when one of the link records with its key belongs to one of the caller's customers, whatever its own
     * {@link #field()} holds. Writes follow the same rule, and an update may move the key only to another key inside
     * the scope. Empty (the default) when the record's own customer field is the only way in. Only for
     * single-customer collections, and only together with {@link #linkCollection()}.
     */
    String linkField() default "";

    /**
     * The collection that ties a {@link #linkField()} key to customers, one record per key and customer. It must be
     * {@link CustomerScoped} itself (single customer, no link of its own) and store the key under the same field
     * name. A key linked to several customers is inside the scope when any of them is; a key with no link record is
     * inside no limited caller's scope. Empty (the default) without a {@link #linkField()}.
     */
    String linkCollection() default "";
}
