package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import lombok.RequiredArgsConstructor;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.aggregation.GroupOperation;
import org.springframework.data.mongodb.core.aggregation.MatchOperation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.springframework.util.CollectionUtils.isEmpty;

@Repository
@RequiredArgsConstructor
public class CustomOsUpdateRepositoryImpl implements CustomOsUpdateRepository {

    private static final String FIELD_ID = "_id";
    private static final String FIELD_TENANT_ID = "tenantId";
    private static final String FIELD_PLATFORM = "platform";
    private static final String FIELD_CLASSIFICATION = "classification";
    private static final String FIELD_SEVERITY = "severity";
    private static final String FIELD_DISPLAY_NAME = "displayName";
    private static final String FIELD_KB_ARTICLE_IDS = "kbArticleIds";
    private static final String FIELD_CVE_IDS = "cveIds";
    private static final String FIELD_FIRST_SEEN_AT = "firstSeenAt";
    private static final String FIELD_PUBLISHED_AT = "publishedAt";
    private static final String FIELD_ENRICHED_AT = "enrichedAt";
    private static final String FIELD_UPDATE_COUNT = "updateCount";

    private static final Set<String> SORTABLE_FIELDS = Set.of(FIELD_FIRST_SEEN_AT, FIELD_PUBLISHED_AT);
    private static final OsUpdateSort NEWEST_SEEN_FIRST = new OsUpdateSort(FIELD_FIRST_SEEN_AT, false);
    private static final Sort LOWEST_ID_FIRST = Sort.by(Sort.Direction.ASC, FIELD_ID);

    private final MongoTemplate mongoTemplate;

    // The rows that have a value in the sort field first, then the rows that have none, by id.
    @Override
    public List<OsUpdate> findPage(String tenantId, OsUpdateFilter filter, OsUpdateSort sort, String cursor,
                                   int limit) {
        List<Criteria> matching = matching(tenantId, filter);
        OsUpdateKeysetCursor keysetCursor =
                isBlank(cursor) ? null : OsUpdateKeysetCursor.parseWithOptionalInstant(cursor);
        boolean cursorAmongRowsWithoutValue = keysetCursor != null && keysetCursor.getInstant() == null;
        List<OsUpdate> page = new ArrayList<>();
        if (!cursorAmongRowsWithoutValue) {
            List<OsUpdate> rowsWithValue = findRowsWithValue(matching, sort, keysetCursor, limit);
            page.addAll(rowsWithValue);
        }
        int missing = limit - page.size();
        if (missing > 0) {
            ObjectId afterId = cursorAmongRowsWithoutValue ? parseId(keysetCursor.getKey()) : null;
            List<OsUpdate> rowsWithoutValue = findRowsWithoutValue(matching, sort, afterId, missing);
            page.addAll(rowsWithoutValue);
        }
        return page;
    }

    @Override
    public String encodeCursor(OsUpdate osUpdate, OsUpdateSort sort) {
        Instant sortValue = FIELD_PUBLISHED_AT.equals(sort.getField())
                ? osUpdate.getPublishedAt()
                : osUpdate.getFirstSeenAt();
        String id = osUpdate.getId();
        return OsUpdateKeysetCursor.encode(sortValue, id);
    }

    @Override
    public boolean isSortableField(String field) {
        return field != null && SORTABLE_FIELDS.contains(field);
    }

    @Override
    public OsUpdateSort getDefaultSort() {
        return NEWEST_SEEN_FIRST;
    }

    @Override
    public long count(String tenantId, OsUpdateFilter filter) {
        List<Criteria> matching = matching(tenantId, filter);
        Criteria updates = new Criteria().andOperator(matching);
        Query query = Query.query(updates);
        return mongoTemplate.count(query, OsUpdate.class);
    }

    @Override
    public List<OsUpdateOptionCount> countByClassification(String tenantId, OsUpdateFilter filter) {
        OsUpdateFilter otherFieldsFilter = filter.toBuilder()
                .classifications(List.of())
                .build();
        List<Criteria> matchingOtherFields = matching(tenantId, otherFieldsFilter);
        return countByField(matchingOtherFields, FIELD_CLASSIFICATION);
    }

    @Override
    public List<OsUpdateOptionCount> countBySeverity(String tenantId, OsUpdateFilter filter) {
        OsUpdateFilter otherFieldsFilter = filter.toBuilder()
                .severities(List.of())
                .withoutSeverity(false)
                .build();
        List<Criteria> matchingOtherFields = matching(tenantId, otherFieldsFilter);
        return countByField(matchingOtherFields, FIELD_SEVERITY);
    }

