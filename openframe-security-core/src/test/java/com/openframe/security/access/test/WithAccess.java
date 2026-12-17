package com.openframe.security.access.test;

import com.openframe.security.access.PrincipalType;
import org.springframework.security.test.context.support.TestExecutionEvent;
import org.springframework.security.test.context.support.WithSecurityContext;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs a test as a person, Mingo, a device or an API key holding a built-in role, with the authentication the real
 * converter builds for it: {@code AccessJwtAuthentication} for a token, {@code AccessAuthentication} for an API key.
 * Example: {@code @WithAccess(role = "TECHNICIAN", customers = {"org-1"})}.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Inherited
@Documented
@WithSecurityContext(factory = WithAccessSecurityContextFactory.class, setupBefore = TestExecutionEvent.TEST_METHOD)
public @interface WithAccess {

    /** A built-in role id ({@code OWNER}, {@code ADMIN}, {@code TECHNICIAN}, {@code READ_ONLY}) at its template. */
    String role() default "ADMIN";

    /**
     * The customers in scope; empty means every customer. Owner and Admin always have every customer, so naming
     * customers for them fails the test with a message saying so.
     */
    String[] customers() default {};

    /** Who the request runs as; {@code DEVICE} ignores the role and has no customers. */
    PrincipalType type() default PrincipalType.STAFF;

    /** The person's id, or the API key owner's. */
    String userId() default "user-1";

    String tenantId() default "tenant-1";
}
