package com.openframe.security.access;

import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Open to any person (Mingo included) or API key whatever their role, on purpose; never to a device, Fae or a
 * legacy token. The reason is required so a reviewer sees why, and the
 * architecture test accepts this in place of a permission: {@code @AccessExempt(reason = "own profile")}.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasAnyAuthority('STAFF', 'API_KEY')")
public @interface AccessExempt {

    /** Why this operation needs no permission. */
    String reason();
}
