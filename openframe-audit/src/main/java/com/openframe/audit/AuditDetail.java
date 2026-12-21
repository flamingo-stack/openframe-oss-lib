package com.openframe.audit;

import com.openframe.data.document.audit.AuditDetailKey;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({})
@Retention(RetentionPolicy.RUNTIME)
public @interface AuditDetail {

    AuditDetailKey key();

    String value();

    /**
     * When true, the detail is stored only when the call fails or is refused (the result is null).
     * On a successful update, the audit event already holds a "changes" list: each field with its old and new
     * value. So a detail repeating the new value would store it twice.
     */
    boolean onlyWhenNoResult() default false;
}
