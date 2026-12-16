package com.openframe.api.service.shared;

import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.FailedFirstCursor;
import com.openframe.core.exception.BadRequestException;
import lombok.experimental.UtilityClass;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Pages a list of PCs that shows the failed ones first: two groups, each ordered by machine id. */
@UtilityClass
public class FailedFirstPages {

    private static final String FROM_START = "";
    private static final String PAGE_SIZE_RANGE = "Request between %d and %d %s";

    @FunctionalInterface
    public interface Group<S, T> {
        List<T> read(List<S> states, String afterMachineId, int size);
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

    public static String cursor(String position) {
        return CursorCodec.encode(position);
    }

    public static <S, T> List<T> read(String position, int size, Collection<S> states, S failedState,
                                      Group<S, T> group) {
        List<S> failed = states.contains(failedState) ? List.of(failedState) : List.of();
        List<S> others = states.stream().filter(state -> !failedState.equals(state)).toList();
        List<T> rows = new ArrayList<>();
        if (!FailedFirstCursor.isPastFailed(position)) {
            String afterFailedId = FailedFirstCursor.afterFailed(position);
            rows.addAll(readGroup(group, failed, afterFailedId, size));
        }
        int remaining = size - rows.size();
        if (remaining > 0) {
            String afterOtherId = FailedFirstCursor.afterOther(position);
            rows.addAll(readGroup(group, others, afterOtherId, remaining));
        }
        return rows;
    }

    private static <S, T> List<T> readGroup(Group<S, T> group, List<S> states, String afterMachineId, int size) {
        if (states.isEmpty()) {
            return List.of();
        }
        return group.read(states, afterMachineId, size);
    }
}
