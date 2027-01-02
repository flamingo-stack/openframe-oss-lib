package com.openframe.data.repository.rmm.software;

import com.openframe.data.document.rmm.software.Software;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface CustomSoftwareRepository {

    Page<Software> findTitles(SoftwareTitleQuery titles, Pageable pageable);

    void upsertByTitle(Software software);

    boolean writeSummaries(String tenantId, List<Long> keys,
            Map<Long, Instant> previous, Map<Long, Software> summaries);
}
