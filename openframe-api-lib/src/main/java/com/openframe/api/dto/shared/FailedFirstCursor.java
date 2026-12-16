package com.openframe.api.dto.shared;

import lombok.experimental.UtilityClass;
import org.springframework.util.StringUtils;

import java.util.Optional;

/** A position in a list of PCs that shows the failed ones first: the group it is in and the last machine id read. */
@UtilityClass
public class FailedFirstCursor {

    private static final String FAILED_GROUP = "0:";
    private static final String OTHER_GROUP = "1:";

    public static String of(boolean failed, String machineId) {
        String group = failed ? FAILED_GROUP : OTHER_GROUP;
        return group + machineId;
    }

    public static boolean isValid(String position) {
        Optional<String> machineId = afterFailed(position).or(() -> afterOther(position));
        return machineId.filter(StringUtils::hasText).isPresent();
    }

    public static boolean isPastFailed(String position) {
        return afterOther(position).isPresent();
    }

    public static Optional<String> afterFailed(String position) {
        return afterIn(position, FAILED_GROUP);
    }

    public static Optional<String> afterOther(String position) {
        return afterIn(position, OTHER_GROUP);
    }

    private static Optional<String> afterIn(String position, String group) {
        boolean inGroup = position != null && position.startsWith(group);
        if (!inGroup) {
            return Optional.empty();
        }
        String machineId = position.substring(group.length());
        return Optional.of(machineId);
    }
}
