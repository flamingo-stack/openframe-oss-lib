package com.openframe.audit;

import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/** Lets a business operation report typed audit facts to the policy observing the current call. */
@Component
public final class AuditFacts {

    public interface Fact {}

    private final ScopedValue<Consumer<Fact>> active = ScopedValue.newInstance();

    public void remember(Fact fact) {
        if (active.isBound()) {
            active.get().accept(fact);
        }
    }

    public <F extends Fact, R, E extends Throwable> R capture(Class<F> factType, Consumer<F> collector,
                                                              AuditedWork<R, E> work) throws E {
        return ScopedValue.where(active, fact -> collect(factType, collector, fact)).call(work::run);
    }

    private static <F extends Fact> void collect(Class<F> factType, Consumer<F> collector, Fact fact) {
        if (factType.isInstance(fact)) {
            collector.accept(factType.cast(fact));
        }
    }
}
