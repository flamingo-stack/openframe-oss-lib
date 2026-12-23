package com.openframe.api.security;

import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.ParsedRelayId;
import com.openframe.graphql.relay.RelayIdCodec;
import lombok.experimental.UtilityClass;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * Ids as the authorization beans read them: never throwing, so a malformed or wrong-type id answers "no" and the
 * operation itself reports the bad id.
 */
@UtilityClass
class OwnIds {

    /**
     * The raw id of {@code id} when it is a Relay id of {@code type} or a raw id; empty for a Relay id of another
     * type, an empty Relay id or a blank id. Mirrors {@link RelayIdCodec#decode} without its exceptions.
     */
    static Optional<String> rawIdOf(RelayIdCodec codec, String id, NodeType type) {
        if (!StringUtils.hasText(id)) {
            return Optional.empty();
        }
        Optional<ParsedRelayId> parsed = codec.parse(id);
        if (parsed.isEmpty()) {
            return Optional.of(id);
        }
        return parsed.filter(globalId -> globalId.isOfType(type))
                .map(ParsedRelayId::getRawId)
                .filter(StringUtils::hasText);
    }
}
