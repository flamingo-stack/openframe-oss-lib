package com.openframe.security.access;

import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The permission an operation needs: {@code @RequiresPermission(Permissions.DEVICES_MANAGE)}. On a class it
 * covers every method that declares nothing closer. Manage covers View through the role hierarchy, so a read
 * names the View permission.
 *
 * <p>Which customers the operation touches is not part of this check: lists are filtered by the person's
 * scope in the query.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasAuthority('{value}')")
public @interface RequiresPermission {

    /** A constant from {@link Permissions}. */
    String value();
}
