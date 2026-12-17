package com.openframe.external.service;

import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;

import static org.mockito.Answers.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

final class PassThroughAudit {

    private PassThroughAudit() {
    }

    static AuditedMethodRunner runner() {
        return mock(AuditedMethodRunner.class, invocation ->
                invocation.getArguments().length == 2 && invocation.getArgument(1) instanceof AuditedWork<?, ?> work
                        ? work.run()
                        : RETURNS_DEFAULTS.answer(invocation));
    }
}
