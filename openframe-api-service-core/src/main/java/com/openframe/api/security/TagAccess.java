package com.openframe.api.security;

import com.openframe.api.service.TagService;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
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

import static com.openframe.graphql.relay.NodeType.TAG;

/**
 * Tags belong to the area of what they label: a device tag to Devices, a ticket tag to Tickets, an article tag to
 * the Knowledge base, a script tag to the Script library. Reading needs View there, creating, editing and deleting
 * Manage.
 */
@Component("tagAccess")
@RequiredArgsConstructor
public class TagAccess {

    private static final Map<TagEntityType, Area> AREAS = areas();

    private final TagService tagService;
    private final RelayIdCodec relayIdCodec;
    private final AccessCheck accessCheck;

    /** Whether the caller may read the tags of {@code entityType}. */
    public boolean canView(TagEntityType entityType, Authentication authentication) {
        return holds(authentication, entityType, Level.VIEW);
    }

    /**
     * Whether the caller may create a tag for {@code entityType} (the enum name); a name that is no entity type is
     * left to the operation's own validation, for any staff member.
     */
    public boolean canManageType(String entityType, Authentication authentication) {
        return holds(authentication, entityTypeNamed(entityType).orElse(null), Level.MANAGE);
    }

    /**
     * Whether the caller may edit or delete the tag {@code tagId} (a Relay id); an unknown tag is left to the
     * operation, which answers not found.
     */
    public boolean canManageTag(String tagId, Authentication authentication) {
        TagEntityType entityType = tagService.findById(relayIdCodec.decode(tagId, TAG))
                .map(Tag::getEntityType)
                .orElse(null);
        return holds(authentication, entityType, Level.MANAGE);
    }

    /** The level on the entity type's area; any staff member when the type is unknown (null). */
    private boolean holds(Authentication authentication, TagEntityType entityType, Level level) {
        Area area = entityType == null ? null : AREAS.get(entityType);
        if (area == null) {
            return accessCheck.has(authentication, PrincipalType.STAFF.authority());
        }
        return accessCheck.has(authentication, area.permission(level));
    }

    /** The entity type with this enum name, if any. */
    private static Optional<TagEntityType> entityTypeNamed(String name) {
        return Arrays.stream(TagEntityType.values()).filter(type -> type.name().equals(name)).findFirst();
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
