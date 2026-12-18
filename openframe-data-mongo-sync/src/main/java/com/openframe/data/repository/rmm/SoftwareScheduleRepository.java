package com.openframe.data.repository.rmm;

import com.openframe.data.document.rmm.schedule.ScheduleScriptTrigger;
import com.openframe.data.document.rmm.schedule.ScheduleTimeReference;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface SoftwareScheduleRepository extends MongoRepository<SoftwareSchedule, String> {

    /**
     * Records the customers of a device-list schedule's devices in {@code deviceCriteria.organizationIds}, the field
     * customer scope reads; the runner ignores the criteria of a device-list schedule, so targeting is unchanged.
     */
    @Query("{ 'tenantId': ?0, '_id': ?1, 'selectionMode': { '$ne': ?3 } }")
    @Update("{ '$set': { 'deviceCriteria.organizationIds': ?2 } }")
    long setDeviceListCustomers(String tenantId, String id, List<String> organizationIds,
                                ScheduleDeviceSelectionMode criteriaMode);

    Optional<SoftwareSchedule> findByTenantIdAndId(String tenantId, String id);

    List<SoftwareSchedule> findByTenantIdAndIdIn(String tenantId, Collection<String> ids);

    @ReadPreference("primary")
    Optional<SoftwareSchedule> findOnPrimaryByTenantIdAndIdAndStatus(String tenantId, String id, ScriptStatus status);

    Optional<SoftwareSchedule> findByTenantIdAndName(String tenantId, String name);

    boolean existsByTenantIdAndNameAndStatusIn(String tenantId, String name, Collection<ScriptStatus> statuses);

    boolean existsByTenantIdAndNameAndIdNotAndStatusIn(String tenantId, String name, String excludeId, Collection<ScriptStatus> statuses);

    List<SoftwareSchedule> findByStatusAndNextRunAtLessThanEqual(ScriptStatus status, Instant cutoff);

    List<SoftwareSchedule> findByStatusAndTriggerAndTimeReference(ScriptStatus status, ScheduleScriptTrigger trigger, ScheduleTimeReference timeReference);

    List<SoftwareSchedule> findByTenantIdAndStatusAndTriggerAndTimeReference(
            String tenantId, ScriptStatus status, ScheduleScriptTrigger trigger, ScheduleTimeReference timeReference);

    List<SoftwareSchedule> findByTenantIdAndStatusInOrderByIdDesc(String tenantId, Collection<ScriptStatus> statuses);

    List<SoftwareSchedule> findByTenantIdAndStatusAndNextRunAtGreaterThanOrderByNextRunAtAsc(String tenantId, ScriptStatus status, Instant now);
}
