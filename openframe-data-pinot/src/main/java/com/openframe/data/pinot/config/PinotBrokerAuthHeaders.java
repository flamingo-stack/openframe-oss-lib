package com.openframe.data.pinot.config;

import com.google.auth.Credentials;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Headers map for the Pinot broker transport that reads the credentials on every traversal.
 * The transport keeps the map it is given and calls {@code forEach} on it for each request,
 * so each request carries the current token; the credentials cache and refresh it.
 */
final class PinotBrokerAuthHeaders extends AbstractMap<String, String> {

    private static final String AUTHORIZATION = "Authorization";

    private final Credentials credentials;

    PinotBrokerAuthHeaders(Credentials credentials) {
        this.credentials = credentials;
    }

    /** The path the transport takes for every request. */
    @Override
    public void forEach(BiConsumer<? super String, ? super String> action) {
        current().forEach(action);
    }

    @Override
    public Set<Entry<String, String>> entrySet() {
        return current().entrySet();
    }

    // Answered without the credentials: the transport factory asks isEmpty() and replaces an empty map,
    // and neither question is worth a metadata server call.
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

    /** The headers for one request. Throws rather than return headers with no Authorization: a request must not go out unauthenticated. */
    Map<String, String> current() {
        Map<String, List<String>> metadata;
        try {
            metadata = credentials.getRequestMetadata();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not get a Pinot broker ID token", e);
        }
        Map<String, String> headers = new LinkedHashMap<>();
        if (metadata != null) {
            metadata.forEach((name, values) -> {
                if (values != null && !values.isEmpty() && values.get(0) != null) {
                    headers.put(name, values.get(0));
                }
            });
        }
        if (!headers.containsKey(AUTHORIZATION)) {
            throw new IllegalStateException("The Pinot broker credentials returned no Authorization header");
        }
        return headers;
    }
}
