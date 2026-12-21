package com.openframe.data.repository.rmm.software;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;

final class MongoReplacements {

    private static final String ID = "_id";

    private MongoReplacements() {
    }

    static Document withoutId(MongoTemplate mongoTemplate, Object entity) {
        Document replacement = new Document();
        mongoTemplate.getConverter().write(entity, replacement);
        replacement.remove(ID);
        return replacement;
    }
}
