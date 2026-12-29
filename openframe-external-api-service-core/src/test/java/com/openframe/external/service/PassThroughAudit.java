package com.openframe.external.service;

import com.openframe.api.service.ApiAudit;
import org.mockito.invocation.InvocationOnMock;

import java.util.function.Supplier;

import static org.mockito.Answers.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

final class PassThroughAudit {

    private PassThroughAudit() {
    }

    static ApiAudit apiAudit() {
        return mock(ApiAudit.class, PassThroughAudit::runWork);
    }

    private static Object runWork(InvocationOnMock invocation) throws Throwable {
        for (Object argument : invocation.getArguments()) {
            if (argument instanceof Supplier<?> work) {
                return work.get();
            }
        }
        return RETURNS_DEFAULTS.answer(invocation);
    }
}
