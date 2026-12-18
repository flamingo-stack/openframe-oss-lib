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
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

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
    private static final String FIELD_OS_PRODUCT_NAME = "osProductName";
    private static final String OS_PRODUCT_NAMES = "osProductNames";

    private static final Set<String> SORTABLE_FIELDS = Set.of(FIELD_PENDING_SINCE, FIELD_INSTALLED_AT);
    private static final OsUpdateSort NEWEST_PENDING_FIRST = new OsUpdateSort(FIELD_PENDING_SINCE, false);

    private final MongoTemplate mongoTemplate;

    // The rows that have a value in the sort field first, then the rows that have none, by id.
    @Override
    public List<OsUpdateOnDevice> findPage(OsUpdate osUpdate, OsUpdateDeviceFilter filter, OsUpdateSort sort,
                                         String cursor, int limit) {
        List<Criteria> matching = matching(osUpdate, filter);
        OsUpdateKeysetCursor keysetCursor =
                isBlank(cursor) ? null : OsUpdateKeysetCursor.parseWithOptionalInstant(cursor);
        boolean cursorAmongRowsWithoutValue = keysetCursor != null && keysetCursor.getInstant() == null;
        List<OsUpdateOnDevice> page = new ArrayList<>();
        if (!cursorAmongRowsWithoutValue) {
            List<OsUpdateOnDevice> rowsWithValue = findRowsWithValue(matching, sort, keysetCursor, limit);
            page.addAll(rowsWithValue);
        }
        int missing = limit - page.size();
        if (missing > 0) {
            ObjectId afterId = cursorAmongRowsWithoutValue ? toId(keysetCursor) : null;
            List<OsUpdateOnDevice> rowsWithoutValue = findRowsWithoutValue(matching, sort, afterId, missing);
            page.addAll(rowsWithoutValue);
        }
        return page;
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
        Instant sortValue = toSortValue(osUpdateOnDevice, sort);
        String id = osUpdateOnDevice.getId();
        return OsUpdateKeysetCursor.encode(sortValue, id);
    }

    private static Instant toSortValue(OsUpdateOnDevice osUpdateOnDevice, OsUpdateSort sort) {
        String sortField = sort.getField();
        if (FIELD_INSTALLED_AT.equals(sortField)) {
            return osUpdateOnDevice.getInstalledAt();
        }
        return osUpdateOnDevice.getPendingSince();
    }

    private static ObjectId toId(OsUpdateKeysetCursor keysetCursor) {
        String key = keysetCursor.getKey();
        return parseId(key);
    }

    @Override
    public boolean isSortableField(String field) {
        return field != null && SORTABLE_FIELDS.contains(field);
    }

    @Override
    public OsUpdateSort getDefaultSort() {
        return NEWEST_PENDING_FIRST;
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

    private List<OsUpdateOnDevice> findRowsWithValue(List<Criteria> matching, OsUpdateSort sort,
                                                   OsUpdateKeysetCursor keysetCursor, int limit) {
        String sortField = sort.getField();
        Criteria withValue = Criteria.where(sortField).ne(null);
        List<Criteria> conditions = new ArrayList<>(matching);
        conditions.add(withValue);
        if (keysetCursor != null) {
            Criteria afterCursor = after(keysetCursor, sort);
            conditions.add(afterCursor);
        }
        Criteria rowsWithValue = new Criteria().andOperator(conditions);
        Sort.Direction direction = directionOf(sort);
        Sort byValueThenId = Sort.by(direction, sortField, FIELD_ID);
        Query query = Query.query(rowsWithValue).with(byValueThenId).limit(limit);
        return mongoTemplate.find(query, OsUpdateOnDevice.class);
    }

    // afterId null = from the first of them.
    private List<OsUpdateOnDevice> findRowsWithoutValue(List<Criteria> matching, OsUpdateSort sort, ObjectId afterId,
                                                      int limit) {
        Criteria withoutValue = Criteria.where(sort.getField()).is(null);
        List<Criteria> conditions = new ArrayList<>(matching);
        conditions.add(withoutValue);
        if (afterId != null) {
            Criteria afterCursor = sort.isAscending()
                    ? Criteria.where(FIELD_ID).gt(afterId)
                    : Criteria.where(FIELD_ID).lt(afterId);
            conditions.add(afterCursor);
        }
        Criteria rowsWithoutValue = new Criteria().andOperator(conditions);
        Sort.Direction direction = directionOf(sort);
        Sort byId = Sort.by(direction, FIELD_ID);
        Query query = Query.query(rowsWithoutValue).with(byId).limit(limit);
        return mongoTemplate.find(query, OsUpdateOnDevice.class);
    }

    private static Criteria after(OsUpdateKeysetCursor keysetCursor, OsUpdateSort sort) {
        String sortField = sort.getField();
        Instant sortValue = keysetCursor.getInstant();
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
