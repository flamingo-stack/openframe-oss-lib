package com.openframe.data.repository.audit;

import com.openframe.data.document.audit.UnsentAuditEvent;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;

public interface UnsentAuditEventRepository extends MongoRepository<UnsentAuditEvent, String> {

    List<UnsentAuditEvent> findFirst500ByOrderByIdAsc();
}
