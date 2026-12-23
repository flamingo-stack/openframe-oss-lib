package com.openframe.api.security;

import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.graphql.relay.InvalidRelayIdException;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Tags follow the area of what they label (a device tag in Devices, a ticket tag in Tickets, an article tag in the
 * Knowledge base, a script tag in the Script library): reading them needs View there, creating, renaming and deleting
 * them Manage. Attaching a tag to an object or removing it is a change of that object, checked by its own operation.
 */
@Component("tagAccess")
@RequiredArgsConstructor
public class TagAccess {

    private static final Map<TagEntityType, Area> AREAS = areas();

    private final AccessCheck accessCheck;
    private final TagRepository tagRepository;
    private final RelayIdCodec relayIdCodec;

    /** Whether the caller may read the tags of {@code entityType}; any staff member when it is unknown (null). */
    public boolean canView(TagEntityType entityType, Authentication authentication) {
        return has(entityType, Level.VIEW, authentication);
    }

    /**
     * Whether the caller may create a tag for {@code entityType}, as the operation receives it (a name). A name that
     * is no entity type is let through to any staff member, for the operation to refuse as invalid.
     */
    public boolean canManage(String entityType, Authentication authentication) {
        return has(entityTypeNamed(entityType), Level.MANAGE, authentication);
    }

    /**
     * Whether the caller may rename or delete the tag {@code tagId} (raw or a Relay id): Manage on the area of what it
     * labels. An unknown tag or an id of another type is let through to any staff member, for the operation to answer.
     */
    public boolean canManageTag(String tagId, Authentication authentication) {
        TagEntityType entityType = rawId(tagId)
                .flatMap(tagRepository::findById)
                .map(Tag::getEntityType)
                .orElse(null);
        return has(entityType, Level.MANAGE, authentication);
    }

    private boolean has(TagEntityType entityType, Level level, Authentication authentication) {
        Area area = entityType == null ? null : AREAS.get(entityType);
        if (area == null) {
            return accessCheck.has(authentication, PrincipalType.STAFF.authority());
        }
        return accessCheck.has(authentication, area.permission(level));
    }

    private static TagEntityType entityTypeNamed(String name) {
        return Arrays.stream(TagEntityType.values())
                .filter(type -> type.name().equals(name))
                .findFirst()
                .orElse(null);
    }

    private Optional<String> rawId(String tagId) {
        if (tagId == null || tagId.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(relayIdCodec.decode(tagId, NodeType.TAG));
        } catch (InvalidRelayIdException invalid) {
            return Optional.empty();
        }
    }

    /** The area of each entity type a tag labels. */
    private static Map<TagEntityType, Area> areas() {
        Map<TagEntityType, Area> areas = new EnumMap<>(TagEntityType.class);
        areas.put(TagEntityType.DEVICE, Area.DEVICES);
        areas.put(TagEntityType.TICKET, Area.TICKETS);
        areas.put(TagEntityType.KNOWLEDGE_ARTICLE, Area.KNOWLEDGE_BASE);
        areas.put(TagEntityType.SCRIPT, Area.SCRIPT_LIBRARY);
        return Collections.unmodifiableMap(areas);
    }
}
