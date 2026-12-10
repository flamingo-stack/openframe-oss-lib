package com.openframe.data.pinot.config;

import java.util.AbstractMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Headers map for the Pinot broker transport with one live entry, {@code Authorization}.
 * The transport keeps the map it is given and calls {@code forEach} on it for each request,
 * so each request carries the token the supplier holds at that moment.
 */
final class PinotBrokerAuthHeaders extends AbstractMap<String, String> {

    private static final String AUTHORIZATION = "Authorization";

    private final Supplier<String> authorization;

    PinotBrokerAuthHeaders(Supplier<String> authorization) {
        this.authorization = authorization;
    }

    /** The path the transport takes for every request. */
    @Override
    public void forEach(BiConsumer<? super String, ? super String> action) {
        action.accept(AUTHORIZATION, authorization.get());
    }

    @Override
    public Set<Entry<String, String>> entrySet() {
        return Map.of(AUTHORIZATION, authorization.get()).entrySet();
    }

    // Answered without the supplier: the transport factory asks isEmpty() and replaces an empty map.
    @Override
    public int size() {
        return 1;
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    // AbstractMap would print the entries, and with them the token.
    @Override
    public String toString() {
        return "PinotBrokerAuthHeaders";
    }
}
