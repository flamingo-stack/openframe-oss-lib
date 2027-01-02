package com.openframe.data.repository.rmm.software;

import com.openframe.core.util.SoftwareNames;
import com.openframe.data.document.rmm.software.DeviceSoftware;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

@Repository
@RequiredArgsConstructor
public class DeviceSoftwareAggregationRepositoryImpl implements DeviceSoftwareAggregationRepository {

    private static final List<Object> NULL_ONLY = Collections.singletonList(null);

    private final MongoTemplate mongoTemplate;

    @Override
    public Optional<SoftwareTitleRollup> rollUpTitle(String tenantId, Long softwareTitleId) {
        List<AggregationOperation> stages = List.of(
                ctx -> new Document("$match", new Document("tenantId", tenantId)
                        .append("softwareTitleId", softwareTitleId)
                        .append("machineConnected", true)),
                ctx -> new Document("$sort", new Document("machineId", 1)),
                ctx -> new Document("$facet", new Document("summary", List.of(titleGroup(), titleFields()))
                        .append("devicesByVersion", versionCounts())));
        Document facets = aggregate(stages).getFirst();
        return facets.getList("summary", Document.class).stream().findFirst()
                .map(summary -> toTitleRollup(summary, facets.getList("devicesByVersion", Document.class)));
    }

    @Override
    public Map<Long, SoftwareTitleRollup> rollUpTitles(String tenantId, List<Long> titleIds) {
        List<AggregationOperation> stages = List.of(
                ctx -> new Document("$match", new Document("tenantId", tenantId)
                        .append("softwareTitleId", new Document("$in", titleIds))
                        .append("machineConnected", true)),
                ctx -> new Document("$sort", new Document("machineId", 1)),
                ctx -> new Document("$facet", new Document("summary", List.of(titleGroup(), titleFields()))
                        .append("devicesByVersion", versionCounts())),
                ctx -> new Document("$unwind", "$summary"),
                ctx -> new Document("$project", new Document("summary", 1)
                        .append("counts", new Document("$filter", new Document("input", "$devicesByVersion")
                                .append("cond", new Document("$eq", List.of("$$this.titleId", "$summary._id")))))));
        return aggregate(stages).stream()
                .collect(Collectors.toMap(doc -> titleIdOf(doc.get("summary", Document.class)),
                        doc -> toTitleRollup(doc.get("summary", Document.class), doc.getList("counts", Document.class))));
    }

    private static Document titleGroup() {
        return new Document("$group", new Document("_id", "$softwareTitleId")
                .append("devicesCount", new Document("$sum", ifString("$machineId", 1, 0)))
                .append("names", new Document("$push", nonBlankOrRemove("$name")))
                .append("source", new Document("$first", "$source"))
                .append("vendors", new Document("$push", nonBlankOrRemove("$vendor")))
                .append("upgradeCodes", new Document("$push", nonBlankOrRemove("$upgradeCode")))
                .append("versionLists", new Document("$addToSet", orEmpty("$versions")))
                .append("cveLists", new Document("$addToSet", orEmpty("$vulnerabilities")))
                .append("arpKeyLists", new Document("$addToSet", orEmpty("$arpKeys")))
                .append("packageFamilyNameLists", new Document("$addToSet", orEmpty("$packageFamilyNames")))
                .append("installerTypeLists", new Document("$addToSet", orEmpty("$installerTypes")))
                .append("wingetIds", new Document("$addToSet", "$wingetId"))
                .append("bundleIdentifier", new Document("$min", nonBlankOrRemove("$bundleIdentifier")))
                .append("appFileNameLists", new Document("$addToSet", orEmpty("$appFileNames")))
                .append("topLevelApp", new Document("$max", "$topLevelApp"))
                .append("systemComponentReported", new Document("$sum", new Document("$cond",
                        List.of(new Document("$eq", List.of(new Document("$type", "$systemComponent"), "bool")), 1, 0))))
                .append("systemComponentSet", new Document("$sum", new Document("$cond",
                        List.of(new Document("$eq", List.of("$systemComponent", true)), 1, 0)))));
    }

    private static Document titleFields() {
        return new Document("$project", new Document("_id", 1)
                .append("devicesCount", 1)
                .append("names", 1)
                .append("source", 1)
                .append("systemComponentReported", 1)
                .append("systemComponentSet", 1)
                .append("vendor", new Document("$arrayElemAt", List.of("$vendors", 0)))
                .append("upgradeCode", new Document("$arrayElemAt", List.of("$upgradeCodes", 0)))
                .append("versions", union("$versionLists"))
                .append("cveCount", new Document("$size", new Document("$setDifference",
                        List.of(union("$cveLists"), NULL_ONLY))))
                .append("arpKeys", union("$arpKeyLists"))
                .append("packageFamilyNames", union("$packageFamilyNameLists"))
                .append("installerTypes", union("$installerTypeLists"))
                .append("wingetIds", 1)
                .append("bundleIdentifier", 1)
                .append("appFileNames", union("$appFileNameLists"))
                .append("topLevelApp", 1));
    }

