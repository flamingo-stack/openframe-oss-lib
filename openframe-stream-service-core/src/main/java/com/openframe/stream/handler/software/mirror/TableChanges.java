package com.openframe.stream.handler.software.mirror;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** The changes a batch makes to one table: the last event of a row wins, so a row is either saved or deleted. */
final class TableChanges<T> {

    private final MirroredTable<T> table;
    private final Map<Object, T> saved = new LinkedHashMap<>();
    private final Set<Object> deleted = new HashSet<>();

    TableChanges(MirroredTable<T> table) {
        this.table = table;
    }

    void save(FleetRow row) {
        Object id = table.idOf().apply(row);
        T document = table.toDocument().apply(row);
        deleted.remove(id);
        saved.put(id, document);
    }

    void delete(FleetRow row) {
        Object id = table.idOf().apply(row);
        saved.remove(id);
        deleted.add(id);
    }

    Class<T> document() {
        return table.document();
    }

    Map<Object, T> saved() {
        return saved;
    }

    Collection<Object> deleted() {
        return deleted;
    }
}