    @Override
    public List<OsUpdate> findEnrichedBefore(String tenantId, Instant enrichedBefore, String afterId, int limit) {
        Criteria neverEnriched = Criteria.where(FIELD_ENRICHED_AT).is(null);
        Criteria enrichedEarlier = Criteria.where(FIELD_ENRICHED_AT).lt(enrichedBefore);
        Criteria stale = Criteria.where(FIELD_TENANT_ID).is(tenantId).orOperator(neverEnriched, enrichedEarlier);
        if (afterId != null) {
            ObjectId afterObjectId = parseId(afterId);
            stale.and(FIELD_ID).gt(afterObjectId);
        }
        Query query = Query.query(stale).with(LOWEST_ID_FIRST).limit(limit);
        return mongoTemplate.find(query, OsUpdate.class);
    }

    private static List<Criteria> matching(String tenantId, OsUpdateFilter filter) {
        Criteria ofTenant = Criteria.where(FIELD_TENANT_ID).is(tenantId);
        List<Criteria> conditions = new ArrayList<>();
        conditions.add(ofTenant);
        OsPlatform platform = filter.getPlatform();
        if (platform != null) {
            Criteria ofPlatform = Criteria.where(FIELD_PLATFORM).is(platform);
            conditions.add(ofPlatform);
        }
        List<OsUpdateClassification> classifications = filter.getClassifications();
        if (!isEmpty(classifications)) {
            Criteria ofClassifications = Criteria.where(FIELD_CLASSIFICATION).in(classifications);
            conditions.add(ofClassifications);
        }
        List<OsUpdateSeverity> severities = severitiesOf(filter);
        if (!severities.isEmpty()) {
            Criteria ofSeverities = Criteria.where(FIELD_SEVERITY).in(severities);
            conditions.add(ofSeverities);
        }
        String search = filter.getSearch();
        if (isNotBlank(search)) {
            Criteria matchingSearch = matchingSearch(search);
            conditions.add(matchingSearch);
        }
        Collection<String> osUpdateIds = filter.getOsUpdateIds();
        if (osUpdateIds != null) {
            Criteria ofOsUpdateIds = Criteria.where(FIELD_ID).in(osUpdateIds);
            conditions.add(ofOsUpdateIds);
        }
        return conditions;
    }

    // A null among the values matches the updates that have no severity.
    private static List<OsUpdateSeverity> severitiesOf(OsUpdateFilter filter) {
        List<OsUpdateSeverity> severities = new ArrayList<>();
        if (filter.getSeverities() != null) {
            severities.addAll(filter.getSeverities());
        }
        if (filter.isWithoutSeverity()) {
            severities.add(null);
        }
        return severities;
    }

    private List<OsUpdate> findRowsWithValue(List<Criteria> matching, OsUpdateSort sort,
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
        return mongoTemplate.find(query, OsUpdate.class);
    }

    // afterId null = from the first of them.
    private List<OsUpdate> findRowsWithoutValue(List<Criteria> matching, OsUpdateSort sort, ObjectId afterId,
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
        return mongoTemplate.find(query, OsUpdate.class);
    }

    private List<OsUpdateOptionCount> countByField(List<Criteria> matching, String field) {
        Criteria updates = new Criteria().andOperator(matching);
        MatchOperation matchUpdates = Aggregation.match(updates);
        GroupOperation countPerValue = Aggregation.group(field).count().as(FIELD_UPDATE_COUNT);
        Aggregation optionCounts = Aggregation.newAggregation(matchUpdates, countPerValue);
        AggregationResults<OsUpdateOptionCount> results =
                mongoTemplate.aggregate(optionCounts, OsUpdate.class, OsUpdateOptionCount.class);
        return results.getMappedResults();
    }

    // The search text is matched as it is typed, never as a pattern.
    private static Criteria matchingSearch(String search) {
        String quotedSearch = Pattern.quote(search.trim());
        Pattern containsSearch = Pattern.compile(quotedSearch, Pattern.CASE_INSENSITIVE);
        Criteria inDisplayName = Criteria.where(FIELD_DISPLAY_NAME).regex(containsSearch);
        Criteria inKbArticleIds = Criteria.where(FIELD_KB_ARTICLE_IDS).regex(containsSearch);
        Criteria inCveIds = Criteria.where(FIELD_CVE_IDS).regex(containsSearch);
        return new Criteria().orOperator(inDisplayName, inKbArticleIds, inCveIds);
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
            throw new BadRequestException("Invalid ObjectId in OS update cursor: " + hex);
        }
    }
}
