package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import lombok.RequiredArgsConstructor;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.springframework.util.CollectionUtils.isEmpty;

@Repository
@RequiredArgsConstructor
public class CustomOsUpdateOnDeviceRepositoryImpl implements CustomOsUpdateOnDeviceRepository {

    private static final String FIELD_ID = "_id";
    private static final String FIELD_TENANT_ID = "tenantId";
    private static final String FIELD_PLATFORM = "platform";
    private static final String FIELD_IDENTIFIER = "identifier";
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_ORGANIZATION_ID = "organizationId";
    private static final String FIELD_PENDING_SINCE = "pendingSince";
    private static final String FIELD_INSTALLED_AT = "installedAt";
    private static final String FIELD_STATUS_AT = "statusAt";
    private static final String FIELD_LAST_SCAN_AT = "lastScanAt";
    private static final String FIELD_STABILITY_SCORE = "stabilityScore";
    private static final String FIELD_MACHINE_ID = "machineId";
    private static final String FIELD_OS_PRODUCT_NAME = "osProductName";
    private static final String OS_PRODUCT_NAMES = "osProductNames";

    private static final String SORT_STABILITY = "stability";
    // "date" of the updates of a device: statusAt of the row.
    private static final String SORT_DATE = "date";

    // The sort fields of the devices of an update that the row holds, and the field of the row each sorts on.
    // lastScanAt is sorted on the DeviceOsState of each device.
    private static final Map<String, String> STORED_FIELD_BY_SORT_FIELD = Map.of(
            FIELD_PENDING_SINCE, FIELD_PENDING_SINCE,
            FIELD_INSTALLED_AT, FIELD_INSTALLED_AT,
            SORT_STABILITY, FIELD_STABILITY_SCORE);
    private static final OsUpdateSort NEWEST_PENDING_FIRST = new OsUpdateSort(FIELD_PENDING_SINCE, false);
    private static final OsUpdateSort LATEST_DATE_FIRST = new OsUpdateSort(SORT_DATE, false);

    private final MongoTemplate mongoTemplate;

    @Override
    public List<OsUpdateOnDevice> findPage(OsUpdate osUpdate, OsUpdateDeviceFilter filter, OsUpdateSort sort,
                                         String cursor, int limit) {
        List<Criteria> matching = matching(osUpdate, filter);
        if (FIELD_LAST_SCAN_AT.equals(sort.getField())) {
            return findPageByLastScan(osUpdate.getTenantId(), matching, sort, cursor, limit);
        }
        String storedField = STORED_FIELD_BY_SORT_FIELD.get(sort.getField());
        return findPageWithoutValueLast(storedField, sort, cursor, limit,
                (conditions, order, rowLimit) -> findRows(matching, conditions, order, rowLimit));
    }

    @Override
    public List<OsUpdateOnDevice> findPageOfDevice(String tenantId, String machineId,
                                                   Collection<OsUpdateOnDeviceStatus> statuses, OsUpdateSort sort,
                                                   String cursor, int limit) {
        Criteria ofDevice = Criteria.where(FIELD_TENANT_ID).is(tenantId).and(FIELD_MACHINE_ID).is(machineId);
        if (!isEmpty(statuses)) {
            ofDevice.and(FIELD_STATUS).in(statuses);
        }
        List<Criteria> matching = List.of(ofDevice);
        return findPageWithoutValueLast(FIELD_STATUS_AT, sort, cursor, limit,
                (conditions, order, rowLimit) -> findRows(matching, conditions, order, rowLimit));
    }

