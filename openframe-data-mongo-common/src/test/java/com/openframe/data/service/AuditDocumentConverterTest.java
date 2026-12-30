package com.openframe.data.service;

import com.openframe.data.document.audit.AuditChange;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.convert.WritingConverter;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuditDocumentConverterTest {

    @Test
    void of_nestedValuesOfAnotherClass_writesNoClassKeyAtAnyDepth() {
        Folder folder = new Folder("folder-1", new Person("Anna"), List.of(new Person("Ben")), 3L, null);

        Document fields = documentConverter().toDocument(folder);

        assertThat(fields).isEqualTo(new Document("_id", "folder-1")
                .append("owner", new Document("name", "Anna"))
                .append("watchers", List.of(new Document("name", "Ben")))
                .append("v", 3L));
    }

    @Test
    void of_valueTheServiceConvertsItself_writesItTheServicesWay() {
        Folder folder = new Folder("folder-1", null, List.of(), null, new Money(250, "EUR"));

        Document fields = documentConverter(new MoneyToText()).toDocument(folder);

        assertThat(fields).containsEntry("budget", "250 EUR");
    }

    @Test
    void versionFieldOf_recordWithAVersionCounter_namesTheKeyItIsStoredUnder() {
        Folder folder = new Folder("folder-1", null, List.of(), 3L, null);

        assertThat(documentConverter().versionFieldOf(folder)).isEqualTo("v");
    }

    @Test
    void jsonTextOf_objectsWithDifferentFields_writesThemAsOneJsonText() {
        Map<String, Object> details = Map.of("removed",
                List.of(Map.of("id", "a"), new Document("id", "b").append("quantity", 2L)));

        assertThat(documentConverter().jsonTextOf(details))
                .isEqualTo("{\"removed\": [{\"id\": \"a\"}, {\"id\": \"b\", \"quantity\": 2}]}");
    }

    @Test
    void jsonTextOf_changeOfANestedObject_writesItsFilledFieldsWithoutAClassName() {
        AuditChange change = new AuditChange(
                new Reminder(null, Map.of(DayOfWeek.MONDAY, 30)), new Reminder("daily", Map.of()));

        assertThat(documentConverter().jsonTextOf(Map.of("reminder", change))).isEqualTo(
                "{\"reminder\": {\"before\": {\"minutes\": {\"MONDAY\": 30}}, "
                        + "\"after\": {\"label\": \"daily\", \"minutes\": {}}}}");
    }

    @Test
    void jsonTextOf_changeOfADate_writesBothSidesAsIsoText() {
        AuditChange change = new AuditChange(Date.from(Instant.parse("2026-01-02T03:04:05.678Z")),
                Date.from(Instant.parse("2026-02-03T04:05:06Z")));

        assertThat(documentConverter().jsonTextOf(Map.of("dueAt", change))).isEqualTo(
                "{\"dueAt\": {\"before\": \"2026-01-02T03:04:05.678Z\", \"after\": \"2026-02-03T04:05:06Z\"}}");
    }

    @Test
    void jsonTextOf_changeOfADecimal_writesBothSidesAsPlainNumbers() {
        AuditChange change = new AuditChange(new Decimal128(new BigDecimal("12.50")), new Decimal128(new BigDecimal("1E+3")));

        assertThat(documentConverter().jsonTextOf(Map.of("price", change)))
                .isEqualTo("{\"price\": {\"before\": 12.50, \"after\": 1000}}");
    }

    @Test
    void jsonTextOf_changeOfAnObjectId_writesBothSidesAsHexText() {
        AuditChange change = new AuditChange(new ObjectId("6b00ad1543b0fde41dc40006"), new ObjectId("6b00adc643b0fde41dc4000d"));

        assertThat(documentConverter().jsonTextOf(Map.of("ownerId", change))).isEqualTo(
                "{\"ownerId\": {\"before\": \"6b00ad1543b0fde41dc40006\", \"after\": \"6b00adc643b0fde41dc4000d\"}}");
    }

    @Test
    void jsonTextOf_noValues_isNull() {
        assertThat(documentConverter().jsonTextOf(null)).isNull();
    }

    private static AuditDocumentConverter documentConverter(Converter<?, ?>... conversions) {
        MongoCustomConversions customConversions = new MongoCustomConversions(List.of(conversions));
        MongoMappingContext mappingContext = new MongoMappingContext();
        mappingContext.setSimpleTypeHolder(customConversions.getSimpleTypeHolder());
        MappingMongoConverter serviceConverter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, mappingContext);
        serviceConverter.setCustomConversions(customConversions);
        serviceConverter.afterPropertiesSet();
        return new AuditDocumentConverter(serviceConverter);
    }

    record Folder(@Id String id, Object owner, List<Object> watchers, @Version @Field("v") Long version, Money budget) {
    }

    record Person(String name) {
    }

    record Reminder(String label, Map<DayOfWeek, Integer> minutes) {
    }

    record Money(int amount, String currency) {
    }

    @WritingConverter
    static class MoneyToText implements Converter<Money, String> {

        @Override
        public String convert(Money money) {
            return money.amount() + " " + money.currency();
        }
    }
}
