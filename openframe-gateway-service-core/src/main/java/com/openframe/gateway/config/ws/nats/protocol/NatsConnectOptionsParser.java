package com.openframe.gateway.config.ws.nats.protocol;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads the JSON options of a {@code CONNECT} line for the one thing the gateway cares about: a
 * credential. The device user has an empty password, so a client through the gateway never
 * needs one; a password, token, JWT or nkey is a try to log in as the service user from outside.
 */
@Component
@RequiredArgsConstructor
public class NatsConnectOptionsParser {

    private static final List<String> CREDENTIAL_FIELDS = List.of("pass", "auth_token", "jwt", "nkey", "sig");
    private static final Pattern PLAIN_KEY = Pattern.compile("[a-z0-9_]+");

    private final ObjectMapper objectMapper;

    /**
     * @return the first credential field that carries a value.
     * @throws NatsProtocolException when the options are not a JSON object.
     */
    public Optional<String> credentialFieldOf(NatsControlLine connect) {
        JsonNode options = optionsOf(connect);
        return CREDENTIAL_FIELDS.stream()
                .filter(field -> hasCredential(options, field))
                .findFirst();
    }

    private JsonNode optionsOf(NatsControlLine connect) {
        String json = connect.getArguments();
        JsonNode options = read(json);
        if (!options.isObject()) {
            throw new NatsProtocolException("CONNECT options are not a JSON object");
        }
        if (repeatsAKey(json)) {
            throw new NatsProtocolException("a CONNECT option is repeated");
        }
        if (!hasPlainKeys(options)) {
            throw new NatsProtocolException("a CONNECT option is not lower-case letters, digits and underscores");
        }
        return options;
    }

    private JsonNode read(String json) {
        try {
            return objectMapper.reader(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(json);
        } catch (JacksonException e) {
            throw new NatsProtocolException("CONNECT options are not JSON");
        }
    }

    private boolean repeatsAKey(String json) {
        try {
            objectMapper.reader(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(json);
            return false;
        } catch (JacksonException repeated) {
            return true;
        }
    }

    private static boolean hasPlainKeys(JsonNode options) {
        return options.propertyNames().stream().allMatch(key -> PLAIN_KEY.matcher(key).matches());
    }

    private static boolean hasCredential(JsonNode options, String field) {
        JsonNode value = options.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return false;
        }
        if (!value.isTextual()) {
            throw new NatsProtocolException("a CONNECT credential is not text");
        }
        return !value.asText().isEmpty();
    }
}
