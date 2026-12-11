package com.openframe.audit;

import com.openframe.data.document.audit.AuditAction;

import java.lang.reflect.Method;

/** Lets a library describe how an annotated operation supplies its audit facts. */
public interface AuditMethodPolicy {

    boolean supports(AuditAction action, Method method);

    Object capture(AuditCall defaults, Object[] arguments, AuditedWork<Object, Throwable> work,
                   AuditedMethodRunner runner) throws Throwable;
}
