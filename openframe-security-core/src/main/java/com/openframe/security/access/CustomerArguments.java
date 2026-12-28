package com.openframe.security.access;

import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.ParsedRelayId;
import com.openframe.graphql.relay.RelayIdCodec;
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
            Set.of("organizationId", "organizationIds", "customerId", "customerIds", "defaultOrganizationId");

    /** Reads a customer sent as a Relay global id. */
    private static final RelayIdCodec RELAY_IDS = new RelayIdCodec();

    /**
     * Every customer id {@code arguments} name, at any depth of its input objects and lists, as raw organization ids:
     * one sent as an {@code Organization} Relay global id is decoded, as the operation itself decodes it. A global id
     * of another type is kept as sent, so it never matches a customer.
     */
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
            ids.stream().filter(id -> id != null && !id.toString().isBlank()).forEach(id -> found.add(rawId(id.toString())));
        } else if (value != null && !value.toString().isBlank()) {
            found.add(rawId(value.toString()));
        }
    }

    /** The raw organization id of {@code id}: decoded when it is an {@code Organization} global id, else as sent. */
    private static String rawId(String id) {
        return RELAY_IDS.parse(id)
                .filter(globalId -> globalId.isOfType(NodeType.ORGANIZATION))
                .map(ParsedRelayId::getRawId)
                .filter(raw -> !raw.isBlank())
                .orElse(id);
    }
}
