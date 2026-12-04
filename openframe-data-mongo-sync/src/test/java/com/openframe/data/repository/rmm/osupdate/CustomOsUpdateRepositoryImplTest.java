package com.openframe.data.repository.rmm.osupdate;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomOsUpdateRepositoryImplTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String OS_UPDATE_ID = "6aff19c07ce86a3f0386ff82";
    private static final Instant FIRST_SEEN_AT = Instant.parse("2026-11-20T09:14:02Z");
    private static final Instant PUBLISHED_AT = Instant.parse("2026-11-11T18:00:00Z");
    private static final String CURSOR = FIRST_SEEN_AT.toEpochMilli() + "|" + OS_UPDATE_ID;
    private static final OsUpdateSort NEWEST_SEEN_FIRST = new OsUpdateSort("firstSeenAt", false);
    private static final OsUpdateSort NEWEST_PUBLISHED_FIRST = new OsUpdateSort("publishedAt", false);
    private static final OsUpdateSort OLDEST_PUBLISHED_FIRST = new OsUpdateSort("publishedAt", true);
    private static final Document OF_TENANT = new Document("tenantId", TENANT_ID);
    private static final Document SEEN = new Document("firstSeenAt", new Document("$ne", null));
    private static final Document PUBLISHED = new Document("publishedAt", new Document("$ne", null));
    private static final Document NOT_PUBLISHED = new Document("publishedAt", null);

    @Mock private MongoTemplate mongoTemplate;

    @Captor private ArgumentCaptor<Query> queryCaptor;
    @Captor private ArgumentCaptor<Aggregation> aggregationCaptor;

    @InjectMocks private CustomOsUpdateRepositoryImpl repository;

    private OsUpdate osUpdate;

    @BeforeEach
    void setUp() {
        osUpdate = OsUpdate.builder()
                .id(OS_UPDATE_ID)
                .tenantId(TENANT_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier("a1b2c3d4-0000-4444-8888-99aabbccddee:201")
                .firstSeenAt(FIRST_SEEN_AT)
                .publishedAt(PUBLISHED_AT)
                .build();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void findPage_noFilterAndNoCursor_firstPageOfTheTenantLatestSeenFirst(String cursor) {
        // setup
        List<OsUpdate> stored = List.of(osUpdate);
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(stored);
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, SEEN));

        // execution
        List<OsUpdate> page = repository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, cursor, 1);

        // verifications
        assertThat(page).containsExactly(osUpdate);
        Query query = queryCaptor.getValue();
        assertThat(query.getQueryObject()).isEqualTo(expectedFilter);
        assertThat(query.getSortObject().toJson()).isEqualTo(latestSeenFirst().toJson());
        assertThat(query.getLimit()).isEqualTo(1);
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(OsUpdate.class));
    }

    @Test
    void findPage_platformAndClassifications_bothNarrowThePage() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder()
                .platform(OsPlatform.WINDOWS)
                .classifications(List.of(OsUpdateClassification.SECURITY, OsUpdateClassification.DRIVER))
                .build();
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());
        Document ofClassifications = new Document("classification",
                new Document("$in", List.of(OsUpdateClassification.SECURITY, OsUpdateClassification.DRIVER)));
        Document expectedFilter = new Document("$and", List.of(
                OF_TENANT, new Document("platform", OsPlatform.WINDOWS), ofClassifications, SEEN));

        // execution
        repository.findPage(TENANT_ID, filter, NEWEST_SEEN_FIRST, null, 5);

        // verifications
        assertThat(queryCaptor.getAllValues().getFirst().getQueryObject()).isEqualTo(expectedFilter);
    }

    @Test
    void findPage_severitiesAndWithoutSeverity_anyOfThemOrNoSeverity() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder()
                .severities(List.of(OsUpdateSeverity.CRITICAL, OsUpdateSeverity.IMPORTANT))
                .withoutSeverity(true)
                .build();
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());
        Document ofSeverities = new Document("severity",
                new Document("$in", Arrays.asList(OsUpdateSeverity.CRITICAL, OsUpdateSeverity.IMPORTANT, null)));
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, ofSeverities, SEEN));

        // execution
        repository.findPage(TENANT_ID, filter, NEWEST_SEEN_FIRST, null, 5);

        // verifications
        assertThat(queryCaptor.getAllValues().getFirst().getQueryObject()).isEqualTo(expectedFilter);
    }

    @Test
    void findPage_onlyWithoutSeverity_theUpdatesThatHaveNone() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder().withoutSeverity(true).build();
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());
        Document withoutSeverity = new Document("severity", new Document("$in", Arrays.asList((Object) null)));
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, withoutSeverity, SEEN));

        // execution
        repository.findPage(TENANT_ID, filter, NEWEST_SEEN_FIRST, null, 5);

        // verifications
        assertThat(queryCaptor.getAllValues().getFirst().getQueryObject()).isEqualTo(expectedFilter);
    }

    @Test
    void findPage_emptyClassificationsEmptySeveritiesAndBlankSearch_noneNarrowsThePage() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder()
                .classifications(List.of())
                .severities(List.of())
                .search(" ")
                .build();
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, SEEN));

        // execution
        repository.findPage(TENANT_ID, filter, NEWEST_SEEN_FIRST, null, 5);

        // verifications
        assertThat(queryCaptor.getAllValues().getFirst().getQueryObject()).isEqualTo(expectedFilter);
    }

    @Test
    void findPage_search_matchesTheTypedTextInNameKbIdsAndCveIdsIgnoringCase() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder().search(" KB5051987 (x64).* ").build();
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());

        // execution
        repository.findPage(TENANT_ID, filter, NEWEST_SEEN_FIRST, null, 5);

        // verifications
        List<Document> conditions =
                queryCaptor.getAllValues().getFirst().getQueryObject().getList("$and", Document.class);
        List<Document> searchedFields = conditions.get(1).getList("$or", Document.class);
        assertThat(searchedFields)
                .extracting(searchedField -> searchedField.keySet().iterator().next())
                .containsExactly("displayName", "kbArticleIds", "cveIds");
        assertThat(searchedFields)
                .extracting(searchedField -> searchedField.values().iterator().next())
                .allSatisfy(searched -> assertThat((Pattern) searched)
                        .returns("\\QKB5051987 (x64).*\\E", Pattern::pattern)
                        .returns(Pattern.CASE_INSENSITIVE, Pattern::flags));
    }

    @Test
    void findPage_cursorOfAnUpdate_readsStrictlyAfterItByFirstSeenThenId() {
        // setup
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());
        Document seenEarlier = new Document("firstSeenAt", new Document("$lt", FIRST_SEEN_AT));
        Document seenTogetherOlderId = new Document("firstSeenAt", FIRST_SEEN_AT)
                .append("_id", new Document("$lt", new ObjectId(OS_UPDATE_ID)));
        Document keyset = new Document("$or", List.of(seenEarlier, seenTogetherOlderId));
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, SEEN, keyset));

        // execution
        repository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, CURSOR, 5);

        // verifications
        Query query = queryCaptor.getAllValues().getFirst();
        assertThat(query.getQueryObject()).isEqualTo(expectedFilter);
        assertThat(query.getSortObject().toJson()).isEqualTo(latestSeenFirst().toJson());
    }

    @Test
    void findPage_oldestPublishedFirstWithACursor_readsStrictlyAfterItByPublishedThenIdAscending() {
        // setup
        String cursor = PUBLISHED_AT.toEpochMilli() + "|" + OS_UPDATE_ID;
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());
        Document publishedLater = new Document("publishedAt", new Document("$gt", PUBLISHED_AT));
        Document publishedTogetherHigherId = new Document("publishedAt", PUBLISHED_AT)
                .append("_id", new Document("$gt", new ObjectId(OS_UPDATE_ID)));
        Document keyset = new Document("$or", List.of(publishedLater, publishedTogetherHigherId));
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, PUBLISHED, keyset));
        Document oldestPublishedFirst = new Document("publishedAt", 1).append("_id", 1);

        // execution
        repository.findPage(TENANT_ID, OsUpdateFilter.NONE, OLDEST_PUBLISHED_FIRST, cursor, 5);

        // verifications
        Query query = queryCaptor.getAllValues().getFirst();
        assertThat(query.getQueryObject()).isEqualTo(expectedFilter);
        assertThat(query.getSortObject().toJson()).isEqualTo(oldestPublishedFirst.toJson());
    }

    @Test
    void findPage_fewerPublishedUpdatesThanTheLimit_fillsThePageWithTheUpdatesNotPublished() {
        // setup
        OsUpdate notPublished = OsUpdate.builder().id("6aff19c07ce86a3f0386ff81").tenantId(TENANT_ID).build();
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class)))
                .thenReturn(List.of(osUpdate))
                .thenReturn(List.of(notPublished));
        Document expectedSecondFilter = new Document("$and", List.of(OF_TENANT, NOT_PUBLISHED));

        // execution
        List<OsUpdate> page = repository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_PUBLISHED_FIRST, null, 3);

        // verifications
        assertThat(page).containsExactly(osUpdate, notPublished);
        Query notPublishedQuery = queryCaptor.getAllValues().getLast();
        assertThat(notPublishedQuery.getQueryObject()).isEqualTo(expectedSecondFilter);
        assertThat(notPublishedQuery.getSortObject().toJson()).isEqualTo(new Document("_id", -1).toJson());
        assertThat(notPublishedQuery.getLimit()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"false, $lt, -1", "true, $gt, 1"})
    void findPage_cursorOfAnUpdateNotPublished_readsOnlyTheUpdatesNotPublishedAfterItById(
            boolean ascending, String expectedComparison, int expectedIdOrder) {
        // setup
        String cursor = "|" + OS_UPDATE_ID;
        OsUpdateSort byPublished = new OsUpdateSort("publishedAt", ascending);
        when(mongoTemplate.find(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(List.of());
        Document afterTheUpdate = new Document("_id", new Document(expectedComparison, new ObjectId(OS_UPDATE_ID)));
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, NOT_PUBLISHED, afterTheUpdate));

        // execution
        repository.findPage(TENANT_ID, OsUpdateFilter.NONE, byPublished, cursor, 5);

        // verifications
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(OsUpdate.class));
        Query query = queryCaptor.getValue();
        assertThat(query.getQueryObject()).isEqualTo(expectedFilter);
        assertThat(query.getSortObject().toJson()).isEqualTo(new Document("_id", expectedIdOrder).toJson());
        assertThat(query.getLimit()).isEqualTo(5);
    }

    @ParameterizedTest
    @CsvSource({
            "1795142470000,                          no separator",
            "yesterday|6aff19c07ce86a3f0386ff82,     Unparseable epoch millis",
            "1795142470000|not-an-object-id,         Invalid ObjectId",
            "|not-an-object-id,                      Invalid ObjectId"
    })
    void findPage_cursorOfAnotherShape_throwsBadRequest(String cursor, String expectedMessage) {
        // setup

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> repository.findPage(TENANT_ID, OsUpdateFilter.NONE, NEWEST_SEEN_FIRST, cursor, 5));

        // verifications
        assertThat(ex.getMessage()).contains(expectedMessage);
    }

    @Test
    void encodeCursor_latestSeenFirst_firstSeenMillisThenId() {
        // setup

        // execution
        String cursor = repository.encodeCursor(osUpdate, NEWEST_SEEN_FIRST);

        // verifications
        assertThat(cursor).isEqualTo(CURSOR);
    }

    @Test
    void encodeCursor_byPublished_publishedMillisThenId() {
        // setup

        // execution
        String cursor = repository.encodeCursor(osUpdate, OLDEST_PUBLISHED_FIRST);

        // verifications
        assertThat(cursor).isEqualTo(PUBLISHED_AT.toEpochMilli() + "|" + OS_UPDATE_ID);
    }

    @Test
    void encodeCursor_byPublishedOfAnUpdateNotPublished_onlyTheId() {
        // setup
        osUpdate.setPublishedAt(null);

        // execution
        String cursor = repository.encodeCursor(osUpdate, NEWEST_PUBLISHED_FIRST);

        // verifications
        assertThat(cursor).isEqualTo("|" + OS_UPDATE_ID);
    }

    @ParameterizedTest
    @CsvSource({"firstSeenAt, true", "publishedAt, true", "displayName, false", "severity, false", "'', false"})
    void isSortableField_field_onlyTheTimesOfAnUpdate(String field, boolean expected) {
        // setup

        // execution
        boolean sortable = repository.isSortableField(field);

        // verifications
        assertThat(sortable).isEqualTo(expected);
    }

    @Test
    void isSortableField_noField_false() {
        // setup

        // execution
        boolean sortable = repository.isSortableField(null);

        // verifications
        assertThat(sortable).isFalse();
    }

    @Test
    void getDefaultSort_latestSeenFirst() {
        // setup

        // execution
        OsUpdateSort defaultSort = repository.getDefaultSort();

        // verifications
        assertThat(defaultSort).isEqualTo(NEWEST_SEEN_FIRST);
    }

    @Test
    void count_filter_countsTheUpdatesOfTheWholeFilter() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder()
                .classifications(List.of(OsUpdateClassification.SECURITY))
                .withoutSeverity(true)
                .build();
        when(mongoTemplate.count(queryCaptor.capture(), eq(OsUpdate.class))).thenReturn(7L);
        Document ofClassifications =
                new Document("classification", new Document("$in", List.of(OsUpdateClassification.SECURITY)));
        Document withoutSeverity = new Document("severity", new Document("$in", Arrays.asList((Object) null)));
        Document expectedFilter = new Document("$and", List.of(OF_TENANT, ofClassifications, withoutSeverity));

        // execution
        long updateCount = repository.count(TENANT_ID, filter);

        // verifications
        assertThat(updateCount).isEqualTo(7L);
        assertThat(queryCaptor.getValue().getQueryObject()).isEqualTo(expectedFilter);
    }

    @Test
    void countByClassification_filterWithClassifications_groupsTheUpdatesOfTheOtherFieldsByClassification() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder()
                .classifications(List.of(OsUpdateClassification.SECURITY))
                .severities(List.of(OsUpdateSeverity.CRITICAL))
                .build();
        List<OsUpdateOptionCount> stored = List.of(new OsUpdateOptionCount("SECURITY", 3));
        stubOptionCounts(stored);

        // execution
        List<OsUpdateOptionCount> optionCounts = repository.countByClassification(TENANT_ID, filter);

        // verifications
        assertThat(optionCounts).isEqualTo(stored);
        String pipeline = aggregationCaptor.getValue().toString();
        assertThat(pipeline)
                .contains("\"severity\"")
                .contains("\"_id\" : \"$classification\"")
                .doesNotContain("\"classification\" :");
    }

    @Test
    void countBySeverity_filterWithSeverities_groupsTheUpdatesOfTheOtherFieldsBySeverity() {
        // setup
        OsUpdateFilter filter = OsUpdateFilter.builder()
                .classifications(List.of(OsUpdateClassification.SECURITY))
                .severities(List.of(OsUpdateSeverity.CRITICAL))
                .withoutSeverity(true)
                .build();
        List<OsUpdateOptionCount> stored = List.of(new OsUpdateOptionCount(null, 2));
        stubOptionCounts(stored);

        // execution
        List<OsUpdateOptionCount> optionCounts = repository.countBySeverity(TENANT_ID, filter);

        // verifications
        assertThat(optionCounts).isEqualTo(stored);
        String pipeline = aggregationCaptor.getValue().toString();
        assertThat(pipeline)
                .contains("\"classification\"")
                .contains("\"_id\" : \"$severity\"")
                .doesNotContain("\"severity\" :");
    }

    @SuppressWarnings("unchecked")
    private void stubOptionCounts(List<OsUpdateOptionCount> stored) {
        AggregationResults<OsUpdateOptionCount> results = mock(AggregationResults.class);
        when(results.getMappedResults()).thenReturn(stored);
        when(mongoTemplate.aggregate(aggregationCaptor.capture(), eq(OsUpdate.class), eq(OsUpdateOptionCount.class)))
                .thenReturn(results);
    }

    private static Document latestSeenFirst() {
        return new Document("firstSeenAt", -1).append("_id", -1);
    }
}
