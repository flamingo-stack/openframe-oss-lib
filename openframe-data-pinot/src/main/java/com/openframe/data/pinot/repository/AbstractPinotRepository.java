package com.openframe.data.pinot.repository;

import com.openframe.data.pinot.repository.exception.PinotQueryException;
import com.openframe.data.pinot.repository.exception.PinotQueryTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.apache.pinot.client.ResultSetGroup;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Base class for Pinot-backed repositories. Centralises query execution,
 * ResultSet iteration, and error handling so concrete repositories focus
 * only on their domain-specific row mapping.
 */
@Slf4j
public abstract class AbstractPinotRepository {

    // What Pinot returns for a STRING column a row never had (e.g. a dimension added after the row was published).
    protected static final String PINOT_NULL = "null";
    private static final Pattern TIMEOUT_ERROR_CODE = Pattern.compile("\"errorCode\":(240|250|400|427)\\b");

    protected final Connection pinotConnection;

    protected AbstractPinotRepository(Connection pinotConnection) {
        this.pinotConnection = pinotConnection;
    }

    /**
     * Executes a query and maps each row with the supplied mapper.
     * The mapper receives the ResultSet and returns a row-index → T function
     * so callers can cache column lookups once per ResultSet.
     */
    protected <T> List<T> executeQuery(String query, Function<ResultSet, Function<Integer, T>> mapper) {
        try {
            log.debug("Executing Pinot query: {}", query);
            ResultSetGroup resultSetGroup = pinotConnection.execute(query);
            ResultSet resultSet = resultSetGroup.getResultSet(PinotQueryBuilder.FIRST_RESULT_SET_INDEX);

            Function<Integer, T> rowMapper = mapper.apply(resultSet);
            return IntStream.range(0, resultSet.getRowCount())
                    .mapToObj(rowMapper::apply)
                    .collect(Collectors.toList());
        } catch (Exception e) {
            log.error("Error executing Pinot query: {}", query, e);
            throw failure("Failed to execute Pinot query: " + e.getMessage(), e);
        }
    }

    /**
     * Convenience: execute a query that selects one column and return its
     * non-null, non-empty string values.
     */
    protected List<String> executeSingleColumnQuery(String query) {
        return executeQuery(query, rs -> rowIndex -> {
            String value = rs.getString(rowIndex, PinotQueryBuilder.FIRST_COLUMN_INDEX);
            return (value != null && !value.isEmpty()) ? value : null;
        }).stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    /**
     * Convenience: execute a query with two columns (value, count) and return
     * an ordered {@code Map<value, count>}. Null/empty keys and Pinot's "null" sentinel are skipped.
     */
    protected Map<String, Integer> executeKeyCountQuery(String query) {
        try {
            log.debug("Executing Pinot query: {}", query);
            ResultSetGroup resultSetGroup = pinotConnection.execute(query);
            ResultSet resultSet = resultSetGroup.getResultSet(PinotQueryBuilder.FIRST_RESULT_SET_INDEX);

            Map<String, Integer> options = new LinkedHashMap<>();
            for (int i = 0; i < resultSet.getRowCount(); i++) {
                String value = resultSet.getString(i, PinotQueryBuilder.FIRST_COLUMN_INDEX);
                if (value != null && !value.isEmpty() && !PINOT_NULL.equals(value)) {
                    long count = resultSet.getLong(i, 1);
                    options.put(value, (int) count);
                }
            }
            return options;
        } catch (Exception e) {
            log.error("Error executing Pinot query: {}", query, e);
            throw failure("Failed to execute Pinot query: " + e.getMessage(), e);
        }
    }

    /**
     * Convenience: execute a COUNT(*) query and return the single integer result.
     */
    protected int executeCountQuery(String query) {
        try {
            log.debug("Executing Pinot count query: {}", query);
            ResultSetGroup resultSetGroup = pinotConnection.execute(query);
            ResultSet resultSet = resultSetGroup.getResultSet(PinotQueryBuilder.FIRST_RESULT_SET_INDEX);

            if (resultSet.getRowCount() > 0) {
                return (int) resultSet.getLong(0, PinotQueryBuilder.FIRST_COLUMN_INDEX);
            }
            return 0;
        } catch (Exception e) {
            log.error("Error executing Pinot count query: {}", query, e);
            throw failure("Failed to execute Pinot count query: " + e.getMessage(), e);
        }
    }

    /**
     * Build a column-name → index map for a ResultSet. Useful when the
     * query selects many columns and the mapper wants name-based access
     * instead of hardcoded indices.
     */
    // A column selected by the query but absent from the ResultSet means the Pinot schema has not
    // caught up with the deployed code. Degrade that one field to null rather than failing the page.
    protected String readString(ResultSet resultSet, int rowIndex, Map<String, Integer> columnIndexMap, String column) {
        Integer columnIndex = columnIndexMap.get(column);
        if (columnIndex == null) {
            log.debug("Column {} missing from Pinot result set - returning null", column);
            return null;
        }
        return resultSet.getString(rowIndex, columnIndex);
    }

    private static PinotQueryException failure(String message, Exception e) {
        boolean timedOut = TIMEOUT_ERROR_CODE.matcher(message).find();
        return timedOut ? new PinotQueryTimeoutException(message, e) : new PinotQueryException(message, e);
    }

    protected static String readNullableString(ResultSet resultSet, int rowIndex, Map<String, Integer> columnIndexMap,
                                               String column) {
        Integer columnIndex = columnIndexMap.get(column);
        String value = columnIndex == null ? PINOT_NULL : resultSet.getString(rowIndex, columnIndex);
        return PINOT_NULL.equals(value) ? null : value;
    }

    protected Map<String, Integer> buildColumnIndexMap(ResultSet resultSet) {
        Map<String, Integer> columnIndexMap = new HashMap<>();
        for (int i = 0; i < resultSet.getColumnCount(); i++) {
            columnIndexMap.put(resultSet.getColumnName(i), i);
        }
        return columnIndexMap;
    }
}
