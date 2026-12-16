package com.openframe.api.dto.shared;

import lombok.experimental.UtilityClass;
import org.springframework.util.StringUtils;

/** A position in a list of PCs that shows the failed ones first: the group it is in and the last machine id read. */
@UtilityClass
public class FailedFirstCursor {

    private static final String FAILED_GROUP = "0:";
    private static final String OTHER_GROUP = "1:";
    private static final String FROM_START = "";

    public static String of(boolean failed, String machineId) {
        String group = failed ? FAILED_GROUP : OTHER_GROUP;
        return group + machineId;
    }

    public static boolean isValid(String position) {
        String afterFailedId = afterFailed(position);
        String afterOtherId = afterOther(position);
        return StringUtils.hasText(afterFailedId) || StringUtils.hasText(afterOtherId);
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
