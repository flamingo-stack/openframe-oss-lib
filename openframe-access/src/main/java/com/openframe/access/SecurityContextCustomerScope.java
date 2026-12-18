package com.openframe.access;

import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.security.access.CallerCustomers;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.Set;

/**
 * The customers of the request's resolved access ({@link CallerCustomers}), for the Mongo customer filter (design
 * doc #55, section 5). A person with every customer, a device, Fae, a system job and work with no authentication
 * at all (Kafka consumers, schedulers) run unfiltered.
 */
public class SecurityContextCustomerScope implements CustomerScopeProvider {

    @Override
    public Optional<Set<String>> restriction() {
        return CallerCustomers.restriction();
    }

    @Override
    public Optional<String> callerId() {
        return CallerCustomers.personId();
    }

    @Override
    public RuntimeException outsideScope(String collection) {
        return new AccessDeniedException("The record belongs to a customer outside your access");
    }
}
