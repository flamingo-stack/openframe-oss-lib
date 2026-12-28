package com.openframe.api.security;

import com.openframe.security.access.CustomerArguments;
import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimplePerformantInstrumentation;
import graphql.execution.instrumentation.parameters.InstrumentationFieldFetchParameters;
import graphql.schema.DataFetcher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Refuses a GraphQL field whose arguments name a customer outside the caller's scope (design doc #55, section 5),
 * before its fetcher runs. Lists and by-id reads are filtered in Mongo already; this covers writes keyed by a
 * customer id (a customer's remote access mode, guardrails, AI settings, lock screen message) and filters that name
 * a customer the caller cannot see. A caller who is not limited is never checked.
 */
@Component
public class CustomerScopeInstrumentation extends SimplePerformantInstrumentation {

    @Override
    public DataFetcher<?> instrumentDataFetcher(DataFetcher<?> dataFetcher, InstrumentationFieldFetchParameters parameters,
                                                InstrumentationState state) {
        if (parameters.isTrivialDataFetcher()) {
            return dataFetcher;
        }
        return environment -> {
            Set<String> outside = CustomerArguments.outsideScope(environment.getArguments());
            if (!outside.isEmpty()) {
                throw new AccessDeniedException("The operation names a customer outside your access");
            }
            return dataFetcher.get(environment);
        };
    }
}
