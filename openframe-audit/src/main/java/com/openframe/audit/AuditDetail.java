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
}
