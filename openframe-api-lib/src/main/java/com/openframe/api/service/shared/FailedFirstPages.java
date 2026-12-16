package com.openframe.api.service.shared;

import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.FailedFirstCursor;
import com.openframe.core.exception.BadRequestException;
import lombok.experimental.UtilityClass;

import java.util.ArrayList;
import java.util.List;

/** Pages a list of PCs that shows the failed ones first: two groups, each ordered by machine id. */
@UtilityClass
public class FailedFirstPages {

    private static final String FROM_START = "";
    private static final String PAGE_SIZE_RANGE = "Request between %d and %d %s";

    @FunctionalInterface
    public interface Group<T> {
        List<T> read(String afterMachineId, int size);
    }

    public static String position(String after, String invalidCursorMessage) {
        if (after == null) {
            return FROM_START;
        }
        String position = CursorCodec.decode(after);
        return requireValid(position, invalidCursorMessage);
    }

    public static String requireValid(String position, String invalidCursorMessage) {
        if (!FailedFirstCursor.isValid(position)) {
            throw new BadRequestException(invalidCursorMessage);
        }
        return position;
    }

    public static int pageSize(Integer first, int defaultSize, String rows) {
        int size = first == null ? defaultSize : first;
        if (size < CursorPaginationCriteria.MIN_PAGE_SIZE || size > CursorPaginationCriteria.MAX_PAGE_SIZE) {
            String message = PAGE_SIZE_RANGE.formatted(CursorPaginationCriteria.MIN_PAGE_SIZE,
                    CursorPaginationCriteria.MAX_PAGE_SIZE, rows);
            throw new BadRequestException(message);
        }
        return size;
    }

    public static String cursor(boolean failed, String machineId) {
        String position = FailedFirstCursor.of(failed, machineId);
        return CursorCodec.encode(position);
    }

    public static <T> List<T> read(String position, int size, Group<T> failed, Group<T> others) {
        List<T> rows = new ArrayList<>();
        if (!FailedFirstCursor.isPastFailed(position)) {
            String afterFailedId = FailedFirstCursor.afterFailed(position);
            rows.addAll(failed.read(afterFailedId, size));
        }
        int remaining = size - rows.size();
        if (remaining > 0) {
            String afterOtherId = FailedFirstCursor.afterOther(position);
            rows.addAll(others.read(afterOtherId, remaining));
        }
        return rows;
    }
}
