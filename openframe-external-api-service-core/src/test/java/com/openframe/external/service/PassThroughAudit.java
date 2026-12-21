package com.openframe.external.service;

import com.openframe.api.service.ApiAudit;

import java.util.function.Supplier;

import static org.mockito.Answers.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

final class PassThroughAudit {

    private PassThroughAudit() {
    }

    static ApiAudit apiAudit() {
        return mock(ApiAudit.class, invocation ->
                invocation.getArguments().length == 4 && invocation.getArgument(3) instanceof Supplier<?> proxy
                        ? proxy.get()
                        : RETURNS_DEFAULTS.answer(invocation));
    }
}
