package com.openframe.api.dto.shared;

import lombok.experimental.UtilityClass;

import static org.springframework.util.StringUtils.hasText;

@UtilityClass
public class FailedFirstCursor {

    private static final String FAILED_GROUP = "0:";
    private static final String OTHER_GROUP = "1:";
    private static final String FROM_START = "";

    public static <S extends Enum<S>> String of(String machineId, S state, S failedState) {
        if (state == failedState) {
            return failed(machineId);
        }
        return other(machineId);
    }

    public static String failed(String machineId) {
        return FAILED_GROUP + machineId;
    }

    public static String other(String machineId) {
        return OTHER_GROUP + machineId;
    }

    public static boolean isValid(String position) {
        String afterFailedId = afterFailed(position);
        String afterOtherId = afterOther(position);
        return hasText(afterFailedId) || hasText(afterOtherId);
    }

    public static boolean isPastFailed(String position) {
        return isIn(position, OTHER_GROUP);
    }

    // An empty id means the group is read from its start.
    public static String afterFailed(String position) {
        return afterIn(position, FAILED_GROUP);
    }

    public static String afterOther(String position) {
        return afterIn(position, OTHER_GROUP);
    }

    private static String afterIn(String position, String group) {
        if (!isIn(position, group)) {
            return FROM_START;
        }
        return position.substring(group.length());
    }

    private static boolean isIn(String position, String group) {
        return position != null && position.startsWith(group);
    }
}
