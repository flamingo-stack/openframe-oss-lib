package com.openframe.audit.reactive;

import reactor.util.context.ContextView;

public interface AuditTopicResolver {

    String topicOf(ContextView requestContext);
}
