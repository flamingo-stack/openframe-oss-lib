package com.openframe.api.security;

import com.openframe.data.document.tag.TagEntityType;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Reading tags: View on the area of what they label (a device tag in Devices, a ticket tag in Tickets, an article
 * tag in the Knowledge base, a script tag in the Script library). Creating, renaming and deleting a tag is Devices
 * Manage whatever it labels (the role editor's catalogue); that is a plain {@code @RequiresPermission}.
 */
@Component("tagAccess")
@RequiredArgsConstructor
public class TagAccess {

    private static final Map<TagEntityType, Area> AREAS = areas();

    private final AccessCheck accessCheck;

    /** Whether the caller may read the tags of {@code entityType}; any staff member when it is unknown (null). */
    public boolean canView(TagEntityType entityType, Authentication authentication) {
        Area area = entityType == null ? null : AREAS.get(entityType);
        if (area == null) {
            return accessCheck.has(authentication, PrincipalType.STAFF.authority());
        }
        return accessCheck.has(authentication, area.permission(Level.VIEW));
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
