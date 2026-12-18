package com.openframe.access;

import com.openframe.core.access.SystemJob;
import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.security.access.CallerCustomers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The customers of the request's resolved access ({@link CallerCustomers}), for the Mongo customer filter (design
 * doc #55, section 5). A person with every customer, a device and Fae run unfiltered; so does a system job that
 * declares itself one ({@link SystemJob}: schedulers, Kafka and NATS consumers, startup work).
 * <p>
 * The backstop: once the application is ready, a thread with no resolved caller that is not a declared system job
 * and touches a customer-scoped collection fails ({@link MissingCaller#FAIL}), because work that lost its caller on
 * the way to another thread would otherwise run with every customer. {@link MissingCaller#LOG} only logs it, for a
 * rollout that still has to find such paths. The provider exists only in {@code enforce}.
 */
@Slf4j
public class SecurityContextCustomerScope implements CustomerScopeProvider, ApplicationListener<ApplicationReadyEvent> {

    /** What happens when a thread with no caller touches a customer-scoped collection. */
    public enum MissingCaller {
        /** Refuse the call: fail closed. */
        FAIL,
        /** Log it and run unfiltered, as before the backstop. */
        LOG
    }

    /** Where application frames start. */
    private static final String APPLICATION_PACKAGE = "com.openframe.";

    /** The customer filter's own classes, never the code path to fix. */
    private static final List<String> FILTER_CLASSES = List.of(SecurityContextCustomerScope.class.getName(),
            "com.openframe.data.mongo.TenantAwareMongoTemplate", "com.openframe.data.mongo.CustomerScopeFilter",
            "com.openframe.data.mongo.CustomerScopedCollections", "com.openframe.security.access.CallerCustomers");

    /** How many application frames a log-only hit names. */
    private static final int CALLING_FRAMES = 8;

    private final MissingCaller missingCaller;

    /** Startup work (migrations, runners) runs before the application is ready and is system work by nature. */
    private volatile boolean ready;

    /** A provider that fails closed. */
    public SecurityContextCustomerScope() {
        this(MissingCaller.FAIL);
    }

    /** @param missingCaller what to do when a thread with no caller touches a customer-scoped collection */
    public SecurityContextCustomerScope(MissingCaller missingCaller) {
        this.missingCaller = missingCaller;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        ready = true;
    }

    @Override
    public Optional<Set<String>> restriction() {
        return restriction(null);
    }

    @Override
    public Optional<Set<String>> restriction(String collection) {
        if (ready && !SystemJob.isRunning() && !CallerCustomers.hasCaller()) {
            refuseMissingCaller(collection);
        }
        return CallerCustomers.restriction();
    }

    private void refuseMissingCaller(String collection) {
        String message = "Customer-scoped collection " + (collection == null ? "(unknown)" : collection)
                + " was read or written on thread " + Thread.currentThread().getName()
                + " with no caller and outside a declared system job (CallerCustomers.asSystem, @RunsAsSystem)";
        if (missingCaller == MissingCaller.FAIL) {
            log.error(message);
            throw new IllegalStateException(message);
        }
        log.warn("{}; called from {}", message, callingCode());
    }

    /** Whether {@code className} is one of the filter's own classes or a nested class of one. */
    private static boolean isFilterClass(String className) {
        return FILTER_CLASSES.stream().anyMatch(name -> className.equals(name) || className.startsWith(name + "$"));
    }

    /**
     * The first application frames below the customer filter, outermost last, so a log-only hit on a pool thread
     * names the code path to fix; the filter's own frames and the frameworks' are left out.
     */
    static String callingCode() {
        return StackWalker.getInstance().walk(frames -> frames
                .filter(frame -> frame.getClassName().startsWith(APPLICATION_PACKAGE))
                .filter(frame -> !isFilterClass(frame.getClassName()))
                .limit(CALLING_FRAMES)
                .map(frame -> frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber())
                .collect(Collectors.joining(" <- ")));
    }

    @Override
    public Optional<String> callerId() {
        return CallerCustomers.personId();
    }

    @Override
    public RuntimeException outsideScope(String collection) {
        return new AccessDeniedException("The record belongs to a customer outside your access");
    }

    /** Marks the application ready; for tests that build the provider outside a Spring context. */
    void markReady() {
        ready = true;
    }
}