    private static List<Document> versionCounts() {
        return List.of(
                new Document("$unwind", "$versions"),
                new Document("$match", new Document("versions", new Document("$type", "string"))),
                new Document("$group", new Document("_id", new Document("titleId", "$softwareTitleId")
                        .append("version", "$versions")).append("devices", new Document("$sum", 1))),
                new Document("$project", new Document("_id", "$_id.version")
                        .append("titleId", "$_id.titleId").append("devices", 1)));
    }

    @Override
    public Optional<CveRollup> rollUpCve(String tenantId, String cveId) {
        return Optional.ofNullable(rollUpCves(tenantId, List.of(cveId)).get(cveId));
    }

    @Override
    public Map<String, CveRollup> rollUpCves(String tenantId, List<String> cveIds) {
        List<AggregationOperation> stages = List.of(
                ctx -> new Document("$match", new Document("tenantId", tenantId)
                        .append("vulnerabilities", new Document("$in", cveIds))
                        .append("machineConnected", true)),
                ctx -> new Document("$sort", new Document("machineId", 1)),
                ctx -> new Document("$project", new Document("machineId", 1).append("softwareTitleId", 1)
                        .append("name", 1).append("source", 1).append("versions", 1)
                        .append("cve", new Document("$setIntersection",
                                List.of("$vulnerabilities", new Document("$literal", cveIds))))),
                ctx -> new Document("$unwind", "$cve"),
                ctx -> new Document("$group", new Document("_id", new Document("cve", "$cve")
                        .append("titleId", "$softwareTitleId"))
                        .append("machines", new Document("$addToSet", "$machineId"))
                        .append("names", new Document("$push", nonNullOrRemove("$name")))
                        .append("sources", new Document("$push", nonNullOrRemove("$source")))
                        .append("versions", new Document("$push", firstVersionOrRemove()))),
                ctx -> new Document("$sort", new Document("_id", 1)),
                ctx -> new Document("$group", new Document("_id", "$_id.cve")
                        .append("titles", new Document("$push", new Document("softwareTitleId", "$_id.titleId")
                                .append("name", new Document("$arrayElemAt", List.of("$names", 0)))
                                .append("source", new Document("$arrayElemAt", List.of("$sources", 0)))
                                .append("installedVersion", new Document("$arrayElemAt", List.of("$versions", 0)))
                                .append("devicesCount", distinctCount("$machines"))))
                        .append("machineSets", new Document("$push", "$machines"))),
                ctx -> new Document("$project", new Document("_id", 1)
                        .append("titles", 1)
                        .append("devicesCount", distinctCount(union("$machineSets")))));
        return aggregate(stages).stream()
                .collect(Collectors.toMap(doc -> doc.getString("_id"), DeviceSoftwareAggregationRepositoryImpl::toCveRollup));
    }

