package com.openframe.api.dto.shared;

import lombok.experimental.UtilityClass;

import static org.springframework.util.StringUtils.hasText;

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
        String machineId = afterIn(position, FAILED_GROUP);
        if (machineId == null) {
            machineId = afterIn(position, OTHER_GROUP);
        }
        return hasText(machineId);
    }

    public static boolean isPastFailed(String position) {
        return afterOther(position) != null;
    }

    public static String afterFailed(String position) {
        return afterIn(position, FAILED_GROUP);
    }

    public static String afterOther(String position) {
        return afterIn(position, OTHER_GROUP);
    }

    private static String afterIn(String position, String group) {
        boolean inGroup = position != null && position.startsWith(group);
        return inGroup ? position.substring(group.length()) : null;
    }
}
