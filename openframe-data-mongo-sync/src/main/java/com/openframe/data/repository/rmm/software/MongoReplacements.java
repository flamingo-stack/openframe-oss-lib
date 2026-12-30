package com.openframe.data.repository.rmm.software;

import lombok.experimental.UtilityClass;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;

@UtilityClass
class MongoReplacements {

    private static final String ID = "_id";

    static Document withoutId(MongoTemplate mongoTemplate, Object entity) {
        Document replacement = new Document();
        mongoTemplate.getConverter().write(entity, replacement);
        replacement.remove(ID);
        return replacement;
    }
}
