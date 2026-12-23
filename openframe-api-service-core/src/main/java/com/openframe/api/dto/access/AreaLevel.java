package com.openframe.api.dto.access;

import com.openframe.security.access.Area;
import com.openframe.security.access.Level;

/** One area's level, as GraphQL lists them. */
public record AreaLevel(Area area, Level level) {
}
