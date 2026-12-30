package com.openframe.data.service;

import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;
import org.springframework.data.mongodb.core.convert.DefaultMongoTypeMapper;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoPersistentEntity;
import org.springframework.data.mongodb.core.mapping.MongoPersistentProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Component
public class AuditDocumentConverter {

    private static final JsonWriterSettings PLAIN_JSON = JsonWriterSettings.builder()
            .outputMode(JsonMode.RELAXED)
            .dateTimeConverter((millis, writer) -> writer.writeString(Instant.ofEpochMilli(millis).toString()))
            .decimal128Converter((amount, writer) -> writer.writeNumber(amount.bigDecimalValue().toPlainString()))
            .objectIdConverter((id, writer) -> writer.writeString(id.toHexString()))
            .build();

    private final MappingMongoConverter converter;

    public AuditDocumentConverter(MongoConverter mongoConverter) {
        converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, mongoConverter.getMappingContext());
        converter.setCustomConversions(mongoConverter.getCustomConversions());
        converter.setTypeMapper(new DefaultMongoTypeMapper(null));
        converter.afterPropertiesSet();
    }

    public Document toDocument(Object record) {
        Document fields = new Document();
        converter.write(record, fields);
        return fields;
    }

    public String jsonTextOf(Map<String, ?> values) {
        if (values == null) {
            return null;
        }
        Document document = (Document) converter.convertToMongoType(values);
        return document.toJson(PLAIN_JSON);
    }

    public String versionFieldOf(Object record) {
        return Optional.ofNullable(converter.getMappingContext().getPersistentEntity(record.getClass()))
                .map(MongoPersistentEntity::getVersionProperty)
                .map(MongoPersistentProperty::getFieldName)
                .orElse(null);
    }
}
