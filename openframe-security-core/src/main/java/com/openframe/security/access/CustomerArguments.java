package com.openframe.security.access;

import lombok.experimental.UtilityClass;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The customers an operation's arguments name, for refusing an operation on a customer outside the caller's scope
 * before it runs (design doc #55, section 5). A backstop for writes keyed by a customer id whose record carries no
 * customer filter of its own (a customer's remote access mode, guardrails, lock screen message, a list filter).
 */
@UtilityClass
public class CustomerArguments {

    /** The argument and input field names that hold a customer's organization id or ids. */
    private static final Set<String> CUSTOMER_KEYS =
            Set.of("organizationId", "organizationIds", "customerId", "customerIds");

    /** Every customer id {@code arguments} name, at any depth of its input objects and lists. */
    public static Set<String> customersIn(Map<String, ?> arguments) {
        Set<String> found = new LinkedHashSet<>();
        collect(arguments, found);
        return found;
    }

    /** The customer ids {@code arguments} name outside the current caller's scope; empty when the caller is not limited. */
    public static Set<String> outsideScope(Map<String, ?> arguments) {
        Optional<Set<String>> restriction = CallerCustomers.restriction();
        if (restriction.isEmpty() || arguments == null || arguments.isEmpty()) {
            return Set.of();
        }
        Set<String> outside = customersIn(arguments);
        outside.removeAll(restriction.get());
        return outside;
    }

    private static void collect(Object value, Set<String> found) {
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, nested) -> {
                if (CUSTOMER_KEYS.contains(String.valueOf(key))) {
                    addIds(nested, found);
                } else {
                    collect(nested, found);
                }
            });
        } else if (value instanceof Collection<?> items) {
            items.forEach(item -> collect(item, found));
        }
    }

    private static void addIds(Object value, Set<String> found) {
        if (value instanceof Collection<?> ids) {
            ids.stream().filter(id -> id != null && !id.toString().isBlank()).forEach(id -> found.add(id.toString()));
        } else if (value != null && !value.toString().isBlank()) {
            found.add(value.toString());
        }
    }
}
