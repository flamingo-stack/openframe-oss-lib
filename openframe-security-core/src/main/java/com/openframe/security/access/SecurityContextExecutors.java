package com.openframe.security.access;

import lombok.experimental.UtilityClass;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;

/**
 * Executors that carry the caller's security context to the thread that runs the task (design doc #55, section 5:
 * DataLoaders and filter services run off the request thread). Without it a task sees no authentication, so the
 * customer filter would not apply and Mingo tools would run as nobody.
 */
@UtilityClass
public class SecurityContextExecutors {

    /** The common pool, with the submitting thread's security context; use in place of a bare {@code supplyAsync}. */
    private static final Executor COMMON_POOL = new DelegatingSecurityContextExecutor(ForkJoinPool.commonPool());

    /** The common pool that carries the submitting thread's security context into each task. */
    public static Executor commonPool() {
        return COMMON_POOL;
    }

    /** {@code delegate}, carrying the submitting thread's security context into each task. */
    public static Executor propagating(Executor delegate) {
        return new DelegatingSecurityContextExecutor(delegate);
    }
}
