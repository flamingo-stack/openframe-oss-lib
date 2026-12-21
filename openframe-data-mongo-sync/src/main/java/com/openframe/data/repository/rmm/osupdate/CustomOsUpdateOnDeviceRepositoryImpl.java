package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import lombok.RequiredArgsConstructor;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.ComparisonOperators;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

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
    private static final String FIELD_LAST_INSTALL_FAILED_AT = "lastInstallFailedAt";
    private static final String FIELD_LAST_SCAN_AT = "lastScanAt";
    private static final String FIELD_STABILITY_SCORE = "stabilityScore";
    private static final String FIELD_MACHINE_ID = "machineId";
    private static final String FIELD_OS_PRODUCT_NAME = "osProductName";
    private static final String OS_PRODUCT_NAMES = "osProductNames";

    private static final String SORT_STABILITY = "stability";
    // "date" of the updates of a device: when a FAILED update last failed, when the others were installed.
    private static final String SORT_DATE = "date";

    // The sort field of the devices of an update and the field of the row it sorts on.
    private static final Map<String, String> STORED_FIELD_BY_SORT_FIELD = Map.of(
            FIELD_PENDING_SINCE, FIELD_PENDING_SINCE,
            FIELD_INSTALLED_AT, FIELD_INSTALLED_AT,
            FIELD_LAST_SCAN_AT, FIELD_LAST_SCAN_AT,
            SORT_STABILITY, FIELD_STABILITY_SCORE);
    private static final OsUpdateSort NEWEST_PENDING_FIRST = new OsUpdateSort(FIELD_PENDING_SINCE, false);
    private static final OsUpdateSort LATEST_DATE_FIRST = new OsUpdateSort(SORT_DATE, false);

    private final MongoTemplate mongoTemplate;

    @Override
    public List<OsUpdateOnDevice> findPage(OsUpdate osUpdate, OsUpdateDeviceFilter filter, OsUpdateSort sort,
                                         String cursor, int limit) {
        List<Criteria> matching = matching(osUpdate, filter);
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
        return findPageWithoutValueLast(SORT_DATE, sort, cursor, limit,
                (conditions, order, rowLimit) -> findRowsOfDevice(ofDevice, conditions, order, rowLimit));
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

    private static Object toSortValue(OsUpdateOnDevice osUpdateOnDevice, OsUpdateSort sort) {
        return switch (sort.getField()) {
            case FIELD_INSTALLED_AT -> osUpdateOnDevice.getInstalledAt();
            case FIELD_LAST_SCAN_AT -> osUpdateOnDevice.getLastScanAt();
            case SORT_STABILITY -> osUpdateOnDevice.getStabilityScore();
            case SORT_DATE -> osUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.FAILED
                    ? osUpdateOnDevice.getLastInstallFailedAt()
                    : osUpdateOnDevice.getInstalledAt();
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
        return field != null && STORED_FIELD_BY_SORT_FIELD.containsKey(field);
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

    // The rows that have a value in the sort field first, then the rows that have none, by id.
    private static List<OsUpdateOnDevice> findPageWithoutValueLast(String storedField, OsUpdateSort sort,
                                                                   String cursor, int limit, RowReader rowReader) {
        OsUpdateKeysetCursor keysetCursor = parseCursor(cursor, storedField);
        boolean cursorAmongRowsWithoutValue = keysetCursor != null && keysetCursor.getValue() == null;
        Sort.Direction direction = directionOf(sort);
        List<OsUpdateOnDevice> page = new ArrayList<>();
        if (!cursorAmongRowsWithoutValue) {
            List<Criteria> withValue = new ArrayList<>();
            withValue.add(Criteria.where(storedField).ne(null));
            if (keysetCursor != null) {
                withValue.add(after(keysetCursor, storedField, sort));
            }
            Sort byValueThenId = Sort.by(direction, storedField, FIELD_ID);
            page.addAll(rowReader.read(withValue, byValueThenId, limit));
        }
        int missing = limit - page.size();
        if (missing > 0) {
            List<Criteria> withoutValue = new ArrayList<>();
            withoutValue.add(Criteria.where(storedField).is(null));
            if (cursorAmongRowsWithoutValue) {
                withoutValue.add(afterId(toId(keysetCursor), sort));
            }
            Sort byId = Sort.by(direction, FIELD_ID);
            page.addAll(rowReader.read(withoutValue, byId, missing));
        }
        return page;
    }

    private List<OsUpdateOnDevice> findRows(List<Criteria> matching, List<Criteria> conditions, Sort sort,
                                            int limit) {
        List<Criteria> allConditions = new ArrayList<>(matching);
        allConditions.addAll(conditions);
        Criteria rows = new Criteria().andOperator(allConditions);
        Query query = Query.query(rows).with(sort).limit(limit);
        return mongoTemplate.find(query, OsUpdateOnDevice.class);
    }

    // WARNING: an aggregation bypasses tenant scoping: ofDevice carries the tenantId.
    private List<OsUpdateOnDevice> findRowsOfDevice(Criteria ofDevice, List<Criteria> conditions, Sort sort,
                                                    int limit) {
        ConditionalOperators.Cond date = ConditionalOperators
                .when(ComparisonOperators.valueOf(FIELD_STATUS).equalToValue(OsUpdateOnDeviceStatus.FAILED.name()))
                .thenValueOf(FIELD_LAST_INSTALL_FAILED_AT)
                .otherwiseValueOf(FIELD_INSTALLED_AT);
        List<AggregationOperation> operations = List.of(
                Aggregation.match(ofDevice),
                Aggregation.addFields().addField(SORT_DATE).withValue(date).build(),
                Aggregation.match(new Criteria().andOperator(conditions)),
                Aggregation.sort(sort),
                Aggregation.limit(limit));
        Aggregation aggregation = Aggregation.newAggregation(operations);
        return mongoTemplate.aggregate(aggregation, OsUpdateOnDevice.class, OsUpdateOnDevice.class)
                .getMappedResults();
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
    private interface RowReader {
        List<OsUpdateOnDevice> read(List<Criteria> conditions, Sort sort, int limit);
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
