package com.openframe.api.dto.access;

import com.openframe.core.exception.ValidationException;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** One area's level in a role edit. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AreaLevelInput {

    /** The area. */
    @NotNull
    private Area area;

    /** Its level. */
    @NotNull
    private Level level;

    /**
     * The levels a list names; an area left out is None.
     *
     * @throws ValidationException when an entry is incomplete, or an area is listed twice or at a level it does
     *                             not have
     */
    public static AccessLevels toLevels(List<AreaLevelInput> inputs) {
        Map<Area, Level> levels = new EnumMap<>(Area.class);
        for (AreaLevelInput input : inputs) {
            if (isIncomplete(input)) {
                throw new ValidationException("Every level needs an area and a level");
            }
            if (levels.put(input.getArea(), input.getLevel()) != null) {
                throw new ValidationException(input.getArea() + " is listed twice");
            }
            if (!input.getArea().canSet(input.getLevel())) {
                throw new ValidationException(input.getArea() + " has no " + input.getLevel() + " level");
            }
        }
        return AccessLevels.of(levels);
    }

    private static boolean isIncomplete(AreaLevelInput input) {
        return input == null || input.getArea() == null || input.getLevel() == null;
    }
}
