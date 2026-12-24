package com.openframe.data.reactive.service;

import reactor.util.context.ContextView;

public interface AuditTopicResolver {

    String topicOf(ContextView requestContext);
}