    @Override
    public List<String> machineIdsWithCve(String tenantId, String cveId) {
        Criteria connectedWithCve = Criteria.where("tenantId").is(tenantId)
                .and("vulnerabilities").is(cveId)
                .and("machineConnected").is(true);
        Query query = new Query(connectedWithCve);
        return mongoTemplate.findDistinct(query, "machineId", DeviceSoftware.class, String.class).stream()
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    public Map<Long, List<String>> machineIdsByTitleWithCve(String tenantId, String cveId) {
        List<AggregationOperation> stages = List.of(
                ctx -> new Document("$match", new Document("tenantId", tenantId)
                        .append("vulnerabilities", cveId)
                        .append("machineConnected", true)),
                ctx -> new Document("$group", new Document("_id", "$softwareTitleId")
                        .append("machineIds", new Document("$addToSet", nonNullOrRemove("$machineId")))));
        Aggregation aggregation = Aggregation.newAggregation(stages);
        List<Document> titles = mongoTemplate.aggregate(aggregation, DeviceSoftware.class, Document.class)
                .getMappedResults();
        return titles.stream()
                .filter(title -> title.get("_id") instanceof Number)
                .collect(Collectors.toMap(DeviceSoftwareAggregationRepositoryImpl::titleIdOf,
                        title -> title.getList("machineIds", String.class, List.of())));
    }

    private static Long titleIdOf(Document title) {
        Number softwareTitleId = (Number) title.get("_id");
        return softwareTitleId.longValue();
    }

    @Override
    public List<String> machineIdsWithTitle(String tenantId, Long softwareTitleId) {
        Criteria connectedWithTitle = Criteria.where("tenantId").is(tenantId)
                .and("softwareTitleId").is(softwareTitleId)
                .and("machineConnected").is(true);
        Query query = new Query(connectedWithTitle);
        return mongoTemplate.findDistinct(query, "machineId", DeviceSoftware.class, String.class).stream()
                .filter(Objects::nonNull)
                .toList();
    }

    private List<Document> aggregate(List<AggregationOperation> stages) {
        Aggregation aggregation = Aggregation.newAggregation(stages);
        return mongoTemplate.aggregate(aggregation, DeviceSoftware.class, Document.class)
                .getMappedResults();
    }

    private static SoftwareTitleRollup toTitleRollup(Document doc, List<Document> versionCounts) {
        int devicesCount = intValue(doc.get("devicesCount"));
        List<String> names = doc.getList("names", String.class, List.of());
        String name = SoftwareNames.firstDisplayable(names);
        String source = doc.getString("source");
        String vendor = doc.getString("vendor");
        String upgradeCode = doc.getString("upgradeCode");
        List<String> versions = strings(doc, "versions");
        int cveCount = intValue(doc.get("cveCount"));
        List<String> arpKeys = strings(doc, "arpKeys");
        List<String> packageFamilyNames = strings(doc, "packageFamilyNames");
        List<String> installerTypes = strings(doc, "installerTypes");
        List<String> wingetIds = strings(doc, "wingetIds");
        String bundleIdentifier = doc.getString("bundleIdentifier");
        List<String> appFileNames = strings(doc, "appFileNames");
        Boolean topLevelApp = doc.getBoolean("topLevelApp");
        int reported = intValue(doc.get("systemComponentReported"));
        int set = intValue(doc.get("systemComponentSet"));
        boolean systemComponent = reported > 0 && reported == set;
        Map<String, Integer> devicesByVersion = versionCounts.stream()
                .collect(Collectors.toMap(count -> count.getString("_id"), count -> intValue(count.get("devices"))));
        return new SoftwareTitleRollup(devicesCount, name, source, vendor, upgradeCode, versions, cveCount,
                arpKeys, packageFamilyNames, installerTypes, wingetIds, bundleIdentifier, appFileNames, topLevelApp,
                systemComponent, devicesByVersion);
    }

    private static CveRollup toCveRollup(Document doc) {
        List<CveRollup.Title> titles = doc.getList("titles", Document.class, List.of()).stream()
                .filter(title -> title.get("softwareTitleId") != null)
                .map(DeviceSoftwareAggregationRepositoryImpl::toCveTitle)
                .toList();
        int devicesCount = intValue(doc.get("devicesCount"));
        return new CveRollup(devicesCount, titles);
    }

    private static CveRollup.Title toCveTitle(Document title) {
        Number softwareTitleId = (Number) title.get("softwareTitleId");
        String name = title.getString("name");
        String source = title.getString("source");
        String installedVersion = title.getString("installedVersion");
        int devicesCount = intValue(title.get("devicesCount"));
        long titleId = softwareTitleId.longValue();
        return new CveRollup.Title(titleId, name, source, installedVersion, devicesCount);
    }

    private static List<String> strings(Document doc, String field) {
        return doc.getList(field, String.class, List.of()).stream()
                .filter(StringUtils::isNotBlank)
                .sorted()
                .toList();
    }

    private static int intValue(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static Document union(Object arrayOfArrays) {
        return new Document("$reduce", new Document("input", arrayOfArrays)
                .append("initialValue", List.of())
                .append("in", new Document("$setUnion", List.of("$$value", "$$this"))));
    }

    private static Document distinctCount(Object array) {
        return new Document("$size", new Document("$setDifference", List.of(array, NULL_ONLY)));
    }

    private static Document orEmpty(String field) {
        return new Document("$ifNull", List.of(field, List.of()));
    }

    private static Document ifString(String field, Object then, Object otherwise) {
        return new Document("$cond", List.of(
                new Document("$eq", List.of(new Document("$type", field), "string")), then, otherwise));
    }

    private static Document nonNullOrRemove(String field) {
        return new Document("$cond", List.of(
                new Document("$eq", List.of(new Document("$type", field), "string")), field, "$$REMOVE"));
    }

    private static Document nonBlankOrRemove(String field) {
        Document trimmedLength = new Document("$strLenCP", new Document("$trim",
                new Document("input", new Document("$ifNull", List.of(field, "")))));
        return new Document("$cond", Arrays.asList(new Document("$gt", List.of(trimmedLength, 0)), field, "$$REMOVE"));
    }

    private static Document firstVersionOrRemove() {
        Document versions = new Document("$filter", new Document("input", orEmpty("$versions"))
                .append("cond", new Document("$ne", Arrays.asList("$$this", null))));
        return new Document("$arrayElemAt", List.of(versions, 0));
    }
}
