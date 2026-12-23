package com.openframe.data.repository.installer;

import java.time.Instant;

public interface CustomInstallCodeRepository {

    void markUsed(String codeId, Instant usedAt);

    void countEnrolment(String codeId);

    long revokeAll(String organizationId, Instant revokedAt);

    long countActive(String organizationId);
}
