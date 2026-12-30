package com.openframe.data.reactive.repository.audit;

import com.openframe.data.document.audit.UnsentAuditEvent;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ReactiveUnsentAuditEventRepository extends ReactiveMongoRepository<UnsentAuditEvent, String> {
}
