package com.openframe.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditTargetType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Audited {

    AuditAction action();

    String targetId() default "";

    AuditTargetType[] targetType() default {};

    AuditDetail[] details() default {};

    /**
     * Reads the record before and after the call, stores what changed, and stores nothing when nothing changed.
     * When off, the record is not read: the event has no before and after values and is stored on every call.
     * Applies only to actions that change something; views and logins are never compared.
     */
    boolean compare() default true;

    /**
     * Stores the event even when the record is the same before and after the call.
     * By default, the audit compares the record before and after, and stores nothing when nothing changed.
     * Use it when the action matters with no record change, such as a command sent to a device.
     * {@link #storeIf()} is checked first: when it is false, nothing is stored and this is never checked.
     */
    boolean storeIfUnchanged() default false;

    /**
     * A rule for when the event is stored: when it is false, nothing is stored.
     * It is checked only when the method succeeds; a failure is always stored.
     * Empty means the event is always stored.
     */
    String storeIf() default "";

    String tenantId() default "";

    String targetName() default "";

    String organizationId() default "";

    String deviceId() default "";
}
