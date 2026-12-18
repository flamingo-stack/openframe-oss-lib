package com.openframe.api.exception;

import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.security.access.LevelDependencies.Dependency;
import lombok.Getter;

import java.util.List;
import java.util.stream.Collectors;

/** A role sets a level without the level it needs, e.g. Script runs Manage without Devices View. */
@Getter
public class LevelDependencyException extends BadRequestException {

    /** The dependencies the role breaks. */
    private final transient List<Dependency> unmet;

    public LevelDependencyException(List<Dependency> unmet) {
        super(ErrorCode.LEVEL_DEPENDENCY, message(unmet));
        this.unmet = List.copyOf(unmet);
    }

    private static String message(List<Dependency> unmet) {
        return unmet.stream()
                .map(dependency -> dependency.area() + " " + dependency.level() + " needs "
                        + dependency.requiredArea() + " " + dependency.requiredLevel())
                .collect(Collectors.joining("; "));
    }
}
