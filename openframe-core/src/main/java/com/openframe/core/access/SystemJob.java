package com.openframe.core.access;

import java.util.function.Supplier;

/**
 * Marks the work running on this thread as the system's own (a scheduler, a message consumer, a startup task), not
 * a caller's. With {@code openframe.access.mode=enforce}, a thread that touches a customer-scoped collection with no
 * person, API key or device behind it is refused, unless the code declares itself a system job this way (design
 * doc #55, section 5, the fail-closed backstop). Inside a system job the customer filter does not apply.
 * <p>
 * Never wrap work done for a person in it: it lifts their customer limit. Use it for work no caller started, or for
 * one step that must see every customer by design and returns nothing to the caller unfiltered.
 */
public final class SystemJob {

    /** How many system jobs are open on this thread; unset outside one, so nested calls keep the mark. */
    private static final ThreadLocal<Integer> DEPTH = new ThreadLocal<>();

    private SystemJob() {
    }

    /** Runs {@code action} as a system job. */
    public static void run(Runnable action) {
        call(() -> {
            action.run();
            return null;
        });
    }

    /** Runs {@code action} as a system job and returns its result. */
    public static <T> T call(Supplier<T> action) {
        Integer outer = DEPTH.get();
        DEPTH.set(outer == null ? 1 : outer + 1);
        try {
            return action.get();
        } finally {
            if (outer == null) {
                DEPTH.remove();
            } else {
                DEPTH.set(outer);
            }
        }
    }

    /** Whether this thread is running a system job. */
    public static boolean isRunning() {
        return DEPTH.get() != null;
    }
}