    // WARNING: every field the match and the group read is in the index tenant_platform_identifier_product: one more
    // field read here makes the query fetch each row of the page's updates.
    @Override
    public List<OsUpdateProductNamesOfIdentifier> findProductNamesByIdentifier(OsPlatform platform,
                                                                               Collection<String> identifiers,
                                                                               Collection<String> organizationIds,
                                                                               String tenantId) {
        Criteria criteria = Criteria.where(FIELD_TENANT_ID).is(tenantId)
                .and(FIELD_PLATFORM).is(platform)
                .and(FIELD_IDENTIFIER).in(identifiers)
                .and(FIELD_OS_PRODUCT_NAME).nin(Arrays.asList(null, ""));
        if (!isEmpty(organizationIds)) {
            criteria.and(FIELD_ORGANIZATION_ID).in(organizationIds);
        }
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.group(FIELD_IDENTIFIER).addToSet(FIELD_OS_PRODUCT_NAME).as(OS_PRODUCT_NAMES));
        return mongoTemplate.aggregate(aggregation, OsUpdateOnDevice.class, OsUpdateProductNamesOfIdentifier.class)
                .getMappedResults();
    }

    @Override
    public String encodeCursor(OsUpdateOnDevice osUpdateOnDevice, OsUpdateSort sort) {
        Object sortValue = toSortValue(osUpdateOnDevice, sort);
        String id = osUpdateOnDevice.getId();
        return OsUpdateKeysetCursor.encode(sortValue, id);
    }

    @Override
    public String encodeCursor(OsUpdateOnDevice osUpdateOnDevice, DeviceOsState deviceOsState, OsUpdateSort sort) {
        if (!FIELD_LAST_SCAN_AT.equals(sort.getField())) {
            return encodeCursor(osUpdateOnDevice, sort);
        }
        return deviceOsState == null
                ? OsUpdateKeysetCursor.encode(null, osUpdateOnDevice.getId())
                : OsUpdateKeysetCursor.encode(deviceOsState.getLastScanAt(), deviceOsState.getId());
    }

    private static Object toSortValue(OsUpdateOnDevice osUpdateOnDevice, OsUpdateSort sort) {
        return switch (sort.getField()) {
            case FIELD_INSTALLED_AT -> osUpdateOnDevice.getInstalledAt();
            case SORT_STABILITY -> osUpdateOnDevice.getStabilityScore();
            case SORT_DATE -> osUpdateOnDevice.getStatusAt();
            default -> osUpdateOnDevice.getPendingSince();
        };
    }

    private static OsUpdateKeysetCursor parseCursor(String cursor, String storedField) {
        if (isBlank(cursor)) {
            return null;
        }
        return FIELD_STABILITY_SCORE.equals(storedField)
                ? OsUpdateKeysetCursor.parseWithOptionalNumber(cursor)
                : OsUpdateKeysetCursor.parseWithOptionalInstant(cursor);
    }

    private static ObjectId toId(OsUpdateKeysetCursor keysetCursor) {
        String key = keysetCursor.getKey();
        return parseId(key);
    }

    @Override
    public boolean isSortableField(String field) {
        return field != null && (STORED_FIELD_BY_SORT_FIELD.containsKey(field) || FIELD_LAST_SCAN_AT.equals(field));
    }

    @Override
    public OsUpdateSort getDefaultSort() {
        return NEWEST_PENDING_FIRST;
    }

    @Override
    public boolean isSortableFieldOfDevice(String field) {
        return SORT_DATE.equals(field);
    }

    @Override
    public OsUpdateSort getDefaultSortOfDevice() {
        return LATEST_DATE_FIRST;
    }

    private static List<Criteria> matching(OsUpdate osUpdate, OsUpdateDeviceFilter filter) {
        String tenantId = osUpdate.getTenantId();
        OsPlatform platform = osUpdate.getPlatform();
        String identifier = osUpdate.getIdentifier();
        Criteria ofUpdate = Criteria.where(FIELD_TENANT_ID).is(tenantId)
                .and(FIELD_PLATFORM).is(platform)
                .and(FIELD_IDENTIFIER).is(identifier);
        List<Criteria> conditions = new ArrayList<>();
        conditions.add(ofUpdate);
        List<OsUpdateOnDeviceStatus> statuses = filter.getStatuses();
        if (!isEmpty(statuses)) {
            Criteria ofStatuses = Criteria.where(FIELD_STATUS).in(statuses);
            conditions.add(ofStatuses);
        }
        List<String> organizationIds = filter.getOrganizationIds();
        if (!isEmpty(organizationIds)) {
            Criteria ofOrganizations = Criteria.where(FIELD_ORGANIZATION_ID).in(organizationIds);
            conditions.add(ofOrganizations);
        }
        return conditions;
    }

    // The devices of the matching rows by the lastScanAt of their DeviceOsState: the page is read on the states,
    // then the rows of its devices.
    // WARNING: a row whose device has no DeviceOsState is not listed by this sort. The report saves the state before
    // the rows and the device's removal deletes both.
    private List<OsUpdateOnDevice> findPageByLastScan(String tenantId, List<Criteria> matching, OsUpdateSort sort,
                                                      String cursor, int limit) {
        Query matchingRows = Query.query(new Criteria().andOperator(matching));
        List<String> machineIds =
                mongoTemplate.findDistinct(matchingRows, FIELD_MACHINE_ID, OsUpdateOnDevice.class, String.class);
        if (machineIds.isEmpty()) {
            return List.of();
        }
        List<Criteria> ofMachines =
                List.of(Criteria.where(FIELD_TENANT_ID).is(tenantId).and(FIELD_MACHINE_ID).in(machineIds));
        List<DeviceOsState> deviceOsStates = findPageWithoutValueLast(FIELD_LAST_SCAN_AT, sort, cursor, limit,
                (conditions, order, stateLimit) ->
                        find(ofMachines, conditions, order, stateLimit, DeviceOsState.class));
        if (deviceOsStates.isEmpty()) {
            return List.of();
        }
        List<String> pageMachineIds = deviceOsStates.stream()
                .map(DeviceOsState::getMachineId)
                .toList();
        List<Criteria> ofPageMachines = List.of(Criteria.where(FIELD_MACHINE_ID).in(pageMachineIds));
        Map<String, OsUpdateOnDevice> rowByMachineId = find(matching, ofPageMachines, Sort.unsorted(),
                pageMachineIds.size(), OsUpdateOnDevice.class).stream()
                .collect(Collectors.toMap(OsUpdateOnDevice::getMachineId, Function.identity()));
        return pageMachineIds.stream()
                .map(rowByMachineId::get)
                .filter(Objects::nonNull)
                .toList();
    }

    // The documents that have a value in the sort field first, then the ones that have none, by id.
    private static <T> List<T> findPageWithoutValueLast(String storedField, OsUpdateSort sort, String cursor,
                                                        int limit, PageReader<T> pageReader) {
        OsUpdateKeysetCursor keysetCursor = parseCursor(cursor, storedField);
        boolean cursorAmongRowsWithoutValue = keysetCursor != null && keysetCursor.getValue() == null;
        Sort.Direction direction = directionOf(sort);
        List<T> page = new ArrayList<>();
        if (!cursorAmongRowsWithoutValue) {
            List<Criteria> withValue = new ArrayList<>();
            withValue.add(Criteria.where(storedField).ne(null));
            if (keysetCursor != null) {
                withValue.add(after(keysetCursor, storedField, sort));
            }
            Sort byValueThenId = Sort.by(direction, storedField, FIELD_ID);
            page.addAll(pageReader.read(withValue, byValueThenId, limit));
        }
        int missing = limit - page.size();
        if (missing > 0) {
            List<Criteria> withoutValue = new ArrayList<>();
            withoutValue.add(Criteria.where(storedField).is(null));
            if (cursorAmongRowsWithoutValue) {
                withoutValue.add(afterId(toId(keysetCursor), sort));
            }
            Sort byId = Sort.by(direction, FIELD_ID);
            page.addAll(pageReader.read(withoutValue, byId, missing));
        }
        return page;
    }

    private List<OsUpdateOnDevice> findRows(List<Criteria> matching, List<Criteria> conditions, Sort sort,
                                            int limit) {
        return find(matching, conditions, sort, limit, OsUpdateOnDevice.class);
    }

    private <T> List<T> find(List<Criteria> matching, List<Criteria> conditions, Sort sort, int limit,
                             Class<T> documentClass) {
        List<Criteria> allConditions = new ArrayList<>(matching);
        allConditions.addAll(conditions);
        Criteria documents = new Criteria().andOperator(allConditions);
        Query query = Query.query(documents).with(sort).limit(limit);
        return mongoTemplate.find(query, documentClass);
    }

    private static Criteria afterId(ObjectId id, OsUpdateSort sort) {
        return sort.isAscending()
                ? Criteria.where(FIELD_ID).gt(id)
                : Criteria.where(FIELD_ID).lt(id);
    }

    private static Criteria after(OsUpdateKeysetCursor keysetCursor, String sortField, OsUpdateSort sort) {
        Object sortValue = keysetCursor.getValue();
        ObjectId id = parseId(keysetCursor.getKey());
        if (sort.isAscending()) {
            Criteria later = Criteria.where(sortField).gt(sortValue);
            Criteria togetherHigherId = Criteria.where(sortField).is(sortValue).and(FIELD_ID).gt(id);
            return new Criteria().orOperator(later, togetherHigherId);
        }
        Criteria earlier = Criteria.where(sortField).lt(sortValue);
        Criteria togetherLowerId = Criteria.where(sortField).is(sortValue).and(FIELD_ID).lt(id);
        return new Criteria().orOperator(earlier, togetherLowerId);
    }

    @FunctionalInterface
    private interface PageReader<T> {
        List<T> read(List<Criteria> conditions, Sort sort, int limit);
    }

    private static Sort.Direction directionOf(OsUpdateSort sort) {
        return sort.isAscending() ? Sort.Direction.ASC : Sort.Direction.DESC;
    }

    private static ObjectId parseId(String hex) {
        try {
            return new ObjectId(hex);
        } catch (IllegalArgumentException invalid) {
            throw new BadRequestException("Invalid ObjectId in OS update device cursor: " + hex);
        }
    }
}
